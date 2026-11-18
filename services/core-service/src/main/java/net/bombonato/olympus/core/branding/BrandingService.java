package net.bombonato.olympus.core.branding;

import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

@Service
public class BrandingService {

    static final int MAX_NAME_LENGTH = 40;

    private final BrandingRepository repository;
    private final AuditPublisher audit;
    private final OlympusProperties olympus;

    public BrandingService(BrandingRepository repository, AuditPublisher audit, OlympusProperties olympus) {
        this.repository = repository;
        this.audit = audit;
        this.olympus = olympus;
    }

    @Transactional(readOnly = true)
    public BrandingResponse get() {
        return repository.findById(BrandingEntity.SINGLETON_ID)
                .map(BrandingResponse::from)
                .orElseGet(BrandingResponse::defaults);
    }

    @Transactional
    public BrandingResponse update(OlympusPrincipal caller, BrandingRequest request) {
        String name = request.appName() == null ? "" : request.appName().trim();
        if (name.isEmpty()) {
            throw ApiException.badRequest("appName is required");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw ApiException.badRequest("appName must have at most " + MAX_NAME_LENGTH + " characters");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("appName must not contain control characters");
        }
        if (!BrandingPalettes.isValid(request.paletteId())) {
            throw ApiException.badRequest("Unknown paletteId '" + request.paletteId() + "'");
        }
        BrandingEntity row = repository.findById(BrandingEntity.SINGLETON_ID).orElseGet(BrandingEntity::new);
        row.setAppName(name);
        row.setPaletteId(request.paletteId());
        row.setUpdatedAt(Instant.now());
        row.setUpdatedBy(caller.username());
        BrandingEntity saved = repository.save(row);
        audit.record(olympus.getServiceName(), "branding", saved.getId(), "UPDATE",
                "appName=" + saved.getAppName() + ", paletteId=" + saved.getPaletteId());
        return BrandingResponse.from(saved);
    }
}
