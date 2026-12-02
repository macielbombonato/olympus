package net.bombonato.olympus.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;

import net.bombonato.olympus.auth.api.SsoProviderRequest;
import net.bombonato.olympus.auth.api.SsoProviderResponse;
import net.bombonato.olympus.auth.sso.SsoProviderService;

class SsoProviderControllerTest {

    private final SsoProviderService service = mock(SsoProviderService.class);
    private final SsoProviderController controller = new SsoProviderController(service);

    @Test
    void everyEndpointRequiresSsoManage() {
        assertThat(Arrays.stream(SsoProviderController.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers())))
                .hasSize(5)
                .allSatisfy(m -> assertThat(m.getAnnotation(PreAuthorize.class).value()).isEqualTo("@perm.has('SSO_MANAGE')"));
        assertThat(SsoProviderController.class.getAnnotation(RequestMapping.class).value()).containsExactly("/sso/providers");
    }

    @Test
    void delegatesToTheService() {
        UUID id = UUID.randomUUID();
        SsoProviderRequest request = new SsoProviderRequest("okta", null, "Okta", "https://x", "c", null, null, true,
                false, id, null);
        SsoProviderResponse response = new SsoProviderResponse(id, "okta", "OIDC", "Okta", "https://x", "c", false,
                "openid", true, false, id, "acme", "Acme", null, "https://o/api/auth/sso/okta/callback", true, null, null);
        when(service.list()).thenReturn(List.of(response));
        when(service.get(id)).thenReturn(response);
        when(service.create(request)).thenReturn(response);
        when(service.update(id, request)).thenReturn(response);

        assertThat(controller.list()).containsExactly(response);
        assertThat(controller.get(id)).isSameAs(response);
        assertThat(controller.create(request)).isSameAs(response);
        assertThat(controller.update(id, request)).isSameAs(response);
        assertThat(controller.delete(id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).delete(id);
    }
}
