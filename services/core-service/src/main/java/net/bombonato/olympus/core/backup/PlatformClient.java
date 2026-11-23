package net.bombonato.olympus.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.backup.ServiceBackupInfo;
import net.bombonato.olympus.common.backup.ServiceImportReport;
import net.bombonato.olympus.common.security.InternalKeyFilter;

/**
 * HTTP calls core-service makes while orchestrating a backup: the other platform services and the gateway with the
 * internal key, modules directly at their base URL with a short-lived service token. Bodies are streamed both ways.
 */
public class PlatformClient {

    static final String NDJSON = "application/x-ndjson";
    static final String OCTET = "application/octet-stream";
    private static final int MAX_ERROR_BODY = 8 * 1024;

    /** A registered module as reported by registry-service. */
    public record RegistryModule(String key, String name, String version, String baseUrl, boolean enabled,
            String healthStatus, String lastHealthError, Capability backup) {

        public boolean backupSupported() {
            return backup != null && backup.supported();
        }
    }

    /** The module's declared backup contract (paths are under {@code /internal/}). */
    public record Capability(boolean supported, String exportPath, String importPath, String reason) {
    }

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final BackupProperties props;
    private final String internalKey;

    public PlatformClient(HttpClient http, ObjectMapper mapper, BackupProperties props, String internalKey) {
        this.http = http;
        this.mapper = mapper;
        this.props = props;
        this.internalKey = internalKey;
    }

    public ServiceBackupInfo serviceInfo(String service, String baseUrl) {
        HttpResponse<InputStream> response = send(service, internal(baseUrl, "/internal/backup/info")
                .timeout(props.getConnectTimeout().multipliedBy(3)).GET().build());
        return read(service, response, ServiceBackupInfo.class);
    }

    /** Streams the service dump into {@code out}. */
    public void exportService(String service, String baseUrl, OutputStream out) throws IOException {
        HttpResponse<InputStream> response = send(service, internal(baseUrl, "/internal/backup/export")
                .timeout(props.getServiceTimeout()).GET().build());
        try (InputStream body = ok(service, response)) {
            body.transferTo(out);
        }
    }

    public ServiceImportReport importService(String service, String baseUrl, Path dump, boolean dryRun) {
        HttpRequest request = internal(baseUrl, "/internal/backup/import?dryRun=" + dryRun)
                .timeout(props.getServiceTimeout())
                .header("Content-Type", NDJSON)
                .POST(file(dump))
                .build();
        return read(service, send(service, request), ServiceImportReport.class);
    }

    public List<RegistryModule> modules() {
        HttpRequest request = internal(props.getRegistryUrl(), "/internal/modules?withBackup=true")
                .timeout(props.getModuleTimeout()).GET().build();
        return List.of(read("registry", send("registry", request), RegistryModule[].class));
    }

    public List<RegistryModule> healthCheck() {
        HttpRequest request = internal(props.getRegistryUrl(), "/internal/modules/health-check")
                .timeout(props.getModuleTimeout()).POST(HttpRequest.BodyPublishers.noBody()).build();
        return List.of(read("registry", send("registry", request), RegistryModule[].class));
    }

