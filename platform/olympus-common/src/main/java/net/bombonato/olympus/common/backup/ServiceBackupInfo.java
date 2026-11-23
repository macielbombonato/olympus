package net.bombonato.olympus.common.backup;

import java.util.List;

/** What a service would export: its name, current Flyway schema version and allowlisted tables. */
public record ServiceBackupInfo(String service, String schemaVersion, List<String> tables) {
}
