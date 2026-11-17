package net.bombonato.olympus.core.config;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "core")
public class CoreProperties {

    /** Root directory for uploaded bytes. Overridable with OLYMPUS_FILES_DIR. */
    private Path filesDir = Path.of("./data/files");

    public Path getFilesDir() {
        return filesDir;
    }

    public void setFilesDir(Path filesDir) {
        this.filesDir = filesDir;
    }
}
