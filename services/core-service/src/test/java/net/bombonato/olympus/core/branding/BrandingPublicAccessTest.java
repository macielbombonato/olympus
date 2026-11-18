package net.bombonato.olympus.core.branding;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusPrincipal;

/**
 * The real security filter chain with core-service's `public-get-paths`: GET /branding is open (login page and tab
 * title are branded before sign-in), PUT /branding and every other path still need a bearer token.
 */
class BrandingPublicAccessTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(OlympusSecurityAutoConfiguration.class)
    static class Config {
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

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void start() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertyValues.of(
                "olympus.public-get-paths[0]=/branding",
                "olympus.jwks-uri=http://localhost:1/jwks.json",
                "olympus.internal-key=test-key").applyTo(context);
        context.register(Config.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void getIsPublicAndExposesOnlyNameAndPalette() throws Exception {
        mvc.perform(get("/branding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appName").value("Acme"))
                .andExpect(jsonPath("$.paletteId").value("forest"))
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void putWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(put("/branding").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appName\":\"Hacked\",\"paletteId\":\"slate\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void otherPathsStillRequireAuthentication() throws Exception {
        mvc.perform(get("/audit")).andExpect(status().isUnauthorized());
        mvc.perform(get("/custom-fields")).andExpect(status().isUnauthorized());
    }
}
