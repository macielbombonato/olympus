package net.bombonato.olympus.core.branding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.security.PermissionChecker;
import net.bombonato.olympus.core.TestPrincipals;

/** Method-security rules of {@link BrandingController}: update needs BRANDING_MANAGE (root bypasses). */
class BrandingControllerSecurityTest {

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean("perm")
        PermissionChecker perm() {
            return new PermissionChecker();
        }

        @Bean
        BrandingService brandingService() {
            return new BrandingService(null, null, null) {
                @Override
                public BrandingResponse get() {
                    return new BrandingResponse("Acme", "forest");
                }

                @Override
                public BrandingResponse update(OlympusPrincipal caller, BrandingRequest request) {
                    return new BrandingResponse(request.appName(), request.paletteId());
                }
            };
        }

        @Bean
        BrandingController brandingController(BrandingService service) {
            return new BrandingController(service);
        }
    }

    private AnnotationConfigApplicationContext context;
    private BrandingController controller;

    private static final BrandingRequest REQUEST = new BrandingRequest("New", "sunset");

    @BeforeEach
    void start() {
        // Plain application context (no Spring Boot test support): only method security is under test.
        context = new AnnotationConfigApplicationContext(Config.class);
        controller = context.getBean(BrandingController.class);
    }

    @AfterEach
    void clear() {
        context.close();
        SecurityContextHolder.clearContext();
    }

    private static void login(OlympusPrincipal principal) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").claim("sub", principal.username()).build();
        SecurityContextHolder.getContext()
                .setAuthentication(new OlympusAuthentication(principal, jwt, List.of()));
    }

    @Test
    void anyoneCanReadBrandingEvenWithoutAuthentication() {
        assertEquals(new BrandingResponse("Acme", "forest"), controller.get());
    }

    @Test
    void userWithoutPermissionCannotUpdate() {
        login(TestPrincipals.of(UUID.randomUUID(), "default", false, "USER_LIST"));
        assertThrows(AccessDeniedException.class, () -> controller.update(REQUEST));
    }

    @Test
    void anonymousCannotUpdate() {
        assertThrows(Exception.class, () -> controller.update(REQUEST));
    }

    @Test
    void userWithBrandingManageCanUpdate() {
        login(TestPrincipals.of(UUID.randomUUID(), "default", false, "BRANDING_MANAGE"));
        assertEquals("New", controller.update(REQUEST).appName());
    }

    @Test
    void rootBypassesThePermission() {
        login(TestPrincipals.of(UUID.randomUUID(), "default", true));
        assertEquals("New", controller.update(REQUEST).appName());
    }
}
