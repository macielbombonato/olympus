package net.bombonato.olympus.auth.repo;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import net.bombonato.olympus.auth.domain.SigningKey;

public interface SigningKeyRepository extends JpaRepository<SigningKey, String> {

    List<SigningKey> findByActiveTrueOrderByCreatedAtDesc();
}
