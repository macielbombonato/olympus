package net.bombonato.olympus.core.files;

import java.util.UUID;

import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.OlympusPrincipal;

/**
 * File permission rules.
 * Upload: {@code FILE_UPLOAD}, or a self-avatar ({@code entity=user} and {@code entityId} = caller).
 * Delete: the uploader or {@code FILE_UPLOAD}.
 * Read: public files are open; otherwise the caller must be authenticated and in the same tenant.
 */
public final class FileAccessPolicy {

    public enum Decision {
        ALLOW,
        AUTH_REQUIRED,
        HIDDEN
    }

    private FileAccessPolicy() {
    }

    public static boolean canUpload(OlympusPrincipal caller, String entity, String entityId) {
        if (caller == null) {
            return false;
        }
        if (caller.has(CorePermission.FILE_UPLOAD.name())) {
            return true;
        }
        return "user".equals(entity)
                && caller.userId() != null
                && entityId != null
                && caller.userId().toString().equalsIgnoreCase(entityId);
    }

    public static boolean canDelete(OlympusPrincipal caller, UUID uploadedBy) {
        if (caller == null) {
            return false;
        }
        if (caller.has(CorePermission.FILE_UPLOAD.name())) {
            return true;
        }
        return uploadedBy != null && uploadedBy.equals(caller.userId());
    }

    public static Decision read(OlympusPrincipal caller, String fileTenant, boolean publicRead) {
        if (publicRead) {
            return Decision.ALLOW;
        }
        if (caller == null) {
            return Decision.AUTH_REQUIRED;
        }
        if (fileTenant != null && fileTenant.equals(caller.tenantKey())) {
            return Decision.ALLOW;
        }
        return Decision.HIDDEN;
    }

    public static boolean sameTenant(OlympusPrincipal caller, String fileTenant) {
        return caller != null && fileTenant != null && fileTenant.equals(caller.tenantKey());
    }
}
