package net.bombonato.olympus.core.files;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FileContentTypesTest {

    @Test
    void stripsParametersAndAliasesJpeg() {
        assertEquals("image/png", FileContentTypes.sanitize("image/png; charset=binary"));
        assertEquals(".png", FileContentTypes.extension(FileContentTypes.sanitize("image/png; charset=binary")));
        assertEquals("image/jpeg", FileContentTypes.sanitize("image/jpg"));
        assertEquals(".jpg", FileContentTypes.extension("image/jpeg"));
    }

    @Test
    void unknownTypesBecomeOctetStream() {
        assertEquals("application/octet-stream", FileContentTypes.sanitize("application/x-php"));
        assertEquals("application/octet-stream", FileContentTypes.sanitize(null));
        assertEquals("application/octet-stream", FileContentTypes.sanitize("  "));
        assertEquals(".bin", FileContentTypes.extension(FileContentTypes.sanitize("application/x-msdownload")));
    }
}
