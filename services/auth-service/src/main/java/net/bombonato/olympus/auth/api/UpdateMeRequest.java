package net.bombonato.olympus.auth.api;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateMeRequest(
        @NotBlank @Size(max = 200) String name,
        @NotBlank @Email @Size(max = 320) String email,
        @Size(max = 40) String mobile,
        @Size(max = 16) String locale,
        UUID avatarFileId,
        /**
         * Destination home tenant. Omitted or equal to the current one = no move.
         * A different tenant requires TENANT_LIST + TENANT_EDIT (root bypasses) and the client must
         * reissue the session afterwards; groups and direct permissions are not touched.
         */
        UUID tenantId) {
}
