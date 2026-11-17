package net.bombonato.olympus.registry.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;

/**
 * Stateless validation of module definitions. Field problems → {@link ModuleValidationException} (400);
 * collisions with core permissions → 409. Cross-module uniqueness is checked by {@link ModuleService}.
 */
@Component
public class ModuleValidator {

    public static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    public static final Pattern PERMISSION_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{2,99}$");
    public static final Set<String> RESERVED_PREFIXES = Set.of("auth", "registry", "core", "modules", "internal",
            "actuator");

    private static final Set<String> CORE_PERMISSIONS = Arrays.stream(CorePermission.values())
            .map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /** {@code example-tasks} → {@code EXAMPLE_TASKS_}. */
    public static String permissionPrefix(String moduleKey) {
        return moduleKey.toUpperCase(Locale.ROOT).replace('-', '_') + "_";
    }

    public static boolean isCorePermission(String key) {
        return CORE_PERMISSIONS.contains(key);
    }

    public ValidModule validate(ModuleRequest r) {
        Map<String, String> errors = new LinkedHashMap<>();

        String key = trim(r.key());
        String name = trim(r.name());
        String baseUrl = trim(r.baseUrl());
        String routePrefix = trim(r.routePrefix());
        String healthPath = trim(r.healthPath());

        if (key == null) {
            errors.put("key", "key is required");
        } else if (!KEY_PATTERN.matcher(key).matches()) {
            errors.put("key", "key must match " + KEY_PATTERN.pattern());
        }
        if (name == null) {
            errors.put("name", "name is required");
        } else if (name.length() > 200) {
            errors.put("name", "name must have at most 200 characters");
        }
        if (routePrefix == null) {
            errors.put("routePrefix", "routePrefix is required");
        } else if (!KEY_PATTERN.matcher(routePrefix).matches()) {
            errors.put("routePrefix", "routePrefix must match " + KEY_PATTERN.pattern());
        } else if (RESERVED_PREFIXES.contains(routePrefix)) {
            errors.put("routePrefix", "routePrefix '" + routePrefix + "' is reserved");
        }
        String baseUrlError = baseUrlError(baseUrl);
        if (baseUrlError != null) {
            errors.put("baseUrl", baseUrlError);
        } else {
            baseUrl = normalizeBaseUrl(baseUrl);
        }
        if (healthPath == null) {
            healthPath = ModuleEntity.DEFAULT_HEALTH_PATH;
        } else if (!healthPath.startsWith("/")) {
            errors.put("healthPath", "healthPath must start with '/'");
        }

        List<PermissionDto> permissions = validatePermissions(key, r.permissions(), errors);
        Set<String> declared = permissions.stream().map(PermissionDto::key).collect(Collectors.toSet());
        List<MenuItem> menuItems = validateMenu(r.menuItems(), declared, errors);
        List<String> publicPaths = validatePublicPaths(r.publicPaths(), errors);

        if (!errors.isEmpty()) {
            throw new ModuleValidationException(errors);
        }

        List<String> coreClashes = permissions.stream().map(PermissionDto::key)
                .filter(ModuleValidator::isCorePermission).toList();
        if (!coreClashes.isEmpty()) {
            throw ApiException.conflict("Permission keys collide with core permissions: " + coreClashes);
        }

        return new ValidModule(key, name, trim(r.description()), trim(r.version()), baseUrl, routePrefix, healthPath,
                trim(r.uiUrl()), trim(r.icon()), menuItems, permissions, publicPaths,
                r.i18n() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(r.i18n()));
    }

    static String baseUrlError(String baseUrl) {
        if (baseUrl == null) {
            return "baseUrl is required";
        }
        try {
            URI uri = new URI(baseUrl);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return "baseUrl must be an http or https URL";
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return "baseUrl must include a host";
            }
            if (uri.getQuery() != null || uri.getFragment() != null) {
                return "baseUrl must not contain a query or fragment";
            }
            return null;
        } catch (URISyntaxException e) {
            return "baseUrl is not a valid URL";
        }
    }

    /** Validates a base URL for outbound calls (manifest preview) → 400 when invalid. */
    public static String requireValidBaseUrl(String baseUrl) {
        String trimmed = trim(baseUrl);
        String error = baseUrlError(trimmed);
        if (error != null) {
            throw new ModuleValidationException(Map.of("baseUrl", error));
        }
        return normalizeBaseUrl(trimmed);
    }

    static String normalizeBaseUrl(String baseUrl) {
        String s = baseUrl;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static List<PermissionDto> validatePermissions(String moduleKey, List<PermissionDto> input,
            Map<String, String> errors) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        String prefix = moduleKey != null && KEY_PATTERN.matcher(moduleKey).matches() ? permissionPrefix(moduleKey)
                : null;
        List<PermissionDto> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < input.size(); i++) {
            PermissionDto p = input.get(i);
            String field = "permissions[" + i + "].key";
            String pk = p == null ? null : trim(p.key());
            if (pk == null) {
                errors.putIfAbsent(field, "permission key is required");
                continue;
            }
            if (!PERMISSION_PATTERN.matcher(pk).matches()) {
                errors.putIfAbsent(field, "permission key '" + pk + "' must match " + PERMISSION_PATTERN.pattern());
            } else if (prefix != null && !pk.startsWith(prefix)) {
                errors.putIfAbsent(field, "permission key '" + pk + "' must start with '" + prefix + "'");
            } else if (!seen.add(pk)) {
                errors.putIfAbsent(field, "duplicate permission key '" + pk + "'");
            }
            String description = trim(p.description());
            if (description != null && description.length() > 500) {
                errors.putIfAbsent("permissions[" + i + "].description", "description must have at most 500 characters");
            }
            out.add(new PermissionDto(pk, description));
        }
        return out;
    }

    private static List<MenuItem> validateMenu(List<MenuItem> input, Set<String> declared, Map<String, String> errors) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        for (int i = 0; i < input.size(); i++) {
            MenuItem m = input.get(i);
            String field = "menuItems[" + i + "]";
            if (m == null) {
                errors.putIfAbsent(field, "menu item must not be null");
                continue;
            }
            String label = trim(m.label());
            String labelKey = trim(m.labelKey());
            String path = trim(m.path());
            String permission = trim(m.permission());
            if (label == null && labelKey == null) {
                errors.putIfAbsent(field + ".label", "label or labelKey is required");
            }
            if (path == null) {
                errors.putIfAbsent(field + ".path", "path is required");
            }
            if (permission != null && !declared.contains(permission)) {
                errors.putIfAbsent(field + ".permission",
                        "permission '" + permission + "' is not declared by this module");
            }
            out.add(new MenuItem(label, labelKey, path, trim(m.icon()), permission));
        }
        return out;
    }

    private static List<String> validatePublicPaths(List<String> input, Map<String, String> errors) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < input.size(); i++) {
            String p = trim(input.get(i));
            if (p == null || !p.startsWith("/")) {
                errors.putIfAbsent("publicPaths[" + i + "]", "public path must start with '/'");
            } else {
                out.add(p);
            }
        }
        return List.copyOf(out);
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
