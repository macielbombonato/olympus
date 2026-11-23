package net.bombonato.olympus.sdk.manifest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.util.AntPathMatcher;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The module manifest served at {@code GET /.well-known/module-manifest} and imported by the registry.
 * Build it with {@link #builder(String, String, String)}; {@code build()} applies the registry rules so a bad
 * manifest fails at startup instead of at registration.
 *
 * <p>{@code capabilities} and {@code backup} are optional: a module that declares {@link #CAPABILITY_BACKUP}
 * takes part in the platform backup through the endpoints in {@link Backup} (see {@code docs/backup-restore.md}).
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
        Map<String, Object> i18n,
        List<String> capabilities,
        @JsonInclude(JsonInclude.Include.NON_NULL) Backup backup) {

    public static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    public static final Pattern PERMISSION_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{2,99}$");
    public static final Pattern CAPABILITY_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    /** Same rule the registry applies: backup endpoints live under {@code /internal/}, never exposed by the gateway. */
    public static final Pattern BACKUP_PATH_PATTERN = Pattern.compile("^/internal/[A-Za-z0-9/_.-]{1,200}$");
    public static final String DEFAULT_HEALTH_PATH = "/actuator/health";
    public static final List<String> DEFAULT_PUBLIC_PATHS = List.of("/ui/**", "/.well-known/**", DEFAULT_HEALTH_PATH);
    public static final String CAPABILITY_BACKUP = "backup";
    public static final String DEFAULT_BACKUP_EXPORT_PATH = "/internal/olympus/backup/export";
    public static final String DEFAULT_BACKUP_IMPORT_PATH = "/internal/olympus/backup/import";

    public ModuleManifest {
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
    }

    /** Pre-capabilities constructor, kept for source compatibility: no capability, no backup. */
    public ModuleManifest(String key, String name, String version, String description, String routePrefix,
            String healthPath, Ui ui, List<MenuItem> menu, List<Permission> permissions, List<String> publicPaths,
            Map<String, Object> i18n) {
        this(key, name, version, description, routePrefix, healthPath, ui, menu, permissions, publicPaths, i18n,
                List.of(), null);
    }

    public record Ui(String url, String icon) {
    }

    /** Where the platform calls the module to export ({@code GET}) and import ({@code POST}) its own data. */
    public record Backup(String exportPath, String importPath) {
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

    public boolean hasPermission(String permissionKey) {
        return permissionKey != null && permissionKeys().contains(permissionKey);
    }

    public boolean hasCapability(String capability) {
        return capability != null && capabilities.contains(capability);
    }

    /** True when the module takes part in the platform backup. */
    public boolean supportsBackup() {
        return backup != null && hasCapability(CAPABILITY_BACKUP);
    }

    /** True when the nested {@code i18n} tree for {@code locale} contains a leaf text at {@code dotKey}. */
    public boolean hasI18nKey(String locale, String dotKey) {
        if (locale == null || dotKey == null || dotKey.isBlank()) {
            return false;
        }
        Object cursor = i18n.get(locale);
        for (String segment : dotKey.split("\\.")) {
            if (!(cursor instanceof Map<?, ?> map)) {
                return false;
            }
            cursor = map.get(segment);
        }
        return cursor instanceof String text && !text.isBlank();
    }

    public static final class Builder {
        private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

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
        private final Set<String> capabilities = new LinkedHashSet<>();
        private Backup backup;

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

        /** Declares a public menu entry (no permission required). */
        public Builder menu(String label, String labelKey, String path, String icon) {
            return menu(label, labelKey, path, icon, null);
        }

        public Builder menu(MenuItem item) {
            require(item != null, "menu item is required");
            menu.add(item);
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

        /** Declares an optional capability (lowercase, e.g. {@code "backup"}); unknown ones are ignored by the platform. */
        public Builder capability(String capability) {
            require(capability != null && CAPABILITY_PATTERN.matcher(capability).matches(),
                    "capability '" + capability + "' must match " + CAPABILITY_PATTERN.pattern());
            capabilities.add(capability);
            return this;
        }

        /**
         * Takes part in the platform backup with the default endpoints {@value #DEFAULT_BACKUP_EXPORT_PATH} and
         * {@value #DEFAULT_BACKUP_IMPORT_PATH}. The module must implement them (see {@code docs/backup-restore.md}).
         */
        public Builder backup() {
            return backup(DEFAULT_BACKUP_EXPORT_PATH, DEFAULT_BACKUP_IMPORT_PATH);
        }

        /** Takes part in the platform backup with custom endpoints; both must live under {@code /internal/}. */
        public Builder backup(String exportPath, String importPath) {
            this.backup = new Backup(exportPath, importPath);
            capabilities.add(CAPABILITY_BACKUP);
            return this;
        }

        /** Messages of one locale (e.g. {@code "pt-BR"}); every menu {@code labelKey} needs {@code en} and {@code pt-BR}. */
        public Builder i18n(String locale, Map<String, ?> messages) {
            require(locale != null && !locale.isBlank(), "locale is required");
            require(messages != null, "messages map is required");
            Map<String, Object> target = ensureLocaleMap(locale);
            mergeMaps(target, messages);
            return this;
        }

        /** Adds a single dot-separated message (e.g. {@code "menu.tasks"}) into {@code locale}'s nested tree. */
        public Builder i18nMessage(String locale, String dotKey, String message) {
            require(locale != null && !locale.isBlank(), "locale is required");
            require(dotKey != null && !dotKey.isBlank(), "i18n key is required");
            require(message != null, "i18n message is required");
            String[] segments = dotKey.split("\\.", -1);
            Map<String, Object> cursor = ensureLocaleMap(locale);
            for (int i = 0; i < segments.length - 1; i++) {
                String segment = segments[i];
                require(!segment.isBlank(), "i18n key '" + dotKey + "' contains an empty segment");
                Object existing = cursor.get(segment);
                if (existing == null) {
                    Map<String, Object> nested = new LinkedHashMap<>();
                    cursor.put(segment, nested);
                    cursor = nested;
                } else if (existing instanceof Map<?, ?> nestedMap) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> cast = (Map<String, Object>) nestedMap;
                    cursor = cast;
                } else {
                    throw new IllegalStateException("Invalid module manifest: i18n key conflict at '" + dotKey + "'");
                }
            }
            String leaf = segments[segments.length - 1];
            require(!leaf.isBlank(), "i18n key '" + dotKey + "' contains an empty segment");
            require(!(cursor.get(leaf) instanceof Map<?, ?>), "i18n key conflict at '" + dotKey + "'");
            cursor.put(leaf, message);
            return this;
        }

        /** Adds multiple dot-separated entries for {@code locale}. */
        public Builder i18nMessages(String locale, Map<String, String> flatMessages) {
            require(flatMessages != null, "messages map is required");
            flatMessages.forEach((k, v) -> i18nMessage(locale, k, v));
            return this;
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> ensureLocaleMap(String locale) {
            return (Map<String, Object>) i18n.computeIfAbsent(locale, k -> new LinkedHashMap<String, Object>());
        }

        @SuppressWarnings("unchecked")
        private static void mergeMaps(Map<String, Object> target, Map<?, ?> source) {
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                String k = String.valueOf(entry.getKey());
                Object v = entry.getValue();
                if (v instanceof Map<?, ?> srcChild) {
                    Object existing = target.get(k);
                    Map<String, Object> dstChild;
                    if (existing instanceof Map<?, ?> existingMap) {
                        dstChild = (Map<String, Object>) existingMap;
                    } else {
                        dstChild = new LinkedHashMap<>();
                        target.put(k, dstChild);
                    }
                    mergeMaps(dstChild, srcChild);
                } else {
                    target.put(k, v);
                }
            }
        }

        private static Map<String, Object> freezeMap(Map<?, ?> source) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                Object val = entry.getValue();
                copy.put(String.valueOf(entry.getKey()),
                        val instanceof Map<?, ?> nested ? freezeMap(nested) : val);
            }
            return Collections.unmodifiableMap(copy);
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
            Backup backupValue = backup == null && capabilities.contains(CAPABILITY_BACKUP)
                    ? new Backup(DEFAULT_BACKUP_EXPORT_PATH, DEFAULT_BACKUP_IMPORT_PATH)
                    : backup;
            if (backupValue != null) {
                validateBackup(backupValue, publicPaths);
            }
            Ui uiValue = ui ? new Ui("/api/modules/" + prefix + "/ui/index.html", uiIcon) : null;
            return new ModuleManifest(key, name, version, description, prefix, healthPath, uiValue, List.copyOf(menu),
                    List.copyOf(permissions), List.copyOf(publicPaths),
                    freezeMap(i18n), List.copyOf(capabilities), backupValue);
        }

        private static void validateBackup(Backup value, List<String> publicPaths) {
            for (String path : List.of(String.valueOf(value.exportPath()), String.valueOf(value.importPath()))) {
                require(BACKUP_PATH_PATTERN.matcher(path).matches() && !path.contains(".."),
                        "backup path '" + path + "' must match " + BACKUP_PATH_PATTERN.pattern());
                require(publicPaths.stream().noneMatch(pattern -> PATH_MATCHER.match(pattern, path)),
                        "backup path '" + path + "' must not be covered by publicPaths");
            }
            require(!value.exportPath().equals(value.importPath()), "backup exportPath and importPath must differ");
        }

        private static void require(boolean condition, String message) {
            if (!condition) {
                throw new IllegalStateException("Invalid module manifest: " + message);
            }
        }
    }
}
