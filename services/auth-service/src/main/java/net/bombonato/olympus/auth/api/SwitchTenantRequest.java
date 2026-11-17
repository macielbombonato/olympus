package net.bombonato.olympus.auth.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record SwitchTenantRequest(@NotNull UUID tenantId) {
}
