package net.bombonato.olympus.core;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.bombonato.olympus.common.security.OlympusPrincipal;

public final class TestPrincipals {

    private TestPrincipals() {
    }

    public static OlympusPrincipal of(UUID id, String tenant, boolean root, String... perms) {
        Set<String> permissions = perms.length == 0 ? Set.of() : Set.of(perms);
        return new OlympusPrincipal(
                id, "ada", "Ada Lovelace", "ada@olympus.local", tenant, UUID.randomUUID(), root, permissions, List.of(), "en");
    }
}
