package net.bombonato.olympus.core.files;

import java.nio.file.Path;

public record StoredFileContent(
        Path path,
        String contentType,
        String originalName,
        boolean publicRead,
        long size) {
}
