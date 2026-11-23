package net.bombonato.olympus.registry.backup;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Every table the Flyway migrations leave in olympus_registry is in the backup: the module registration (base URL,
 * route prefix, UI, menu, public paths, i18n, enabled flag) and its permission catalog. A new table fails here until
 * someone adds it to the allowlist (or documents why it stays out).
 */
class RegistryBackupCoverageTest {

    private static final Pattern DDL = Pattern.compile(
            "\\b(create|drop)\\s+table\\s+(?:if\\s+(?:not\\s+)?exists\\s+)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION = Pattern.compile("^V(\\d+)__");

    @Test
    void everyMigratedTableIsBackedUp() throws IOException {
        Set<String> backedUp = new LinkedHashSet<>(new RegistryBackupConfig().backupTables().tables());

        assertThat(migratedTables()).containsExactlyInAnyOrderElementsOf(backedUp);
    }

    private static Set<String> migratedTables() throws IOException {
        Resource[] scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql");
        Arrays.sort(scripts, Comparator.comparingInt(RegistryBackupCoverageTest::version));
        Set<String> tables = new LinkedHashSet<>();
        for (Resource script : scripts) {
            Matcher m = DDL.matcher(script.getContentAsString(StandardCharsets.UTF_8));
            while (m.find()) {
                String table = m.group(2).toLowerCase(Locale.ROOT);
                if ("create".equalsIgnoreCase(m.group(1))) {
                    tables.add(table);
                } else {
                    tables.remove(table);
                }
            }
        }
        assertThat(scripts).isNotEmpty();
        return tables;
    }

    private static int version(Resource script) {
        Matcher m = VERSION.matcher(String.valueOf(script.getFilename()));
        return m.find() ? Integer.parseInt(m.group(1)) : Integer.MAX_VALUE;
    }
}
