package net.bombonato.olympus.registry.deploy;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.config.RegistryProperties;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerJobAck;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerLogsPayload;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerModuleState;

/**
 * Authenticated HTTP client for the opt-in {@code module-deployer} container. Every protected call sends the dedicated
 * {@code X-Olympus-Deployer-Key} header ({@code OLYMPUS_DEPLOYER_KEY}).
 */
@Component
public class DeployerClient {

    public static final String KEY_HEADER = "X-Olympus-Deployer-Key";
    public static final String GITHUB_TOKEN_HEADER = "X-Module-Github-Token";

    private static final ParameterizedTypeReference<List<DeployerModuleState>> MODULE_LIST_TYPE =
            new ParameterizedTypeReference<>() { };

    private final RegistryProperties props;
    private final RestClient http;
    private final ObjectMapper objectMapper;

    @Autowired
    public DeployerClient(RegistryProperties props, RestClient.Builder builder, ObjectMapper objectMapper) {
        this(props, buildClient(builder, props), objectMapper);
    }

    DeployerClient(RegistryProperties props, RestClient http, ObjectMapper objectMapper) {
        this.props = props;
        this.http = http;
        this.objectMapper = objectMapper;
    }

    private static RestClient buildClient(RestClient.Builder builder, RegistryProperties props) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(props.getManifestTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(props.getDeployerTimeout());
        return builder.requestFactory(factory).build();
    }

    public boolean isEnabled() {
        return props.isDeployerEnabled();
    }

    public boolean isHealthy() {
        if (!isEnabled()) {
            return false;
        }
        try {
            http.get().uri(baseUrl() + "/health").retrieve().toBodilessEntity();
            return true;
        } catch (RestClientException ex) {
            return false;
        }
    }

    public List<DeployerModuleState> listModules() {
        return call(() -> http.get()
                .uri(baseUrl() + "/modules")
                .header(KEY_HEADER, requiredKey())
                .retrieve()
                .body(MODULE_LIST_TYPE));
    }

    public DeployerModuleState inspectModule(String slug) {
        return call(() -> http.get()
                .uri(baseUrl() + "/modules/{slug}", slug)
                .header(KEY_HEADER, requiredKey())
                .retrieve()
                .body(DeployerModuleState.class));
    }

    public DeployerJobAck deployGit(String slug, String gitUrl, String gitRef, String gitToken,
            String githubToken, String baseUrlOverride) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("gitUrl", gitUrl);
        if (gitRef != null && !gitRef.isBlank()) {
            body.put("gitRef", gitRef);
        }
        if (gitToken != null && !gitToken.isBlank()) {
            body.put("gitToken", gitToken);
        }
        if (githubToken != null && !githubToken.isBlank()) {
            body.put("githubToken", githubToken);
        }
        if (baseUrlOverride != null && !baseUrlOverride.isBlank()) {
            body.put("baseUrlOverride", baseUrlOverride);
        }
        return call(() -> http.post()
                .uri(baseUrl() + "/modules/{slug}/deploy/git", slug)
                .header(KEY_HEADER, requiredKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(DeployerJobAck.class));
    }

    public DeployerJobAck deployZip(String slug, byte[] zipBytes, String githubToken, String baseUrlOverride) {
        StringBuilder uri = new StringBuilder(baseUrl()).append("/modules/").append(slug).append("/deploy/zip");
        if (baseUrlOverride != null && !baseUrlOverride.isBlank()) {
            uri.append("?baseUrlOverride=").append(URLEncoder.encode(baseUrlOverride, StandardCharsets.UTF_8));
        }
        return call(() -> {
            RestClient.RequestBodySpec spec = http.post()
                    .uri(URI.create(uri.toString()))
                    .header(KEY_HEADER, requiredKey())
                    .contentType(MediaType.APPLICATION_OCTET_STREAM);
            if (githubToken != null && !githubToken.isBlank()) {
                spec = spec.header(GITHUB_TOKEN_HEADER, githubToken);
            }
            return spec.body(zipBytes).retrieve().body(DeployerJobAck.class);
        });
    }

    public DeployerModuleState start(String slug) {
        return call(() -> http.post()
                .uri(baseUrl() + "/modules/{slug}/start", slug)
                .header(KEY_HEADER, requiredKey())
                .retrieve()
                .body(DeployerModuleState.class));
    }

    public DeployerModuleState stop(String slug) {
        return call(() -> http.post()
                .uri(baseUrl() + "/modules/{slug}/stop", slug)
                .header(KEY_HEADER, requiredKey())
                .retrieve()
                .body(DeployerModuleState.class));
    }

    public void uninstall(String slug, boolean purgeData) {
        call(() -> {
            http.delete()
                    .uri(baseUrl() + "/modules/{slug}?purgeData={purge}", slug, purgeData)
                    .header(KEY_HEADER, requiredKey())
                    .retrieve()
                    .toBodilessEntity();
            return null;
        });
    }

    public DeployerLogsPayload logs(String slug, String source, int tail) {
        return call(() -> http.get()
                .uri(baseUrl() + "/modules/{slug}/logs?source={src}&tail={tail}", slug, source, tail)
                .header(KEY_HEADER, requiredKey())
                .retrieve()
                .body(DeployerLogsPayload.class));
    }

    private String baseUrl() {
        if (!isEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Module deployer is not enabled (start Olympus with docker-compose.deployer.yml)");
        }
        return props.getDeployerUrl().replaceAll("/+$", "");
    }

    private String requiredKey() {
        if (props.getDeployerKey() == null || props.getDeployerKey().isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OLYMPUS_DEPLOYER_KEY is not configured");
        }
        return props.getDeployerKey();
    }

    private <T> T call(SupplierWithRest<T> supplier) {
        try {
            return supplier.get();
        } catch (RestClientResponseException ex) {
            throw mapResponseError(ex);
        } catch (RestClientException ex) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not reach module-deployer");
        }
    }

    private ApiException mapResponseError(RestClientResponseException ex) {
        String message = extractErrorMessage(ex.getResponseBodyAsString());
        int code = ex.getStatusCode().value();
        if (code == 400) {
            return ApiException.badRequest(message);
        }
        if (code == 404) {
            return ApiException.notFound(message);
        }
        if (code == 409) {
            return ApiException.conflict(message);
        }
        if (code == 401 || code == 403) {
            return new ApiException(HttpStatus.BAD_GATEWAY,
                    "module-deployer rejected OLYMPUS_DEPLOYER_KEY (check configuration)");
        }
        return new ApiException(HttpStatus.BAD_GATEWAY, message);
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "module-deployer returned an error";
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node.hasNonNull("error")) {
                return node.get("error").asText();
            }
        } catch (Exception ignored) {
            // fallback to generic message
        }
        return "module-deployer returned an error";
    }

    @FunctionalInterface
    private interface SupplierWithRest<T> {
        T get();
    }
}
