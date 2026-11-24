package net.bombonato.olympus.auth.api;

import java.util.UUID;

public record TenantRef(UUID id, String key, String name) {
}
