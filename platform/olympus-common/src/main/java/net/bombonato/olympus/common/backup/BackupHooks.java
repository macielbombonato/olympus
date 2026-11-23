package net.bombonato.olympus.common.backup;

import java.util.List;
import java.util.Map;

/** Optional per-service extension points of the backup engine. */
public interface BackupHooks {

    /** Non-secret facts written to the dump header (e.g. a fingerprint of an encryption key). */
    default Map<String, String> exportMetadata() {
        return Map.of();
    }

    /** Warnings about restoring a dump with this header metadata into this instance. */
    default List<String> validateMetadata(Map<String, String> metadata) {
        return List.of();
    }

    /** Called after a restore has been committed (clear caches, trigger checks…). */
    default void afterRestore() {
    }
}
