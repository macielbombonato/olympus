package net.bombonato.olympus.common.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/**
 * Maps a PaaS-style {@code DATABASE_URL} ({@code postgres://user:pass@host:port/db}, e.g. Heroku Postgres) to the
 * {@code DB_URL}, {@code DB_USERNAME} and {@code DB_PASSWORD} placeholders of the services' {@code application.yml},
 * adding {@code sslmode=require} when the URL has no {@code sslmode}. Read on every boot, so rotated credentials are
 * picked up. Inactive when {@code DB_URL} is set or {@code DATABASE_URL} is absent; the derived values sit right after
 * the OS environment, so an explicit {@code DB_USERNAME}/{@code DB_PASSWORD} still wins. Error messages never include
 * the URL (it carries the password).
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String SOURCE_NAME = "olympusDatabaseUrl";
    static final String DATABASE_URL = "DATABASE_URL";
    private static final int DEFAULT_PORT = 5432;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String databaseUrl = environment.getProperty(DATABASE_URL);
        if (isBlank(databaseUrl) || !isBlank(environment.getProperty("DB_URL"))) {
            return;
        }
        MapPropertySource derived = new MapPropertySource(SOURCE_NAME, toDbProperties(databaseUrl));
        MutablePropertySources sources = environment.getPropertySources();
        String systemEnv = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        if (sources.contains(systemEnv)) {
            sources.addAfter(systemEnv, derived);
        } else {
            sources.addLast(derived);
        }
    }

    static Map<String, Object> toDbProperties(String databaseUrl) {
        URI uri;
        try {
            uri = URI.create(databaseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw invalid("is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (!"postgres".equalsIgnoreCase(scheme) && !"postgresql".equalsIgnoreCase(scheme)) {
            throw invalid("must use the postgres:// or postgresql:// scheme");
        }
        String path = uri.getRawPath();
        if (uri.getHost() == null || path == null || path.length() < 2) {
            throw invalid("must include a host and a database name");
        }
        String userInfo = uri.getRawUserInfo();
        if (userInfo == null || !userInfo.contains(":")) {
            throw invalid("must include user and password");
        }
        int colon = userInfo.indexOf(':');
        int port = uri.getPort() == -1 ? DEFAULT_PORT : uri.getPort();
        String query = uri.getRawQuery();
        if (query == null || query.isBlank()) {
            query = "sslmode=require";
        } else if (!query.contains("sslmode=")) {
            query = query + "&sslmode=require";
        }
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("DB_URL", "jdbc:postgresql://" + uri.getHost() + ":" + port + path + "?" + query);
        props.put("DB_USERNAME", decode(userInfo.substring(0, colon)));
        props.put("DB_PASSWORD", decode(userInfo.substring(colon + 1)));
        return props;
    }

    /** Percent-decoding only (escapes were already validated by {@link URI}): in user-info {@code +} is a literal plus. */
    private static String decode(String raw) {
        return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static IllegalStateException invalid(String reason) {
        return new IllegalStateException(DATABASE_URL + " " + reason);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
