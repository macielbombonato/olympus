package net.bombonato.olympus.common.backup;

/** Backup/restore failure with a {@link BackupErrorCode}. Messages never contain row values or secrets. */
public class BackupException extends RuntimeException {

    private final BackupErrorCode code;

    public BackupException(BackupErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public BackupException(BackupErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public BackupErrorCode code() {
        return code;
    }

    public static BackupException invalidDump(String message) {
        return new BackupException(BackupErrorCode.INVALID_DUMP, message);
    }
}
