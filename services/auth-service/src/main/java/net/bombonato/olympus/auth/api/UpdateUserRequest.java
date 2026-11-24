package net.bombonato.olympus.auth.api;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateUserRequest(
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Email @Size(max = 320) String email,
        @Size(max = 40) String mobile,
        @Size(max = 16) String locale,
        @NotNull List<UUID> groupIds,
        @NotNull List<String> permissions,
        UUID avatarFileId,
        /** Destination tenant. Omitted or equal to the current one = no move; requires TENANT_LIST + TENANT_EDIT otherwise. rootuser may be moved. */
        UUID tenantId,
        /**
         * Tenants the user may enter (the home tenant is always added). Omitted = unchanged; a change requires
         * TENANT_LIST + TENANT_EDIT. Removing a tenant revokes every session of the user.
         */
        List<UUID> tenantIds) {
}
