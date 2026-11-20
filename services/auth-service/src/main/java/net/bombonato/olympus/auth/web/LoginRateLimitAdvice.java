package net.bombonato.olympus.auth.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import net.bombonato.olympus.auth.security.LoginRateLimitedException;

/** RFC 7807 body plus {@code Retry-After} when the login guard rejects a caller. */
@RestControllerAdvice
public class LoginRateLimitAdvice {

    @ExceptionHandler(LoginRateLimitedException.class)
    public ResponseEntity<ProblemDetail> tooManyAttempts(LoginRateLimitedException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        detail.setTitle("Too Many Requests");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterSeconds()))
                .body(detail);
    }
}
