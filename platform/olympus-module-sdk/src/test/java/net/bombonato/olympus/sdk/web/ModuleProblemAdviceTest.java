package net.bombonato.olympus.sdk.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import jakarta.persistence.PersistenceException;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import net.bombonato.olympus.sdk.platform.PlatformUnavailableException;
import net.bombonato.olympus.sdk.tenant.CrossTenantAccessException;
import net.bombonato.olympus.sdk.tenant.TenantMissingException;

class ModuleProblemAdviceTest {

    private final ModuleProblemAdvice advice = new ModuleProblemAdvice();

    @Test
    void apiProblemsKeepTheirStatus() {
        assertThat(advice.problem(ApiProblem.notFound("Note")).getDetail()).isEqualTo("Note not found");
        assertThat(advice.problem(ApiProblem.badRequest("x")).getStatus()).isEqualTo(400);
        assertThat(advice.problem(ApiProblem.conflict("x")).getStatus()).isEqualTo(409);
        assertThat(advice.problem(ApiProblem.forbidden("x")).getStatus()).isEqualTo(403);
        assertThat(new ApiProblem(HttpStatus.GONE, "g").status()).isEqualTo(HttpStatus.GONE);
    }

    @Test
    void validationListsTheFirstErrorPerField() throws Exception {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "note");
        result.addError(new FieldError("note", "title", "required"));
        result.addError(new FieldError("note", "title", "too long"));
        MethodParameter param = new MethodParameter(getClass().getDeclaredMethod("sample", String.class), 0);

        var pd = advice.validation(new MethodArgumentNotValidException(param, result));

        assertThat(pd.getProperties()).containsEntry("errors", Map.of("title", "required"));
    }

    @Test
    void crossTenantLooksLikeNotFoundAndMissingTenantLikeDenied() {
        CrossTenantAccessException cross = new CrossTenantAccessException("Note", UUID.randomUUID(), UUID.randomUUID());
        assertThat(advice.crossTenant(cross).getStatus()).isEqualTo(404);
        assertThat(advice.crossTenant(cross).getDetail()).isEqualTo("Not found");
        assertThat(advice.noTenant(new TenantMissingException()).getStatus()).isEqualTo(403);
        assertThat(advice.denied().getStatus()).isEqualTo(403);
        assertThat(advice.platform(new PlatformUnavailableException("down")).getStatus()).isEqualTo(503);
    }

    @Test
    void persistenceWrappersAreUnwrapped() {
        CrossTenantAccessException cross = new CrossTenantAccessException("Note", UUID.randomUUID(), UUID.randomUUID());
        assertThat(advice.persistence(new TransactionSystemException("commit", new PersistenceException(cross)))
                .getStatus()).isEqualTo(404);
        assertThat(advice.persistence(new JpaSystemException(new RuntimeException(new TenantMissingException())))
                .getStatus()).isEqualTo(403);
        assertThat(advice.persistence(new PersistenceException("disk full")).getStatus()).isEqualTo(500);
    }

    @Test
    void problemResponsesEscapeJson() throws Exception {
        assertThat(ProblemResponses.escape(null)).isEmpty();
        assertThat(ProblemResponses.escape("a\"b\\c\nd\re\tf\u0001g")).isEqualTo("a\\\"b\\\\c\\nd\\re\\tf\\u0001g");

        MockHttpServletResponse res = new MockHttpServletResponse();
        ProblemResponses.write(res, HttpStatus.FORBIDDEN, "No \"tenant\"", null);
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentAsString()).contains("\"detail\":\"No \\\"tenant\\\"\"").contains("\"instance\":\"\"");
    }

    @SuppressWarnings("unused")
    private void sample(String body) {
    }
}
