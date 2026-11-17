package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.web.ApiException;

class PasswordPolicyTest {

    @Test
    void requiresEightCharacters() {
        assertThatThrownBy(() -> PasswordPolicy.check("short")).isInstanceOf(ApiException.class);
        assertThatCode(() -> PasswordPolicy.check("12345678")).doesNotThrowAnyException();
    }
}
