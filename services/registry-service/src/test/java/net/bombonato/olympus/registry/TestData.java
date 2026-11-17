package net.bombonato.olympus.registry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionEntity;

public final class TestData {

    private TestData() {
    }

    public static OlympusPrincipal principal(boolean root, String... perms) {
        return new OlympusPrincipal(UUID.randomUUID(), "alice", "Alice", "alice@olympus.local", "default",
                UUID.randomUUID(), root, Set.of(perms), List.of(), "en");
    }

    public static ModuleRequest request(String key, String prefix, List<PermissionDto> perms, List<MenuItem> menu) {
        return new ModuleRequest(key, "Example", null, "1.0.0", "http://example:8090", prefix, null, null, null,
                null, menu, perms, List.of("/ui/**"), Map.of(), null);
    }

    public static ModuleEntity module(String key, boolean enabled, List<String> permKeys, List<MenuItem> menu) {
        ModuleEntity m = new ModuleEntity();
        m.setId(UUID.randomUUID());
        m.setKey(key);
        m.setName(key.substring(0, 1).toUpperCase() + key.substring(1));
        m.setBaseUrl("http://" + key + ":8090");
        m.setRoutePrefix(key);
        m.setEnabled(enabled);
        m.setMenuItems(new ArrayList<>(menu));
        permKeys.forEach(k -> m.getPermissions().add(new ModulePermissionEntity(m, k, k + " desc")));
        return m;
    }
}
