package net.bombonato.olympus.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class ProblemAdviceTest {

    private final ProblemAdvice advice = new ProblemAdvice();

    @Test
    void apiExceptionFactoriesMapToTheirStatus() {
        assertThat(advice.api(ApiException.notFound("User")).getStatus()).isEqualTo(404);
        assertThat(advice.api(ApiException.notFound("User")).getDetail()).isEqualTo("User not found");
        assertThat(advice.api(ApiException.conflict("dup")).getStatus()).isEqualTo(409);
        assertThat(advice.api(ApiException.badRequest("bad")).getStatus()).isEqualTo(400);
        assertThat(advice.api(ApiException.forbidden("no")).getStatus()).isEqualTo(403);
        assertThat(advice.api(ApiException.unauthorized("who")).getStatus()).isEqualTo(401);
        assertThat(new ApiException(HttpStatus.I_AM_A_TEAPOT, "x").status()).isEqualTo(HttpStatus.I_AM_A_TEAPOT);
    }

    @Test
    void validationErrorsKeepFirstMessagePerField() throws Exception {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "body");
        result.addError(new FieldError("body", "email", "must be an email"));
        result.addError(new FieldError("body", "email", "must not be blank"));
        result.addError(new FieldError("body", "name", "too long"));
        MethodParameter param = new MethodParameter(ProblemAdviceTest.class.getDeclaredMethod("sample", String.class), 0);

        ProblemDetail pd = advice.validation(new MethodArgumentNotValidException(param, result));

        assertThat(pd.getStatus()).isEqualTo(400);
        assertThat(pd.getProperties()).containsEntry("errors",
                Map.of("email", "must be an email", "name", "too long"));
    }

    @Test
    void deniedIntegrityAndIllegalArgument() {
        assertThat(advice.denied(new AccessDeniedException("x")).getStatus()).isEqualTo(403);
        ProblemDetail integrity = advice.integrity(new DataIntegrityViolationException("uk_users_email"));
        assertThat(integrity.getStatus()).isEqualTo(409);
        assertThat(integrity.getDetail()).doesNotContain("uk_users_email");
        assertThat(advice.illegal(new IllegalArgumentException("bad uuid")).getDetail()).isEqualTo("bad uuid");
    }

    @Test
    void pageResponseMapsContentAndPaging() {
        PageResponse<String> page = PageResponse.of(
                new PageImpl<>(List.of(1, 2), PageRequest.of(1, 2), 5), i -> "n" + i);

        assertThat(page.content()).containsExactly("n1", "n2");
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(page.totalPages()).isEqualTo(3);
    }

    @SuppressWarnings("unused")
    private void sample(String body) {
    }
}
