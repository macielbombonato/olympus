package net.bombonato.olympus.sdk.manifest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The module manifest served at {@code GET /.well-known/module-manifest} and imported by the registry.
 * Build it with {@link #builder(String, String, String)}; {@code build()} applies the registry rules so a bad
 * manifest fails at startup instead of at registration.
 */
public record ModuleManifest(
        String key,
        String name,
        String version,
        String description,
        String routePrefix,
        String healthPath,
        Ui ui,
        List<MenuItem> menu,
        List<Permission> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n) {

    public static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    public static final Pattern PERMISSION_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{2,99}$");
    public static final String DEFAULT_HEALTH_PATH = "/actuator/health";
    public static final List<String> DEFAULT_PUBLIC_PATHS = List.of("/ui/**", "/.well-known/**", DEFAULT_HEALTH_PATH);

    public record Ui(String url, String icon) {
    }

    public record MenuItem(String label, String labelKey, String path, String icon, String permission) {
    }

    public record Permission(String key, String description) {
    }

    public static Builder builder(String key, String name, String version) {
        return new Builder(key, name, version);
    }

    /** {@code example-tasks} → {@code EXAMPLE_TASKS_}. */
    public static String permissionPrefix(String key) {
        return key.toUpperCase(Locale.ROOT).replace('-', '_') + "_";
    }

    /** Gateway path of the module: {@code /api/modules/<routePrefix>/}. */
    public String gatewayPath() {
        return "/api/modules/" + routePrefix + "/";
    }

    public Set<String> permissionKeys() {
        return permissions.stream().map(Permission::key).collect(Collectors.toUnmodifiableSet());
    }

    public static final class Builder {
        private final String key;
        private final String name;
        private final String version;
        private String description;
        private String routePrefix;
        private String healthPath = DEFAULT_HEALTH_PATH;
        private String uiIcon;
        private boolean ui;
        private final List<MenuItem> menu = new ArrayList<>();
        private final List<Permission> permissions = new ArrayList<>();
        private List<String> publicPaths = DEFAULT_PUBLIC_PATHS;
        private final Map<String, Object> i18n = new LinkedHashMap<>();

        private Builder(String key, String name, String version) {
            this.key = key;
            this.name = name;
            this.version = version;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        /** Defaults to the key. */
        public Builder routePrefix(String routePrefix) {
            this.routePrefix = routePrefix;
            return this;
        }

        public Builder healthPath(String healthPath) {
            this.healthPath = healthPath;
            return this;
        }

        /** Declares a UI served at {@code /ui/index.html} (manifest url {@code /api/modules/<prefix>/ui/index.html}). */
        public Builder ui(String icon) {
            this.ui = true;
            this.uiIcon = icon;
            return this;
        }

        public Builder menu(String label, String labelKey, String path, String icon, String permission) {
            menu.add(new MenuItem(label, labelKey, path, icon, permission));
            return this;
        }

        public Builder permission(String key, String description) {
            permissions.add(new Permission(key, description));
            return this;
        }

        /** Replaces the defaults {@link #DEFAULT_PUBLIC_PATHS}; keep them unless you know why. */
        public Builder publicPaths(List<String> paths) {
            this.publicPaths = List.copyOf(paths);
            return this;
        }

        /** Messages of one locale (e.g. {@code "pt-BR"}); every menu {@code labelKey} needs {@code en} and {@code pt-BR}. */
        public Builder i18n(String locale, Map<String, ?> messages) {
            i18n.put(locale, messages);
            return this;
        }

        public ModuleManifest build() {
            String prefix = routePrefix == null ? key : routePrefix;
            require(key != null && KEY_PATTERN.matcher(key).matches(), "key must match " + KEY_PATTERN.pattern());
            require(KEY_PATTERN.matcher(prefix).matches(), "routePrefix must match " + KEY_PATTERN.pattern());
            require(name != null && !name.isBlank(), "name is required");
            require(healthPath != null && healthPath.startsWith("/"), "healthPath must start with '/'");
            require(!permissions.isEmpty(), "a module declares at least one permission");
            String expectedPrefix = permissionPrefix(key);
            for (Permission permission : permissions) {
                require(permission.key() != null && PERMISSION_PATTERN.matcher(permission.key()).matches()
                        && permission.key().startsWith(expectedPrefix),
                        "permission '" + permission.key() + "' must match " + PERMISSION_PATTERN.pattern()
                                + " and start with " + expectedPrefix);
            }
            Set<String> declared = permissions.stream().map(Permission::key).collect(Collectors.toSet());
            for (MenuItem item : menu) {
                require(item.permission() == null || declared.contains(item.permission()),
                        "menu '" + item.path() + "' uses undeclared permission " + item.permission());
            }
            Ui uiValue = ui ? new Ui("/api/modules/" + prefix + "/ui/index.html", uiIcon) : null;
            return new ModuleManifest(key, name, version, description, prefix, healthPath, uiValue, List.copyOf(menu),
                    List.copyOf(permissions), List.copyOf(publicPaths),
                    Collections.unmodifiableMap(new LinkedHashMap<>(i18n)));
        }

        private static void require(boolean condition, String message) {
            if (!condition) {
                throw new IllegalStateException("Invalid module manifest: " + message);
            }
        }
    }
}
