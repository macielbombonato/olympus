package net.bombonato.olympus.sdk.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.sdk.autoconfigure.OlympusModuleAutoConfiguration;
import net.bombonato.olympus.sdk.autoconfigure.OlympusModuleSecurityAutoConfiguration;
import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestProvider;

class EndpointPermissionVerifierTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class, SecurityAutoConfiguration.class,
                    OlympusModuleSecurityAutoConfiguration.class, OlympusModuleAutoConfiguration.class))
            .withUserConfiguration(Manifest.class);

    @Test
    void guardedEndpointsStart() {
        runner.withUserConfiguration(Guarded.class).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void endpointWithoutPermissionFailsStartup() {
        runner.withUserConfiguration(Unguarded.class).run(context -> assertThat(context).getFailure()
                .hasMessageContaining("UnguardedController#open").hasMessageContaining("no @RequiresPermission"));
    }

    @Test
    void undeclaredPermissionFailsStartup() {
        runner.withUserConfiguration(Undeclared.class).run(context -> assertThat(context).getFailure()
                .hasMessageContaining("DEMO_UNKNOWN is not declared in the manifest"));
    }

    @Test
    void missingManifestFailsStartup() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class, SecurityAutoConfiguration.class,
                        OlympusModuleSecurityAutoConfiguration.class, OlympusModuleAutoConfiguration.class))
                .run(context -> assertThat(context).getFailure().rootCause()
                        .hasMessageContaining("ModuleManifestProvider"));
    }

    @Configuration
    static class Manifest {
        @Bean
        ModuleManifestProvider manifest() {
            return () -> ModuleManifest.builder("demo", "Demo", "1").permission("DEMO_READ", "Read").build();
        }
    }

    @Configuration
    static class Guarded {
        @Bean
        GuardedController guardedController() {
            return new GuardedController();
        }
    }

    @Configuration
    static class Unguarded {
        @Bean
        UnguardedController unguardedController() {
            return new UnguardedController();
        }
    }

    @Configuration
    static class Undeclared {
        @Bean
        UndeclaredController undeclaredController() {
            return new UndeclaredController();
        }
    }

    @RestController
    static class GuardedController {
        @GetMapping("/items")
        @RequiresPermission("DEMO_READ")
        public String items() {
            return "ok";
        }

        @GetMapping("/ui/info")
        public String publicInfo() {
            return "public";
        }
    }

    @RestController
    static class UnguardedController {
        @GetMapping("/open")
        public String open() {
            return "oops";
        }
    }

    @RestController
    static class UndeclaredController {
        @GetMapping("/other")
        @RequiresPermission("DEMO_UNKNOWN")
        public String other() {
            return "oops";
        }
    }
}
