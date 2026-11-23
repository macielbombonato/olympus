package net.bombonato.olympus.core.backup;

import java.nio.file.Path;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Platform backup / restore settings ({@code olympus.backup.*}). */
@ConfigurationProperties(prefix = "olympus.backup")
public class BackupProperties {

    /** Where generated backups, staged uploads and restore work directories live (never inside the files dir). */
    private Path dir = Path.of("./data/backups");

    private String authUrl = "http://localhost:8081";
    private String registryUrl = "http://localhost:8082";
    private String gatewayUrl = "http://localhost:8080";

    /** Version written to the manifest (Maven project version at build time). */
    private String platformVersion = "unknown";

    /** Largest backup file accepted by the upload endpoint. */
    private DataSize maxUploadSize = DataSize.ofGigabytes(2);

    /** Zip-bomb guard: total bytes a restore may extract, and the number of archive entries. */
    private DataSize maxExtractedSize = DataSize.ofGigabytes(20);
    private int maxEntries = 1_000_000;

    /** Largest single module export accepted. */
    private DataSize maxModuleSize = DataSize.ofGigabytes(5);

    /** Generated backups kept on the server: at most this many, none older than this many days. */
    private int retentionCount = 10;
    private int retentionDays = 30;

    private int minPasswordLength = 12;
    private int pbkdf2Iterations = 600_000;

    /** Backup / restore jobs one user may start per hour. */
    private int jobsPerHour = 30;

    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration serviceTimeout = Duration.ofMinutes(30);
    private Duration moduleTimeout = Duration.ofMinutes(10);
    private Duration uploadTtl = Duration.ofHours(24);
    private Duration ticketTtl = Duration.ofMinutes(2);

    public Path getDir() {
        return dir;
    }

    public void setDir(Path dir) {
        this.dir = dir;
    }

    public String getAuthUrl() {
        return authUrl;
    }

    public void setAuthUrl(String authUrl) {
        this.authUrl = authUrl;
    }

    public String getRegistryUrl() {
        return registryUrl;
    }

    public void setRegistryUrl(String registryUrl) {
        this.registryUrl = registryUrl;
    }

    public String getGatewayUrl() {
        return gatewayUrl;
    }

    public void setGatewayUrl(String gatewayUrl) {
        this.gatewayUrl = gatewayUrl;
    }

    public String getPlatformVersion() {
        return platformVersion;
    }

    public void setPlatformVersion(String platformVersion) {
        this.platformVersion = platformVersion;
    }

    public DataSize getMaxUploadSize() {
        return maxUploadSize;
    }

    public void setMaxUploadSize(DataSize maxUploadSize) {
        this.maxUploadSize = maxUploadSize;
    }

    public DataSize getMaxExtractedSize() {
        return maxExtractedSize;
    }

    public void setMaxExtractedSize(DataSize maxExtractedSize) {
        this.maxExtractedSize = maxExtractedSize;
    }

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public DataSize getMaxModuleSize() {
        return maxModuleSize;
    }

    public void setMaxModuleSize(DataSize maxModuleSize) {
        this.maxModuleSize = maxModuleSize;
    }

    public int getRetentionCount() {
        return retentionCount;
    }

    public void setRetentionCount(int retentionCount) {
        this.retentionCount = retentionCount;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public int getMinPasswordLength() {
        return minPasswordLength;
    }

    public void setMinPasswordLength(int minPasswordLength) {
        this.minPasswordLength = minPasswordLength;
    }

    public int getPbkdf2Iterations() {
        return pbkdf2Iterations;
    }

    public void setPbkdf2Iterations(int pbkdf2Iterations) {
        this.pbkdf2Iterations = pbkdf2Iterations;
    }

    public int getJobsPerHour() {
        return jobsPerHour;
    }

    public void setJobsPerHour(int jobsPerHour) {
        this.jobsPerHour = jobsPerHour;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getServiceTimeout() {
        return serviceTimeout;
    }

    public void setServiceTimeout(Duration serviceTimeout) {
        this.serviceTimeout = serviceTimeout;
    }

    public Duration getModuleTimeout() {
        return moduleTimeout;
    }

    public void setModuleTimeout(Duration moduleTimeout) {
        this.moduleTimeout = moduleTimeout;
    }

    public Duration getUploadTtl() {
        return uploadTtl;
    }

    public void setUploadTtl(Duration uploadTtl) {
        this.uploadTtl = uploadTtl;
    }

    public Duration getTicketTtl() {
        return ticketTtl;
    }

    public void setTicketTtl(Duration ticketTtl) {
        this.ticketTtl = ticketTtl;
    }
}
