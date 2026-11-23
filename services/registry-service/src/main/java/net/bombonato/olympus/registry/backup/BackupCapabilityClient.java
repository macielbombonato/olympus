package net.bombonato.olympus.registry.backup;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.config.ModuleHttpConfig;
import net.bombonato.olympus.registry.service.ManifestClient;

/**
 * Reads the optional backup contract from a module manifest:
 * {@code "capabilities": ["backup"]} and/or {@code "backup": {"exportPath": "...", "importPath": "..."}}.
 * Paths default to {@value #DEFAULT_EXPORT_PATH} / {@value #DEFAULT_IMPORT_PATH} and must live under
 * {@code /internal/} so the gateway never exposes them.
 */
@Component
public class BackupCapabilityClient {

    public static final String DEFAULT_EXPORT_PATH = Manifest.DEFAULT_BACKUP_EXPORT_PATH;
    public static final String DEFAULT_IMPORT_PATH = Manifest.DEFAULT_BACKUP_IMPORT_PATH;
    static final int MAX_MANIFEST_BYTES = 1024 * 1024;

    public record BackupCapability(boolean supported, String exportPath, String importPath, String reason) {

        static BackupCapability unsupported(String reason) {
            return new BackupCapability(false, null, null, reason);
        }
    }

    private final RestClient client;
    private final ObjectMapper mapper;

    public BackupCapabilityClient(@Qualifier(ModuleHttpConfig.MODULE_REST_CLIENT) RestClient client,
            ObjectMapper mapper) {
        this.client = client;
        this.mapper = mapper;
    }

    public BackupCapability fetch(String baseUrl) {
        String body;
        try {
            body = client.get().uri(URI.create(trimSlash(baseUrl) + ManifestClient.MANIFEST_PATH))
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> response.getStatusCode().is2xxSuccessful()
                            ? readLimited(response.getBody()) : null);
        } catch (RestClientException | IllegalArgumentException ex) {
            return BackupCapability.unsupported("Manifest unreachable: " + rootMessage(ex));
        }
        if (body == null) {
            return BackupCapability.unsupported("Manifest unreachable or too large");
        }
        return parse(body);
    }

    BackupCapability parse(String body) {
        JsonNode manifest;
        try {
            manifest = mapper.readTree(body);
        } catch (IOException ex) {
            return BackupCapability.unsupported("Manifest is not valid JSON");
        }
        boolean declared = false;
        for (JsonNode capability : manifest.path("capabilities")) {
            declared |= "backup".equals(capability.asText());
        }
        JsonNode backup = manifest.path("backup");
        if (!declared && !backup.isObject()) {
            return BackupCapability.unsupported("The module does not declare the backup capability");
        }
        String exportPath = backup.path("exportPath").asText(DEFAULT_EXPORT_PATH);
        String importPath = backup.path("importPath").asText(DEFAULT_IMPORT_PATH);
        if (!Manifest.isSafeBackupPath(exportPath) || !Manifest.isSafeBackupPath(importPath)) {
            return BackupCapability.unsupported("Backup paths must be under /internal/");
        }
        return new BackupCapability(true, exportPath, importPath, null);
    }

    private static String readLimited(InputStream in) throws IOException {
        if (in == null) {
            return null;
        }
        byte[] bytes = in.readNBytes(MAX_MANIFEST_BYTES + 1);
        return bytes.length > MAX_MANIFEST_BYTES ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    static String rootMessage(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    private static String trimSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
