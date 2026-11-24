package net.bombonato.olympus.auth.web;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import net.bombonato.olympus.auth.api.ForgotPasswordRequest;
import net.bombonato.olympus.auth.api.LoginRequest;
import net.bombonato.olympus.auth.api.RefreshRequest;
import net.bombonato.olympus.auth.api.ResetPasswordRequest;
import net.bombonato.olympus.auth.api.SwitchTenantRequest;
import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.security.LoginAttemptLimiter;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.auth.support.ClientAddress;
import net.bombonato.olympus.common.web.ApiException;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService auth;
    private final LoginAttemptLimiter loginAttempts;

    @Autowired
    public AuthController(AuthService auth, LoginAttemptLimiter loginAttempts) {
        this.auth = auth;
        this.loginAttempts = loginAttempts;
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        String ip = ClientAddress.ip(http);
        String userAgent = ClientAddress.userAgent(http);
        loginAttempts.checkAllowed(request.username(), ip);
        try {
            TokenResponse tokens = auth.login(request.username(), request.password(), request.tenant(), ip, userAgent);
            loginAttempts.reset(request.username(), ip);
            return tokens;
        } catch (ApiException ex) {
            if (ex.status() == HttpStatus.UNAUTHORIZED) {
                loginAttempts.recordFailure(request.username(), ip);
            }
            throw ex;
        }
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest http) {
        return auth.refresh(request.refreshToken(), ClientAddress.ip(http), ClientAddress.userAgent(http));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest request) {
        auth.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/forgot")
    public ResponseEntity<Void> forgot(@Valid @RequestBody ForgotPasswordRequest request) {
        auth.forgotPassword(request.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/password/reset")
    public ResponseEntity<Void> reset(@Valid @RequestBody ResetPasswordRequest request) {
        auth.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    /** Authenticated: the service only accepts tenants the caller may enter (403 otherwise). */
    @PostMapping("/switch-tenant")
    @PreAuthorize("isAuthenticated()")
    public TokenResponse switchTenant(@Valid @RequestBody SwitchTenantRequest request, HttpServletRequest http) {
        return auth.switchTenant(request.tenantId(), ClientAddress.ip(http), ClientAddress.userAgent(http));
    }

    /** Authenticated: fresh session in the caller's home tenant (after moving themselves to another tenant). */
    @PostMapping("/session/reissue")
    @PreAuthorize("isAuthenticated()")
    public TokenResponse reissue(HttpServletRequest http) {
        return auth.reissueHomeSession(ClientAddress.ip(http), ClientAddress.userAgent(http));
    }
}
