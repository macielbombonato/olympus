package net.bombonato.olympus.registry.service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.config.ModuleHttpConfig;

/** Fetches {@code {baseUrl}/.well-known/module-manifest}; failures become 400 (bad URL) or 502 problem details. */
@Component
public class ManifestClient {

    public static final String MANIFEST_PATH = "/.well-known/module-manifest";
    static final int MAX_MANIFEST_BYTES = 1024 * 1024;

    private final RestClient client;
    private final ObjectMapper objectMapper;

    public ManifestClient(@Qualifier(ModuleHttpConfig.MODULE_REST_CLIENT) RestClient client, ObjectMapper objectMapper) {
        this.client = client;
        this.objectMapper = objectMapper;
    }

    public Manifest fetch(String baseUrl) {
        String url = ModuleValidator.requireValidBaseUrl(baseUrl) + MANIFEST_PATH;
        String body;
        try {
            body = client.get().uri(URI.create(url)).accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw badGateway("Module manifest endpoint " + url + " returned HTTP "
                                    + response.getStatusCode().value());
                        }
                        return readLimited(response.getBody(), url);
                    });
        } catch (ApiException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw badGateway("Could not reach module manifest at " + url + ": " + rootMessage(e));
        } catch (RestClientException e) {
            throw badGateway("Failed to fetch module manifest from " + url + ": " + rootMessage(e));
        }
        if (body == null || body.isBlank()) {
            throw badGateway("Module manifest at " + url + " is empty");
        }
        Manifest manifest;
        try {
            manifest = objectMapper.readValue(body, Manifest.class);
        } catch (JsonProcessingException e) {
            throw badGateway("Module manifest at " + url + " is not valid JSON: " + e.getOriginalMessage());
        }
        if (manifest == null || isBlank(manifest.key()) || isBlank(manifest.name())) {
            throw badGateway("Module manifest at " + url + " must declare at least 'key' and 'name'");
        }
        String backupError = manifest.backupPathError();
        if (backupError != null) {
            throw badGateway("Module manifest at " + url + " declares the backup capability with invalid paths: "
                    + backupError);
        }
        return manifest;
    }

    private static String readLimited(InputStream in, String url) throws IOException {
        if (in == null) {
            return null;
        }
        byte[] bytes = in.readNBytes(MAX_MANIFEST_BYTES + 1);
        if (bytes.length > MAX_MANIFEST_BYTES) {
            throw badGateway("Module manifest at " + url + " exceeds " + MAX_MANIFEST_BYTES + " bytes");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static ApiException badGateway(String message) {
        return new ApiException(HttpStatus.BAD_GATEWAY, message);
    }

    static String rootMessage(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String msg = root.getMessage();
        return msg == null || msg.isBlank() ? root.getClass().getSimpleName() : msg;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
