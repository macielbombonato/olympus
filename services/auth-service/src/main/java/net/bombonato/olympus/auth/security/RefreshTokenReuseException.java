package net.bombonato.olympus.auth.security;

import org.springframework.http.HttpStatus;

import net.bombonato.olympus.common.web.ApiException;

/**
 * A used or revoked refresh token was presented. Transactions declare {@code noRollbackFor} this
 * exception so the family revocation is committed while the caller still receives a 401.
 */
public class RefreshTokenReuseException extends ApiException {

    public RefreshTokenReuseException() {
        super(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
    }
}
