package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

class PrivilegeGuardTest {

    private final PrivilegeGuard guard = new PrivilegeGuard();

    @Test
    void nonRootCanGrantOnlyPermissionsTheyHold() {
        OlympusPrincipal caller = principal(false, Set.of("USER_EDIT", "USER_VIEW"));

        assertThatCode(() -> guard.assertMayGrant(caller, List.of("USER_VIEW"), Set.of(), false)).doesNotThrowAnyException();
        assertThatCode(() -> guard.assertMayGrant(caller, List.of("USER_REMOVE"), Set.of("USER_REMOVE"), false))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> guard.assertMayGrant(caller, List.of("USER_REMOVE"), Set.of("USER_VIEW"), false))
                .isInstanceOf(ApiException.class)
                .hasMessage("Cannot grant permission USER_REMOVE")
                .extracting(ex -> ((ApiException) ex).status())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void nonRootCannotAssignARootGroup() {
        OlympusPrincipal caller = principal(false, Set.of("USER_EDIT"));

        assertThatThrownBy(() -> guard.assertMayGrant(caller, Set.of(), Set.of(), true))
                .isInstanceOf(ApiException.class)
                .hasMessage("Cannot assign a root group");
    }

    @Test
    void rootBypassesTheGuard() {
        OlympusPrincipal root = principal(true, Set.of());

        assertThatCode(() -> guard.assertMayGrant(root, List.of("ANYTHING"), Set.of(), true)).doesNotThrowAnyException();
    }

    @Test
    void emptyGrantIsAllowed() {
        assertThat(principal(false, Set.of()).permissions()).doesNotContain("USER_EDIT");
        assertThatCode(() -> guard.assertMayGrant(principal(false, Set.of()), List.of(), Set.of(), false))
                .doesNotThrowAnyException();
    }

    private static OlympusPrincipal principal(boolean root, Set<String> permissions) {
        return new OlympusPrincipal(UUID.randomUUID(), "alice", "Alice", "alice@example.com", "default",
                UUID.randomUUID(), root, permissions, List.of(), "en");
    }
}
