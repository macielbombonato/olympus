package net.bombonato.olympus.sdk.testapp;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import net.bombonato.olympus.sdk.persistence.TenantScopedEntity;

@Entity
@Table(name = "note")
public class Note extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String title;

    protected Note() {
    }

    public Note(String title) {
        this.title = title;
    }

    /** A detached copy pointing at an existing id, as an attacker-controlled request body would build it. */
    public static Note detached(UUID id, String title) {
        Note note = new Note(title);
        note.id = id;
        return note;
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }
}
