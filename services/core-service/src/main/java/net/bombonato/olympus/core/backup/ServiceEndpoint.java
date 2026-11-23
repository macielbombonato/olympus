package net.bombonato.olympus.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import net.bombonato.olympus.common.backup.ServiceBackupEngine;
import net.bombonato.olympus.common.backup.ServiceBackupInfo;
import net.bombonato.olympus.common.backup.ServiceImportReport;

/** One platform database taking part in a backup (auth and registry over HTTP, core in-process). */
public interface ServiceEndpoint {

    String name();

    ServiceBackupInfo info();

    void export(OutputStream out) throws IOException;

    ServiceImportReport importDump(Path dump, boolean dryRun) throws IOException;

    static ServiceEndpoint remote(String name, String baseUrl, PlatformClient client) {
        return new ServiceEndpoint() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ServiceBackupInfo info() {
                return client.serviceInfo(name, baseUrl);
            }

            @Override
            public void export(OutputStream out) throws IOException {
                client.exportService(name, baseUrl, out);
            }

            @Override
            public ServiceImportReport importDump(Path dump, boolean dryRun) {
                return client.importService(name, baseUrl, dump, dryRun);
            }
        };
    }

    static ServiceEndpoint local(ServiceBackupEngine engine) {
        return new ServiceEndpoint() {
            @Override
            public String name() {
                return engine.service();
            }

            @Override
            public ServiceBackupInfo info() {
                return engine.info();
            }

            @Override
            public void export(OutputStream out) {
                engine.export(out);
            }

            @Override
            public ServiceImportReport importDump(Path dump, boolean dryRun) throws IOException {
                try (InputStream in = Files.newInputStream(dump)) {
                    return engine.importDump(in, dryRun);
                }
            }
        };
    }
}
