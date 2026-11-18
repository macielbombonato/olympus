package net.bombonato.olympus.example.task;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import net.bombonato.olympus.sdk.persistence.TenantScopedEntity;

/** A task of one tenant; tenant_id and the audit columns come from {@link TenantScopedEntity}. */
@Entity
@Table(name = "task")
public class Task extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false)
    private boolean done;

    protected Task() {
    }

    public Task(String title) {
        this.title = title;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public boolean isDone() {
        return done;
    }

    public void toggle() {
        done = !done;
    }
}
