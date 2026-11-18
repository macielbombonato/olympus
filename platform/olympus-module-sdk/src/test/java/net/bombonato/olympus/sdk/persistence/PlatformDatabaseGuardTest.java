package net.bombonato.olympus.sdk.persistence;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PlatformDatabaseGuardTest {

    @Test
    void refusesPlatformDatabases() {
        assertThatThrownBy(() -> PlatformDatabaseGuard.check("olympus_auth")).hasMessageContaining("olympus_auth");
        assertThatThrownBy(() -> PlatformDatabaseGuard.check("OLYMPUS_CORE")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void acceptsModuleDatabases() {
        assertThatCode(() -> PlatformDatabaseGuard.check("example")).doesNotThrowAnyException();
        assertThatCode(() -> PlatformDatabaseGuard.check("billing")).doesNotThrowAnyException();
        assertThatCode(() -> PlatformDatabaseGuard.check(null)).doesNotThrowAnyException();
    }
}