    /** Short-lived token for one module and one scope ({@code backup:export} / {@code backup:import}). */
    public String serviceToken(String moduleKey, String scope) {
        byte[] body = json(Map.of("audience", "module:" + moduleKey, "scope", scope));
        HttpRequest request = internal(props.getAuthUrl(), "/internal/service-tokens")
                .timeout(props.getConnectTimeout().multipliedBy(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        JsonNode token = read("auth", send("auth", request), JsonNode.class);
        String value = token.path("token").asText("");
        if (value.isEmpty()) {
            throw new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "auth returned no service token");
        }
        return value;
    }

    /** Downloads a module export to {@code target}, refusing more than {@code maxBytes}. */
    public long exportModule(RegistryModule module, String token, Path target, long maxBytes) throws IOException {
        String label = "module " + module.key();
        HttpRequest request = moduleRequest(module, module.backup().exportPath(), token)
                .timeout(props.getModuleTimeout()).GET().build();
        HttpResponse<InputStream> response = send(label, request);
        long size = 0;
        try (InputStream body = ok(label, response); OutputStream out = Files.newOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = body.read(buffer)) > 0) {
                size += n;
                if (size > maxBytes) {
                    throw new BackupException(BackupErrorCode.TOO_LARGE, label + " export exceeds the size limit");
                }
                out.write(buffer, 0, n);
            }
        }
        return size;
    }

    /** Sends a module export back; the module answers with a JSON summary. */
    public JsonNode importModule(RegistryModule module, String token, Path file, boolean dryRun) {
        String label = "module " + module.key();
        HttpRequest request = moduleRequest(module, module.backup().importPath() + "?dryRun=" + dryRun, token)
                .timeout(props.getModuleTimeout())
                .header("Content-Type", OCTET)
                .POST(file(file))
                .build();
        return read(label, send(label, request), JsonNode.class);
    }

    /** Makes the gateway reload its module routes now; false when the gateway did not confirm. */
    public boolean refreshGatewayRoutes() {
        try {
            HttpRequest request = internal(props.getGatewayUrl(), "/gateway/routes/refresh")
                    .timeout(props.getConnectTimeout().multipliedBy(3))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            HttpResponse<InputStream> response = send("gateway", request);
            try (InputStream body = response.body()) {
                body.transferTo(OutputStream.nullOutputStream());
            }
            return response.statusCode() / 100 == 2;
        } catch (BackupException | IOException ex) {
            return false;
        }
    }

    private HttpRequest.Builder internal(String baseUrl, String path) {
        return HttpRequest.newBuilder(uri(baseUrl, path)).header(InternalKeyFilter.HEADER, internalKey);
    }

    private HttpRequest.Builder moduleRequest(RegistryModule module, String path, String token) {
        return HttpRequest.newBuilder(uri(module.baseUrl(), path)).header("Authorization", "Bearer " + token);
    }

    static URI uri(String baseUrl, String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return URI.create(base + path);
    }

    private static HttpRequest.BodyPublisher file(Path path) {
        try {
            return HttpRequest.BodyPublishers.ofFile(path);
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Extracted backup entry is missing");
        }
    }

    private HttpResponse<InputStream> send(String target, HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, target + " is unreachable ("
                    + ex.getClass().getSimpleName() + ")");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BackupException(BackupErrorCode.INTERNAL, "Interrupted while calling " + target);
        }
    }

    private InputStream ok(String target, HttpResponse<InputStream> response) throws IOException {
        if (response.statusCode() / 100 == 2) {
            return response.body();
        }
        throw failure(target, response);
    }

    private <T> T read(String target, HttpResponse<InputStream> response, Class<T> type) {
        try (InputStream body = ok(target, response)) {
            return mapper.readValue(body, type);
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, target + " returned an unreadable response");
        }
    }

    private BackupException failure(String target, HttpResponse<InputStream> response) throws IOException {
        byte[] raw;
        try (InputStream body = response.body()) {
            raw = body.readNBytes(MAX_ERROR_BODY);
        }
        BackupErrorCode code = BackupErrorCode.SERVICE_UNAVAILABLE;
        String detail = "HTTP " + response.statusCode();
        try {
            JsonNode problem = mapper.readTree(raw);
            if (problem != null && problem.isObject()) {
                code = parseCode(problem.path("code").asText(null), code);
                String text = problem.path("detail").asText("");
                if (!text.isBlank()) {
                    detail = text;
                }
            }
        } catch (IOException ex) {
            // not a problem document: keep the status code only
        }
        return new BackupException(code, target + ": " + detail);
    }

    static BackupErrorCode parseCode(String value, BackupErrorCode fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return BackupErrorCode.valueOf(value);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private byte[] json(Object value) {
        try {
            return mapper.writeValueAsBytes(value);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
