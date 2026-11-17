package net.bombonato.olympus.auth.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "signing_key")
public class SigningKey {

    @Id
    @Column(length = 64)
    private String kid;

    @Column(nullable = false, columnDefinition = "text")
    private String publicPem;

    @Column(nullable = false, columnDefinition = "text")
    private String privatePem;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private boolean active = true;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getKid() {
        return kid;
    }

    public void setKid(String kid) {
        this.kid = kid;
    }

    public String getPublicPem() {
        return publicPem;
    }

    public void setPublicPem(String publicPem) {
        this.publicPem = publicPem;
    }

    public String getPrivatePem() {
        return privatePem;
    }

    public void setPrivatePem(String privatePem) {
        this.privatePem = privatePem;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }
}
