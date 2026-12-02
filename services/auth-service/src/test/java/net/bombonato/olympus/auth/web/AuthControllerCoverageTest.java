package net.bombonato.olympus.auth.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import net.bombonato.olympus.auth.api.Me;
import net.bombonato.olympus.auth.api.MeTenant;
import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.security.LoginAttemptLimiter;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.ProblemAdvice;

class AuthControllerCoverageTest {

    private final AuthService auth = mock(AuthService.class);
    private LoginAttemptLimiter limiter;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        limiter = new LoginAttemptLimiter(2, Duration.ofMinutes(5), 100, java.time.Clock.systemUTC());
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(auth, limiter))
                .setControllerAdvice(new LoginRateLimitAdvice(), new ProblemAdvice())
                .build();
    }

    @Test
    void loginForwardsClientAddressAndResetsTheLimiterOnSuccess() throws Exception {
        // O IP da chave é o de conexão (o Tomcat resolve o X-Forwarded-For só de proxies internos);
        // um X-Forwarded-For forjado pelo cliente não é usado.
        when(auth.login(eq("alice"), eq("secret"), eq("acme"), eq("203.0.113.8"), eq("junit-agent")))
                .thenReturn(tokens());

        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(request -> {
                            request.setRemoteAddr("203.0.113.8");
                            return request;
                        })
                        .header("X-Forwarded-For", "198.51.100.77, 10.0.0.2")
                        .header("User-Agent", "junit-agent")
                        .content("{\"username\":\"alice\",\"password\":\"secret\",\"tenant\":\"acme\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.username").value("alice"));

        when(auth.login(eq("alice"), eq("secret"), isNull(), eq("10.0.0.9"), isNull())).thenReturn(tokens());
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .with(request -> {
                            request.setRemoteAddr("10.0.0.9");
                            return request;
                        })
                        .content("{\"username\":\"alice\",\"password\":\"secret\"}"))
                .andExpect(status().isOk());
        verify(auth).login(eq("alice"), eq("secret"), isNull(), eq("10.0.0.9"), isNull());
    }

    @Test
    void repeatedCredentialFailuresBecome429WithRetryAfter() throws Exception {
        when(auth.login(any(), any(), any(), any(), any())).thenThrow(ApiException.unauthorized("Invalid credentials"));

        postLogin("10.0.0.4").andExpect(status().isUnauthorized());
        postLogin("10.0.0.4").andExpect(status().isUnauthorized());
        postLogin("10.0.0.4")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.detail").value("Too many failed login attempts"));

        verify(auth, times(2)).login(eq("alice"), eq("bad"), isNull(), eq("10.0.0.4"), isNull());
    }

    @Test
    void successfulLoginClearsEarlierFailuresAndOtherErrorsDoNotCount() throws Exception {
        when(auth.login(any(), any(), any(), eq("10.1.1.1"), any()))
                .thenThrow(ApiException.unauthorized("Invalid credentials"))
                .thenReturn(tokens())
                .thenThrow(ApiException.unauthorized("Invalid credentials"))
                .thenThrow(ApiException.unauthorized("Invalid credentials"));

        postLogin("10.1.1.1").andExpect(status().isUnauthorized());
        postLogin("10.1.1.1").andExpect(status().isOk());
        postLogin("10.1.1.1").andExpect(status().isUnauthorized());
        postLogin("10.1.1.1").andExpect(status().isUnauthorized());
        postLogin("10.1.1.1").andExpect(status().isTooManyRequests());
        verify(auth, times(4)).login(any(), any(), any(), eq("10.1.1.1"), any());

        when(auth.login(any(), any(), any(), any(), any())).thenThrow(ApiException.badRequest("nope"));
        postLogin("10.9.9.9").andExpect(status().isBadRequest());
        postLogin("10.9.9.9").andExpect(status().isBadRequest());
        verify(auth, times(2)).login(any(), any(), any(), eq("10.9.9.9"), any());
    }

    @Test
    void refreshLogoutPasswordAndSessionEndpointsDelegate() throws Exception {
        when(auth.refresh(eq("raw"), eq("127.0.0.1"), eq("ua"))).thenReturn(tokens());
        when(auth.switchTenant(any(), eq("127.0.0.1"), isNull())).thenReturn(tokens());
        when(auth.reissueHomeSession(eq("127.0.0.1"), isNull())).thenReturn(tokens());
        UUID tenantId = UUID.randomUUID();

        mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .header("User-Agent", "ua")
                        .content("{\"refreshToken\":\"raw\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("refresh"));
        mvc.perform(post("/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"raw\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ada@example.com\"}"))
                .andExpect(status().isAccepted());
        mvc.perform(post("/auth/password/reset").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"t\",\"newPassword\":\"long-enough\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/auth/switch-tenant").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"" + tenantId + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/auth/session/reissue"))
                .andExpect(status().isOk());

        verify(auth).logout("raw");
        verify(auth).forgotPassword("ada@example.com");
        verify(auth).resetPassword("t", "long-enough");
        verify(auth).switchTenant(tenantId, "127.0.0.1", null);
        verify(auth).reissueHomeSession("127.0.0.1", null);
        verify(auth, never()).login(any(), any(), any(), any(), any());
    }

    private org.springframework.test.web.servlet.ResultActions postLogin(String ip) throws Exception {
        return mvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .content("{\"username\":\"alice\",\"password\":\"bad\"}"));
    }

    private static TokenResponse tokens() {
        UUID id = UUID.randomUUID();
        MeTenant tenant = new MeTenant(id, "default", "Default", "Olympus", "olympus", "olympus", false, null, null, null);
        Me me = new Me(id, "alice", "Alice", "alice@example.com", null, "en", null, false, List.of(), List.of(), tenant, 1, null, null);
        return new TokenResponse("access", "refresh", "Bearer", 900, me);
    }
}
