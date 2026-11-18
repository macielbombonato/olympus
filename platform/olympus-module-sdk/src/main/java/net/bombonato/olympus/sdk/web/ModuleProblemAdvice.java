package net.bombonato.olympus.sdk.web;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.PersistenceException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import net.bombonato.olympus.sdk.platform.PlatformUnavailableException;
import net.bombonato.olympus.sdk.tenant.CrossTenantAccessException;
import net.bombonato.olympus.sdk.tenant.TenantMissingException;

/** Uniform problem JSON for module controllers, including the SDK's isolation errors. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModuleProblemAdvice {

    private static final Logger log = LoggerFactory.getLogger(ModuleProblemAdvice.class);

    @ExceptionHandler(ApiProblem.class)
    public ProblemDetail problem(ApiProblem ex) {
        return ProblemDetail.forStatusAndDetail(ex.status(), ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        detail.setProperty("errors", errors);
        return detail;
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    public ProblemDetail denied() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Access denied");
    }

    /** Same answer as a missing row: never confirm that an id exists in another tenant. */
    @ExceptionHandler(CrossTenantAccessException.class)
    public ProblemDetail crossTenant(CrossTenantAccessException ex) {
        log.warn("{}", ex.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Not found");
    }

    /** JPA callbacks that fire at flush/commit arrive wrapped (RollbackException, TransactionSystemException…). */
    @ExceptionHandler({TransactionSystemException.class, PersistenceException.class, JpaSystemException.class})
    public ProblemDetail persistence(RuntimeException ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof CrossTenantAccessException crossTenant) {
                return crossTenant(crossTenant);
            }
            if (cause instanceof TenantMissingException missing) {
                return noTenant(missing);
            }
        }
        log.error("Persistence failure", ex);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error");
    }

    @ExceptionHandler(TenantMissingException.class)
    public ProblemDetail noTenant(TenantMissingException ex) {
        log.error("{}", ex.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Access denied");
    }

    @ExceptionHandler(PlatformUnavailableException.class)
    public ProblemDetail platform(PlatformUnavailableException ex) {
        log.warn("Platform call failed: {}", ex.getMessage());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Platform unavailable");
    }
}
