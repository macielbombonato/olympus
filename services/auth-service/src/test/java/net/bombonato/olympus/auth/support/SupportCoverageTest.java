package net.bombonato.olympus.auth.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import jakarta.servlet.http.HttpServletRequest;

import net.bombonato.olympus.common.security.CurrentUser;

class SupportCoverageTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void textsNormalizeAndBoundValues() {
        assertThat(Texts.blank(null)).isTrue();
        assertThat(Texts.blank("  ")).isTrue();
        assertThat(Texts.blank("a")).isFalse();
        assertThat(Texts.lower(null)).isNull();
        assertThat(Texts.lower("  Ada ")).isEqualTo("ada");
        assertThat(Texts.lower("   ")).isNull();
        assertThat(Texts.trimToNull(null)).isNull();
        assertThat(Texts.trimToNull("  ")).isNull();
        assertThat(Texts.trimToNull(" x ")).isEqualTo("x");
        assertThat(Texts.limit(null, 4)).isNull();
        assertThat(Texts.limit("   ", 4)).isNull();
        assertThat(Texts.limit(" ab ", 4)).isEqualTo("ab");
        assertThat(Texts.limit("abcdef", 4)).isEqualTo("abcd");
        assertThat(Texts.locale(null)).isEqualTo("en");
        assertThat(Texts.locale(" pt-BR ")).isEqualTo("pt-BR");
        assertThat(Texts.permissions(null)).isEmpty();
        assertThat(Texts.permissions(List.of())).isEmpty();
        assertThat(Texts.permissions(Arrays.asList(" b ", null, "", "a", "b"))).containsExactly("a", "b");
    }

    @Test
    void pagesClampAndBuildALikePattern() {
        assertThat(Pages.of(-4, 0, Sort.by("name")).getPageNumber()).isZero();
        assertThat(Pages.of(-4, 0, Sort.by("name")).getPageSize()).isEqualTo(20);
        assertThat(Pages.of(2, 500, Sort.unsorted()).getPageSize()).isEqualTo(200);
        assertThat(Pages.of(2, 15, Sort.unsorted()).getPageSize()).isEqualTo(15);
        assertThat(Pages.like(null)).isNull();
        assertThat(Pages.like("  ")).isNull();
        assertThat(Pages.like(" Ada ")).isEqualTo("%ada%");
    }

    @Test
    void clientAddressIgnoresForwardedForAndUsesTheConnectionAddress() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        // Um X-Forwarded-For forjado pelo cliente NÃO pode mudar a chave do limite de login.
        when(request.getHeader("X-Forwarded-For")).thenReturn(" 203.0.113.9 , 10.0.0.1");
        when(request.getRemoteAddr()).thenReturn("172.18.0.5");
        when(request.getHeader("User-Agent")).thenReturn("  agent  ");
        assertThat(ClientAddress.ip(request)).isEqualTo("172.18.0.5");
        assertThat(ClientAddress.userAgent(request)).isEqualTo("agent");

        when(request.getHeader("X-Forwarded-For")).thenReturn("   ");
        when(request.getRemoteAddr()).thenReturn("10.0.0.8");
        assertThat(ClientAddress.ip(request)).isEqualTo("10.0.0.8");
        when(request.getHeader("X-Forwarded-For")).thenReturn(null);
        when(request.getRemoteAddr()).thenReturn("x".repeat(80));
        assertThat(ClientAddress.ip(request)).hasSize(64);
        when(request.getHeader("User-Agent")).thenReturn(null);
        assertThat(ClientAddress.userAgent(request)).isNull();
        when(request.getHeader("User-Agent")).thenReturn("u".repeat(600));
        assertThat(ClientAddress.userAgent(request)).hasSize(512);
    }

    @Test
    void auditSupportRestoresThePreviousAuthentication() {
        TestingAuthenticationToken previous = new TestingAuthenticationToken("prev", "secret");
        SecurityContextHolder.getContext().setAuthentication(previous);
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> AuditSupport.asUser(id, "ada", "default", () -> {
            assertThat(CurrentUser.get().username()).isEqualTo("ada");
            assertThat(CurrentUser.get().tenantKey()).isEqualTo("default");
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(previous);

        SecurityContextHolder.clearContext();
        AuditSupport.asUser(id, "ada", null, () -> assertThat(CurrentUser.get().userId()).isEqualTo(id));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
