package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.group;
import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.api.GroupRequest;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.PrivilegeGuard;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;

class GroupServiceTest {

    private final GroupRepository groups = mock(GroupRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final PermissionGroup support = group("Support", "USER_LIST");
    private GroupService service;

    @BeforeEach
    void setUp() {
        service = new GroupService(groups, users, new PrivilegeGuard(), new PermissionResolver(), audit);
        when(groups.findById(support.getId())).thenReturn(Optional.of(support));
        when(groups.findByName(any())).thenReturn(Optional.empty());
        when(users.countMembers(support.getId())).thenReturn(2L);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readOperations() {
        when(groups.search(eq("%sup%"), any())).thenReturn(new PageImpl<>(List.of(support)));
        when(groups.findAllByOrderByNameAsc()).thenReturn(List.of(support));
        when(users.findMembers(support.getId())).thenReturn(List.of(user("ana", home)));

        assertThat(service.list(-1, 0, " SUP ").content()).extracting(g -> g.memberCount()).containsExactly(2L);
        assertThat(service.all()).hasSize(1);
        assertThat(service.get(support.getId()).name()).isEqualTo("Support");
        assertThat(service.members(support.getId())).extracting(u -> u.username()).containsExactly("ana");
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).hasMessageContaining("not found");
        when(groups.search(isNull(), any())).thenReturn(new PageImpl<>(List.of()));
        assertThat(service.list(0, 500, " ").content()).isEmpty();
    }

    @Test
    void createTrimsNormalizesAndAudits() {
        signIn(UUID.randomUUID(), home, false, "USER_LIST", "USER_EDIT");

        var r = service.create(new GroupRequest("  Ops ", "  ", Arrays.asList("USER_EDIT", " USER_LIST", null, "USER_EDIT")));

        assertThat(r.name()).isEqualTo("Ops");
        assertThat(r.description()).isNull();
        assertThat(r.permissions()).containsExactly("USER_EDIT", "USER_LIST");
        assertThat(r.root()).isFalse();
        verify(groups).save(any());
        verify(audit).record(eq("auth-service"), eq("Group"), any(), eq("CREATE"), eq("name=Ops"));
    }

    @Test
    void createRejectsDuplicatesAndEscalation() {
        signIn(UUID.randomUUID(), home, false, "USER_LIST");
        when(groups.findByName("Support")).thenReturn(Optional.of(support));
        assertThatThrownBy(() -> service.create(new GroupRequest("Support", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> service.create(new GroupRequest("New", null, List.of("TENANT_EDIT"))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(groups, never()).save(any());
    }

    @Test
    void updateKeepsAlreadyHeldPermissionsGrantable() {
        signIn(UUID.randomUUID(), home, false);

        var r = service.update(support.getId(), new GroupRequest(" Support Team ", " Helpdesk ", List.of("USER_LIST")));

        assertThat(r.name()).isEqualTo("Support Team");
        assertThat(r.description()).isEqualTo("Helpdesk");
        assertThat(support.getUpdatedBy()).isEqualTo("caller");
        verify(audit).record(any(), eq("Group"), eq(support.getId()), eq("UPDATE"), eq("name=Support Team"));
    }

    @Test
    void systemGroupCannotBeRenamedLockedOrDeleted() {
        signIn(UUID.randomUUID(), home, true);
        PermissionGroup root = group("Root Group");
        root.setSystemGroup(true);
        root.setRoot(true);
        when(groups.findById(root.getId())).thenReturn(Optional.of(root));

        assertThatThrownBy(() -> service.update(root.getId(), new GroupRequest("Other", null, null)))
                .hasMessageContaining("renamed");
        assertThatThrownBy(() -> service.lock(root.getId())).hasMessageContaining("locked");
        assertThatThrownBy(() -> service.delete(root.getId())).hasMessageContaining("deleted");
        assertThat(service.update(root.getId(), new GroupRequest("Root Group", "desc", null)).description())
                .isEqualTo("desc");
    }

    @Test
    void updateRejectsNameClash() {
        signIn(UUID.randomUUID(), home, true);
        when(groups.existsByNameAndIdNot("Taken", support.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(support.getId(), new GroupRequest("Taken", null, null)))
                .hasMessageContaining("already exists");
    }

    @Test
    void lockUnlockAndDelete() {
        signIn(UUID.randomUUID(), home, true);

        assertThat(service.lock(support.getId()).status()).isEqualTo(RecordStatus.LOCKED.name());
        assertThat(service.unlock(support.getId()).status()).isEqualTo(RecordStatus.ACTIVE.name());
        service.delete(support.getId());

        assertThat(support.getPermissions()).isEmpty();
        verify(groups).delete(support);
        verify(audit).record(any(), eq("Group"), eq(support.getId()), eq("LOCK"), any());
        verify(audit).record(any(), eq("Group"), eq(support.getId()), eq("UNLOCK"), any());
        verify(audit).record(any(), eq("Group"), eq(support.getId()), eq("DELETE"), any());
    }
}
