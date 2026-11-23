package net.bombonato.olympus.common.backup;

/** Stable, machine-readable reasons a backup or restore step failed (the UI translates them). */
public enum BackupErrorCode {
    WRONG_PASSWORD,
    PASSWORD_REQUIRED,
    CORRUPTED,
    CHECKSUM_MISMATCH,
    UNSUPPORTED_FORMAT,
    SCHEMA_TOO_NEW,
    UNSAFE_ENTRY,
    TOO_LARGE,
    SERVICE_UNAVAILABLE,
    STORAGE_UNAVAILABLE,
    INVALID_DUMP,
    BUSY,
    INTERNAL
}
