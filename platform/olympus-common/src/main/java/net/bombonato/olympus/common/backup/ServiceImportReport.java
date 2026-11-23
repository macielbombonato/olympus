package net.bombonato.olympus.common.backup;

import java.util.List;

/** Outcome of validating ({@code applied=false}) or restoring ({@code applied=true}) one service dump. */
public record ServiceImportReport(
        String service,
        String backupSchemaVersion,
        String targetSchemaVersion,
        boolean applied,
        long rows,
        List<TableReport> tables,
        List<String> warnings) {

    public record TableReport(String name, long rows, List<String> skippedColumns) {
    }
}
