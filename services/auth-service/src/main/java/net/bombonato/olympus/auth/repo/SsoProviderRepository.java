package net.bombonato.olympus.auth.repo;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import net.bombonato.olympus.auth.domain.SsoProvider;

public interface SsoProviderRepository extends JpaRepository<SsoProvider, UUID> {

    Optional<SsoProvider> findByKey(String key);

    boolean existsByKey(String key);

    boolean existsByKeyAndIdNot(String key, UUID id);
}
