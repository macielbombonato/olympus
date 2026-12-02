package net.bombonato.olympus.auth.repo;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import net.bombonato.olympus.auth.domain.SsoIdentity;

public interface SsoIdentityRepository extends JpaRepository<SsoIdentity, UUID> {

    Optional<SsoIdentity> findByProviderIdAndExternalSubject(UUID providerId, String externalSubject);
}
