package net.bombonato.olympus.core.branding;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "branding")
public class BrandingEntity {

    /** The platform has exactly one branding row. */
    public static final short SINGLETON_ID = 1;

    @Id
    @Column(nullable = false, updatable = false)
    private short id = SINGLETON_ID;

    @Column(nullable = false, length = 40)
    private String appName;

    @Column(nullable = false, length = 32)
    private String paletteId;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(length = 255)
    private String updatedBy;

    public short getId() {
        return id;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getPaletteId() {
        return paletteId;
    }

    public void setPaletteId(String paletteId) {
        this.paletteId = paletteId;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }
}
