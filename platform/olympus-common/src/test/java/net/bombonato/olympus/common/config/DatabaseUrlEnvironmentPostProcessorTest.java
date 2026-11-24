package net.bombonato.olympus.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

class DatabaseUrlEnvironmentPostProcessorTest {

    private final DatabaseUrlEnvironmentPostProcessor processor = new DatabaseUrlEnvironmentPostProcessor();

    private static StandardEnvironment envWith(Map<String, Object> systemEnv) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new HashMap<>(systemEnv)));
        return env;
    }

    @Test
    void derivesJdbcUrlAndCredentialsRightAfterTheOsEnvironment() {
        StandardEnvironment env = envWith(Map.of("DATABASE_URL", "postgres://u1:p%40ss+w@db.example.com:5433/d1"));

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://db.example.com:5433/d1?sslmode=require");
        assertThat(env.getProperty("DB_USERNAME")).isEqualTo("u1");
        assertThat(env.getProperty("DB_PASSWORD")).isEqualTo("p@ss+w");
        List<String> names = env.getPropertySources().stream().map(PropertySource::getName).toList();
        assertThat(names.indexOf(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME))
                .isEqualTo(names.indexOf(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME) + 1);
    }

    @Test
    void explicitCredentialsInTheEnvironmentStillWin() {
        StandardEnvironment env = envWith(Map.of(
                "DATABASE_URL", "postgresql://u1:p1@db:5432/d1", "DB_PASSWORD", "explicit"));

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("DB_USERNAME")).isEqualTo("u1");
        assertThat(env.getProperty("DB_PASSWORD")).isEqualTo("explicit");
    }

    @Test
    void doesNothingWhenDbUrlIsSetOrDatabaseUrlIsAbsent() {
        StandardEnvironment withDbUrl = envWith(Map.of(
                "DATABASE_URL", "postgres://u1:p1@db/d1", "DB_URL", "jdbc:postgresql://other:5432/x"));
        processor.postProcessEnvironment(withDbUrl, null);
        assertThat(withDbUrl.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://other:5432/x");
        assertThat(withDbUrl.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME)).isFalse();

        StandardEnvironment empty = envWith(Map.of());
        processor.postProcessEnvironment(empty, null);
        assertThat(empty.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME)).isFalse();

        StandardEnvironment blank = envWith(Map.of("DATABASE_URL", " "));
        processor.postProcessEnvironment(blank, null);
        assertThat(blank.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME)).isFalse();
    }

    @Test
    void addsLastWhenThereIsNoSystemEnvironmentSource() {
        MockEnvironment env = new MockEnvironment().withProperty("DATABASE_URL", "postgres://u:p@h/d");

        processor.postProcessEnvironment(env, null);

        assertThat(env.getPropertySources().stream().reduce((a, b) -> b).map(PropertySource::getName))
                .contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME);
        assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://h:5432/d?sslmode=require");
    }

    @Test
    void keepsQueryParametersAndAnExplicitSslMode() {
        assertThat(DatabaseUrlEnvironmentPostProcessor.toDbProperties("postgres://u:p@h:5432/d?sslmode=verify-full"))
                .containsEntry("DB_URL", "jdbc:postgresql://h:5432/d?sslmode=verify-full");
        assertThat(DatabaseUrlEnvironmentPostProcessor.toDbProperties("postgres://u:p@h:5432/d?ApplicationName=x"))
                .containsEntry("DB_URL", "jdbc:postgresql://h:5432/d?ApplicationName=x&sslmode=require");
    }

    @Test
    void rejectsInvalidUrlsWithoutLeakingThePassword() {
        List<String> invalid = List.of(
                "mysql://u:secret-pw@h/d",
                "postgres://u:secret-pw@h",
                "postgres://u:secret-pw@h/",
                "postgres://secret-pw@h/d",
                "postgres://h/d",
                "postgres://u:secret-pw%zz@h/d",
                "postgres://u:secret pw@h/d");
        for (String url : invalid) {
            assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toDbProperties(url))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("DATABASE_URL ")
                    .hasMessageNotContaining("secret")
                    .hasNoCause();
        }
    }

    @Test
    void registeredAsEnvironmentPostProcessor() throws Exception {
        try (var in = getClass().getResourceAsStream("/META-INF/spring.factories")) {
            assertThat(in).isNotNull();
            assertThat(new String(in.readAllBytes()))
                    .contains("org.springframework.boot.env.EnvironmentPostProcessor")
                    .contains(DatabaseUrlEnvironmentPostProcessor.class.getName());
        }
    }
}
