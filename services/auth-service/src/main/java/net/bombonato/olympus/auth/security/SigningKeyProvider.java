package net.bombonato.olympus.auth.security;

import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.annotation.PostConstruct;

import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.SigningKey;
import net.bombonato.olympus.auth.repo.SigningKeyRepository;
import net.bombonato.olympus.auth.support.Texts;

/**
 * Resolves the RSA key used to sign access tokens.
 * <p>
 * Production must inject {@code OLYMPUS_JWT_PRIVATE_KEY} (PKCS#8 PEM). When that variable is empty,
 * the active row in {@code signing_key} is used, or a 2048-bit key is generated once and stored.
 * Persisting the private key is a development convenience only — do not rely on it in production.
 */
@Component
public class SigningKeyProvider {

    private final AuthProperties props;
    private final SigningKeyRepository repository;
    private final JwtService jwtService;
    private final TransactionTemplate newTransaction;
    private volatile List<ActiveKey> envKeys;
    private volatile List<ActiveKey> cached;

    public SigningKeyProvider(AuthProperties props, SigningKeyRepository repository, JwtService jwtService,
            PlatformTransactionManager transactions) {
        this.props = props;
        this.repository = repository;
        this.jwtService = jwtService;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @PostConstruct
    void preloadEnvKey() {
        if (!Texts.blank(props.getJwtPrivateKey())) {
            this.envKeys = List.of(PemKeys.fromPrivatePem(props.getJwtPrivateKey()));
        }
    }

    /**
     * Resolves (and, on first boot, generates) the key before serving traffic, so request
     * transactions never need a second connection to persist it.
     */
    @EventListener(ApplicationStartedEvent.class)
    void warmUp() {
        load();
    }

    public ActiveKey current() {
        List<ActiveKey> keys = load();
        if (keys.isEmpty()) {
            throw new IllegalStateException("No signing key available");
        }
        return keys.get(0);
    }

    public Optional<RSAPublicKey> findPublic(String kid) {
        if (kid == null || kid.isBlank()) {
            return Optional.empty();
        }
        return load().stream().filter(key -> kid.equals(key.kid())).map(ActiveKey::publicKey).findFirst();
    }

    public Map<String, Object> jwks() {
        List<JwtService.JwkMaterial> material = load().stream()
                .map(key -> new JwtService.JwkMaterial(key.publicKey(), key.kid()))
                .toList();
        return jwtService.jwks(material);
    }

    private synchronized List<ActiveKey> load() {
        if (envKeys != null) {
            return envKeys;
        }
        if (cached != null) {
            return cached;
        }
        List<SigningKey> rows = repository.findByActiveTrueOrderByCreatedAtDesc();
        if (rows.isEmpty()) {
            ActiveKey generated = PemKeys.generate(2048);
            SigningKey row = new SigningKey();
            row.setKid(generated.kid());
            row.setPublicPem(PemKeys.toPublicPem(generated.publicKey()));
            row.setPrivatePem(PemKeys.toPrivatePem(generated.privateKey()));
            row.setCreatedAt(Instant.now());
            row.setActive(true);
            newTransaction.executeWithoutResult(status -> repository.save(row));
            cached = List.of(generated);
            return cached;
        }
        cached = rows.stream().map(PemKeys::fromStored).toList();
        return cached;
    }
}
