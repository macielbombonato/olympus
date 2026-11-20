package net.bombonato.olympus.registry.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;

class ModuleValidatorEdgeCasesTest {

    private static ModuleRequest req(String key, String name, String baseUrl, String healthPath,
            List<MenuItem> menu, List<PermissionDto> perms, List<String> publicPaths) {
        return new ModuleRequest(key, name, null, null, baseUrl, "example", healthPath, null, null, null, menu, perms,
                publicPaths, null, null);
    }

    private static Map<String, String> errorsOf(ModuleRequest r) {
        try {
            new ModuleValidator().validate(r);
        } catch (ModuleValidationException e) {
            return e.errors();
        }
        throw new AssertionError("expected validation failure");
    }

    @Test
    void longNameAndRelativeHealthPath() {
        Map<String, String> errors = errorsOf(req("example", "n".repeat(201), "http://example:8090", "health",
                null, null, null));
        assertThat(errors).containsKeys("name", "healthPath");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http:///nohost", "http://example:8090?x=1", "http://example:8090#frag", "ftp://x",
            "example:8090", "http://exa mple"})
    void rejectsUnusableBaseUrls(String url) {
        assertThat(errorsOf(req("example", "Example", url, null, null, null, null))).containsKey("baseUrl");
    }

    @Test
    void permissionEntriesAreCheckedOneByOne() {
        List<PermissionDto> perms = Arrays.asList(null, new PermissionDto("EXAMPLE_READ", "d".repeat(501)),
                new PermissionDto("EXAMPLE_READ", "dup"));
        Map<String, String> errors = errorsOf(req("example", "Example", "http://example:8090", null, null, perms,
                null));
        assertThat(errors).containsKeys("permissions[0].key", "permissions[1].description", "permissions[2].key");
    }

    @Test
    void invalidModuleKeySkipsThePrefixRule() {
        Map<String, String> errors = errorsOf(req("Bad Key", "Example", "http://example:8090", null, null,
                List.of(new PermissionDto("ANY_READ", "r")), null));
        assertThat(errors).containsKey("key").doesNotContainKey("permissions[0].key");
    }

    @Test
    void menuEntriesNeedLabelPathAndDeclaredPermission() {
        List<MenuItem> menu = Arrays.asList(null, new MenuItem(null, null, null, null, "EXAMPLE_WRITE"));
        Map<String, String> errors = errorsOf(req("example", "Example", "http://example:8090", null, menu,
                List.of(new PermissionDto("EXAMPLE_READ", "r")), null));
        assertThat(errors).containsKeys("menuItems[0]", "menuItems[1].label", "menuItems[1].path",
                "menuItems[1].permission");
    }

    @Test
    void publicPathsMustBeAbsolute() {
        Map<String, String> errors = errorsOf(req("example", "Example", "http://example:8090", null, null, null,
                Arrays.asList("/ok/**", "relative", null)));
        assertThat(errors).containsKeys("publicPaths[1]", "publicPaths[2]").doesNotContainKey("publicPaths[0]");
    }

    @Test
    void manifestDefaultsDoNotOverrideExplicitLists() {
        Manifest mf = new Manifest("example", "Example", "1", "d", "example", "/h", null,
                List.of(new MenuItem("M", null, "m", null, null)), List.of(new PermissionDto("EXAMPLE_A", "a")),
                List.of("/m/**"), Map.of("en", Map.of()));
        ModuleRequest explicit = new ModuleRequest("example", "Mine", "", null, "http://x", null, null, null, null,
                null, List.of(), List.of(), List.of("/mine/**"), Map.of(), true);

        ModuleRequest merged = explicit.withDefaultsFrom(mf);

        assertThat(merged.name()).isEqualTo("Mine");
        assertThat(merged.description()).isEqualTo("d");
        assertThat(merged.menuItems()).isEmpty();
        assertThat(merged.permissions()).isEmpty();
        assertThat(merged.publicPaths()).containsExactly("/mine/**");
        assertThat(merged.i18n()).isEmpty();
        assertThat(merged.uiUrl()).isNull();
        assertThat(merged.icon()).isNull();
        assertThat(merged.shouldImportManifest()).isTrue();
    }
}
