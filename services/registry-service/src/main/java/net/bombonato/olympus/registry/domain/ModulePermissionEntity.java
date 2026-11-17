package net.bombonato.olympus.registry.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Permission declared by a module; keys are globally unique. */
@Entity
@Table(name = "module_permission")
public class ModulePermissionEntity {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "module_id", nullable = false)
    private ModuleEntity module;

    @Column(name = "key", nullable = false, unique = true, length = 100)
    private String permissionKey;

    @Column(length = 500)
    private String description;

    protected ModulePermissionEntity() {
    }

    public ModulePermissionEntity(ModuleEntity module, String key, String description) {
        this.module = module;
        this.permissionKey = key;
        this.description = description;
    }

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
    }

    public UUID getId() {
        return id;
    }

    public ModuleEntity getModule() {
        return module;
    }

    public String getKey() {
        return permissionKey;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
