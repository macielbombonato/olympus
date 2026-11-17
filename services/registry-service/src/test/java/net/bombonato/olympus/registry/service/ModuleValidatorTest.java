package net.bombonato.olympus.registry.service;

import static net.bombonato.olympus.registry.TestData.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;

class ModuleValidatorTest {

    private final ModuleValidator validator = new ModuleValidator();

    private static Map<String, String> errorsOf(ModuleRequest r) {
        try {
            new ModuleValidator().validate(r);
        } catch (ModuleValidationException e) {
            return e.errors();
        }
        throw new AssertionError("expected validation failure");
    }

    @Test
    void acceptsValidModuleAndNormalises() {
        ModuleRequest r = new ModuleRequest(" example ", "Example", "", null, "http://example:8090/", "example", null,
                null, null, null,
                List.of(new MenuItem("Tasks", "menu.tasks", "tasks", null, "EXAMPLE_TASK_READ")),
                List.of(new PermissionDto("EXAMPLE_TASK_READ", "Read tasks")),
                List.of("/ui/**", "/ui/**", "/actuator/health"), null, null);

        ValidModule v = validator.validate(r);

        assertThat(v.key()).isEqualTo("example");
        assertThat(v.baseUrl()).isEqualTo("http://example:8090");
        assertThat(v.healthPath()).isEqualTo("/actuator/health");
        assertThat(v.description()).isNull();
        assertThat(v.publicPaths()).containsExactly("/ui/**", "/actuator/health");
        assertThat(v.i18n()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Example", "1abc", "a", "ab_c", "a b", "abcdefghijabcdefghijabcdefghijabcdefghijX"})
    void rejectsInvalidKeys(String key) {
        assertThat(errorsOf(request(key, "example", List.of(), List.of()))).containsKey("key");
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth", "registry", "core", "modules", "internal", "actuator"})
    void rejectsReservedRoutePrefixes(String prefix) {
        assertThat(errorsOf(request("example", prefix, List.of(), List.of())))
                .containsEntry("routePrefix", "routePrefix '" + prefix + "' is reserved");
    }

    @Test
    void rejectsInvalidRoutePrefixPattern() {
        assertThat(errorsOf(request("example", "Bad/Prefix", List.of(), List.of()))).containsKey("routePrefix");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example", "example:8090", "http://", "not a url", "http://x/?q=1"})
    void rejectsNonHttpBaseUrls(String baseUrl) {
        ModuleRequest r = new ModuleRequest("example", "Example", null, null, baseUrl, "example", null, null, null,
                null, null, null, null, null, null);
        assertThat(errorsOf(r)).containsKey("baseUrl");
    }

    @Test
    void requiresMandatoryFields() {
        ModuleRequest r = new ModuleRequest(null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        assertThat(errorsOf(r)).containsKeys("key", "name", "baseUrl", "routePrefix");
    }

    @Test
    void permissionKeysMustUseModulePrefix() {
        Map<String, String> errors = errorsOf(request("example-tasks", "tasks",
                List.of(new PermissionDto("EXAMPLE_TASKS_READ", null), new PermissionDto("OTHER_READ", null)),
                List.of()));
        assertThat(errors).containsOnlyKeys("permissions[1].key");
        assertThat(errors.get("permissions[1].key")).contains("EXAMPLE_TASKS_");
    }

    @Test
    void permissionKeysMustMatchPatternAndBeUnique() {
        Map<String, String> errors = errorsOf(request("example", "example",
                List.of(new PermissionDto("example_read", null), new PermissionDto("EXAMPLE_A", null),
                        new PermissionDto("EXAMPLE_A", null)),
                List.of()));
        assertThat(errors).containsKeys("permissions[0].key", "permissions[2].key");
    }

    @Test
    void permissionColliding_withCorePermission_isConflict() {
        // Module key "user" → prefix USER_, so USER_LIST passes the prefix rule but is a core permission.
        assertThatThrownBy(() -> validator.validate(request("user", "user",
                List.of(new PermissionDto("USER_LIST", null)), List.of())))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void menuPermissionMustBeDeclaredByModule() {
        Map<String, String> errors = errorsOf(request("example", "example",
                List.of(new PermissionDto("EXAMPLE_READ", null)),
                List.of(new MenuItem("Ok", null, "ok", null, "EXAMPLE_READ"),
                        new MenuItem("Open", null, "open", null, null),
                        new MenuItem("Bad", null, "bad", null, "USER_LIST"))));
        assertThat(errors).containsOnlyKeys("menuItems[2].permission");
    }

    @Test
    void menuItemNeedsLabelAndPath() {
        Map<String, String> errors = errorsOf(request("example", "example", List.of(),
                List.of(new MenuItem(null, null, null, null, null))));
        assertThat(errors).containsKeys("menuItems[0].label", "menuItems[0].path");
    }

    @Test
    void publicPathsMustBeAbsolute() {
        ModuleRequest r = new ModuleRequest("example", "Example", null, null, "https://x.io", "example", null, null,
                null, null, null, null, List.of("ui/**"), null, null);
        assertThat(errorsOf(r)).containsKey("publicPaths[0]");
    }

    @Test
    void permissionPrefixReplacesDashes() {
        assertThat(ModuleValidator.permissionPrefix("my-mod")).isEqualTo("MY_MOD_");
    }
}
