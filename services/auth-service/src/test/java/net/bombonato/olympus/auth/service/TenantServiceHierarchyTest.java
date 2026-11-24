package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.api.TenantRequest;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;

class TenantServiceHierarchyTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final AuthProperties props = new AuthProperties();
    private final List<Tenant> stored = new ArrayList<>();
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = named(tenant("acme", RecordStatus.ACTIVE), "Acme");
    private final Tenant brazil = named(tenant("brazil", RecordStatus.ACTIVE), "Brazil");
    private final Tenant sao = named(tenant("saopaulo", RecordStatus.ACTIVE), "Sao Paulo");
    private final Tenant zeta = named(tenant("zeta", RecordStatus.ACTIVE), "Zeta");
    private TenantService service;

    private static Tenant named(Tenant tenant, String name) {
        tenant.setName(name);
        return tenant;
    }

    @BeforeEach
    void setUp() {
        props.setDefaultTenant("default");
        brazil.setParentTenantId(acme.getId());
        sao.setParentTenantId(brazil.getId());
        stored.addAll(List.of(zeta, sao, home, brazil, acme));
        when(tenants.findAll()).thenAnswer(inv -> List.copyOf(stored));
        for (Tenant t : stored) {
            when(tenants.findById(t.getId())).thenReturn(Optional.of(t));
        }
        when(tenants.findByKey(anyString())).thenAnswer(inv -> stored.stream()
                .filter(t -> t.getKey().equals(inv.getArgument(0))).findFirst());
        when(tenants.save(any())).thenAnswer(inv -> {
            Tenant saved = inv.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(UUID.randomUUID());
            }
            return saved;
        });
        service = new TenantService(tenants, users, new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY), props,
                refreshTokens, audit);
        signIn(UUID.randomUUID(), home, true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static TenantRequest request(String key, String name, UUID parentId) {
        return new TenantRequest(key, name, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, parentId);
    }

    private static void assertStatus(Runnable action, HttpStatus status, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status))
                .hasMessageContaining(message);
    }

    @Test
    void listsInTreeOrderWithDepthMasterAndBlockingInformationAndPagesManually() {
        acme.setStatus(RecordStatus.LOCKED);
        var page = service.list(0, 3, null);
        assertThat(page.content()).extracting(TenantResponse::key).containsExactly("acme", "brazil", "saopaulo");
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(page.totalPages()).isEqualTo(2);
        TenantResponse child = page.content().get(2);
        assertThat(child.depth()).isEqualTo(2);
        assertThat(child.parentTenantName()).isEqualTo("Brazil");
        assertThat(child.status()).isEqualTo("ACTIVE");
        assertThat(child.effectiveStatus()).isEqualTo("LOCKED");
        assertThat(child.blockedByTenantName()).isEqualTo("Acme");
        assertThat(page.content().get(0).childCount()).isEqualTo(1);

        assertThat(service.list(1, 3, null).content()).extracting(TenantResponse::key).containsExactly("default", "zeta");
        assertThat(service.list(5, 3, null).content()).isEmpty();
        assertThat(service.list(0, 10, " PAULO ").content()).extracting(TenantResponse::key).containsExactly("saopaulo");
        assertThat(service.list(0, 10, "zet").content()).extracting(TenantResponse::key).containsExactly("zeta");
        assertThat(service.list(0, 10, "default").content().get(0).defaultTenant()).isTrue();
    }

    @Test
    void selectorsAndPublicBrandingSkipChildrenOfALockedMaster() {
        acme.setStatus(RecordStatus.LOCKED);
        assertThat(service.all()).extracting(TenantResponse::key).containsExactly("default", "zeta");
        assertStatus(() -> service.publicBranding("saopaulo"), HttpStatus.NOT_FOUND, "Tenant");

        acme.setStatus(RecordStatus.ACTIVE);
        assertThat(service.all()).extracting(TenantResponse::key)
                .containsExactly("acme", "brazil", "saopaulo", "default", "zeta");
        assertThat(service.publicBranding("saopaulo")).isNotNull();
    }

    @Test
    void createAndUpdateValidateTheMaster() {
        TenantResponse created = service.create(request("lima", "Lima", acme.getId()));
        assertThat(created.parentTenantId()).isEqualTo(acme.getId());
        assertThat(created.depth()).isEqualTo(1);
        verify(audit).record(eq("auth-service"), eq("Tenant"), any(), eq("CREATE"), contains("parentTenantId="));

        assertStatus(() -> service.create(request("x", "X", UUID.randomUUID())), HttpStatus.BAD_REQUEST,
                "Unknown master tenant");
        assertStatus(() -> service.update(acme.getId(), request("acme", "Acme", acme.getId())), HttpStatus.BAD_REQUEST,
                "its own master");
        assertStatus(() -> service.update(acme.getId(), request("acme", "Acme", sao.getId())), HttpStatus.BAD_REQUEST,
                "descendants");
        assertStatus(() -> service.update(home.getId(), request("default", "Default", acme.getId())),
                HttpStatus.BAD_REQUEST, "default tenant cannot have a master");
        assertThat(acme.getParentTenantId()).isNull();

        assertThat(service.update(sao.getId(), request("saopaulo", "Sao Paulo", null)).parentTenantId()).isNull();
        assertThat(service.update(sao.getId(), request("saopaulo", "Sao Paulo", zeta.getId())).parentTenantName())
                .isEqualTo("Zeta");
        verify(refreshTokens, never()).revokeAllForTenant(any(), any());
    }

    @Test
    void movingASubtreeUnderALockedMasterRevokesItsSessions() {
        zeta.setStatus(RecordStatus.LOCKED);
        TenantResponse moved = service.update(brazil.getId(), request("brazil", "Brazil", zeta.getId()));
        assertThat(moved.effectiveStatus()).isEqualTo("LOCKED");
        verify(refreshTokens).revokeAllForTenant(eq(brazil.getId()), any());
        verify(refreshTokens).revokeAllForTenant(eq(sao.getId()), any());
    }

    @Test
    void lockingAMasterRevokesTheWholeSubtreeAndUnlockingRestoresTheChildren() {
        brazil.setStatus(RecordStatus.LOCKED);
        service.lock(acme.getId());
        verify(refreshTokens).revokeAllForTenant(eq(acme.getId()), any());
        verify(refreshTokens).revokeAllForTenant(eq(brazil.getId()), any());
        verify(refreshTokens).revokeAllForTenant(eq(sao.getId()), any());
        verify(audit).record(eq("auth-service"), eq("Tenant"), eq(acme.getId()), eq("LOCK"), contains("blockedChildren=2"));
        assertThat(sao.getStatus()).isEqualTo(RecordStatus.ACTIVE);

        service.unlock(acme.getId());
        assertThat(service.get(brazil.getId()).effectiveStatus()).isEqualTo("LOCKED");
        assertThat(service.get(sao.getId()).blockedByTenantName()).isEqualTo("Brazil");
        brazil.setStatus(RecordStatus.ACTIVE);
        assertThat(service.get(sao.getId()).effectiveStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void aMasterWithChildrenCannotBeDeleted() {
        assertStatus(() -> service.delete(brazil.getId()), HttpStatus.CONFLICT, "child tenants");
        service.delete(sao.getId());
        verify(tenants).delete(sao);
    }
}
