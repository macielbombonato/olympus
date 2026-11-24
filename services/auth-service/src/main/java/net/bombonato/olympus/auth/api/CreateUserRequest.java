package net.bombonato.olympus.auth.api;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank @Size(max = 100) String username,
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Email @Size(max = 320) String email,
        @Size(max = 40) String mobile,
        @NotBlank @Size(min = 8, max = 200) String password,
        @Size(max = 16) String locale,
        List<UUID> groupIds,
        List<String> permissions,
        UUID tenantId,
        /** Extra tenants the user may enter (the home tenant is always added). Requires TENANT_LIST + TENANT_EDIT. */
        List<UUID> tenantIds) {
}
