package net.bombonato.olympus.core.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.core.TestPrincipals;

class FileAccessPolicyTest {

    private final UUID self = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private final UUID other = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Test
    void uploadAllowsFileUploadPermissionOrOwnAvatar() {
        OlympusPrincipal uploader = TestPrincipals.of(self, "default", false, CorePermission.FILE_UPLOAD.name());
        OlympusPrincipal plain = TestPrincipals.of(self, "default", false);
        OlympusPrincipal root = TestPrincipals.of(self, "default", true);

        assertTrue(FileAccessPolicy.canUpload(uploader, "project", "p1"));
        assertTrue(FileAccessPolicy.canUpload(root, "project", "p1"));
        assertTrue(FileAccessPolicy.canUpload(plain, "user", self.toString()));
        assertTrue(FileAccessPolicy.canUpload(plain, "user", self.toString().toUpperCase()));
        assertFalse(FileAccessPolicy.canUpload(plain, "user", other.toString()));
        assertFalse(FileAccessPolicy.canUpload(plain, "User", self.toString()));
        assertFalse(FileAccessPolicy.canUpload(plain, "project", "p1"));
        assertFalse(FileAccessPolicy.canUpload(null, "user", self.toString()));
    }

    @Test
    void deleteAllowsUploaderOrFileUpload() {
        OlympusPrincipal owner = TestPrincipals.of(self, "default", false);
        OlympusPrincipal stranger = TestPrincipals.of(other, "default", false);
        OlympusPrincipal uploader = TestPrincipals.of(other, "default", false, CorePermission.FILE_UPLOAD.name());

        assertTrue(FileAccessPolicy.canDelete(owner, self));
        assertTrue(FileAccessPolicy.canDelete(uploader, self));
        assertFalse(FileAccessPolicy.canDelete(stranger, self));
        assertFalse(FileAccessPolicy.canDelete(owner, null));
        assertFalse(FileAccessPolicy.canDelete(null, self));
    }

    @Test
    void readIsPublicOrSameTenant() {
        OlympusPrincipal local = TestPrincipals.of(self, "default", false);
        OlympusPrincipal otherTenant = TestPrincipals.of(self, "acme", false);
        OlympusPrincipal root = TestPrincipals.of(self, "acme", true);

        assertEquals(FileAccessPolicy.Decision.ALLOW, FileAccessPolicy.read(null, "default", true));
        assertEquals(FileAccessPolicy.Decision.ALLOW, FileAccessPolicy.read(otherTenant, "default", true));
        assertEquals(FileAccessPolicy.Decision.AUTH_REQUIRED, FileAccessPolicy.read(null, "default", false));
        assertEquals(FileAccessPolicy.Decision.ALLOW, FileAccessPolicy.read(local, "default", false));
        assertEquals(FileAccessPolicy.Decision.HIDDEN, FileAccessPolicy.read(otherTenant, "default", false));
        assertEquals(FileAccessPolicy.Decision.HIDDEN, FileAccessPolicy.read(root, "default", false));
    }
}
