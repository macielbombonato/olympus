package net.bombonato.olympus.registry.config;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** HTTP client used to talk to modules (manifest + health) with bounded connect/read timeouts. */
@Configuration(proxyBeanMethods = false)
public class ModuleHttpConfig {

    public static final String MODULE_REST_CLIENT = "moduleRestClient";

    @Bean(MODULE_REST_CLIENT)
    public RestClient moduleRestClient(RestClient.Builder builder, RegistryProperties props) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(props.getManifestTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(props.getManifestTimeout());
        return builder.requestFactory(factory).build();
    }
}
