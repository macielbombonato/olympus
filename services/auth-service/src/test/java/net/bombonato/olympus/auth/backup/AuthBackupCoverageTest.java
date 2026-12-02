package net.bombonato.olympus.auth.backup;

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
 * Every table the Flyway migrations leave in olympus_auth is either in the backup allowlist or a documented, deliberate
 * exclusion (docs/backup-restore.md §1). A new table fails here until someone decides where it belongs.
 */
class AuthBackupCoverageTest {

    /** Sessions, reset links and the dev signing key never travel in a backup. */
    private static final Set<String> EXCLUDED = Set.of("refresh_token", "password_reset_token", "signing_key");

    private static final Pattern DDL = Pattern.compile(
            "\\b(create|drop)\\s+table\\s+(?:if\\s+(?:not\\s+)?exists\\s+)?([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION = Pattern.compile("^V(\\d+)__");

    @Test
    void everyMigratedTableIsBackedUpOrDeliberatelyExcluded() throws IOException {
        Set<String> backedUp = new LinkedHashSet<>(new AuthBackupConfig().backupTables().tables());

        Set<String> live = migratedTables();

        assertThat(backedUp).doesNotContainAnyElementsOf(EXCLUDED);
        assertThat(live).containsExactlyInAnyOrderElementsOf(union(backedUp, EXCLUDED));
        assertThat(backedUp).contains("tenant", "permission_group", "app_user", "user_group", "group_permission",
                "user_permission", "user_tenant", "sso_provider", "sso_identity");
    }

    private static Set<String> migratedTables() throws IOException {
        Resource[] scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql");
        Arrays.sort(scripts, Comparator.comparingInt(AuthBackupCoverageTest::version));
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

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> all = new LinkedHashSet<>(a);
        all.addAll(b);
        return all;
    }
}
