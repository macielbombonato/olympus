package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.api.TenantRequest;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

class TenantServiceBrandingTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AuthProperties props = new AuthProperties();
    private TenantService service;

    @BeforeEach
    void setUp() {
        props.setDefaultTenant("default");
        when(tenants.findByKey(any())).thenReturn(Optional.empty());
        when(tenants.save(any())).thenAnswer(invocation -> {
            Tenant t = invocation.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });
        service = new TenantService(tenants, users, new CryptoService("b2x5bXB1cy1kZXYtZW5jcnlwdGlvbi1rZXktMzJiISE="), props,
                mock(RefreshTokenService.class), mock(AuditPublisher.class));
        OlympusPrincipal admin = new OlympusPrincipal(UUID.randomUUID(), "ada", "Ada", "ada@olympus.local", "default",
                UUID.randomUUID(), true, Set.of(), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(admin, null));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static TenantRequest request(String key, String appName, String paletteId) {
        return new TenantRequest(key, "Acme Corp", appName, paletteId, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    private Tenant tenant(String key, String appName, String paletteId, RecordStatus status) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        t.setKey(key);
        t.setName(key);
        t.setAppName(appName);
        t.setPaletteId(paletteId);
        t.setStatus(status);
        when(tenants.findByKey(key)).thenReturn(Optional.of(t));
        when(tenants.findById(t.getId())).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void createStoresTheChosenBrandingOrTheDefaults() {
        var chosen = service.create(request("acme", "  Acme Portal ", "Forest"));
        assertThat(chosen.appName()).isEqualTo("Acme Portal");
        assertThat(chosen.paletteId()).isEqualTo("forest");

        var defaults = service.create(request("other", null, " "));
        assertThat(defaults.appName()).isEqualTo("Olympus");
        assertThat(defaults.paletteId()).isEqualTo("olympus");
    }

    @Test
    void updateChangesBrandingAndKeepsItWhenOmitted() {
        Tenant acme = tenant("acme", "Acme", "forest", RecordStatus.ACTIVE);

        var renamed = service.update(acme.getId(), request("acme", "Acme 2", "sunset"));
        assertThat(renamed.appName()).isEqualTo("Acme 2");
        assertThat(renamed.paletteId()).isEqualTo("sunset");

        var kept = service.update(acme.getId(), request("acme", null, null));
        assertThat(kept.appName()).isEqualTo("Acme 2");
        assertThat(kept.paletteId()).isEqualTo("sunset");
    }

    @Test
    void rejectsUnknownPaletteAndInvalidNames() {
        assertThatThrownBy(() -> service.create(request("acme", "Acme", "neon")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.create(request("acme", "x".repeat(41), "olympus")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(request("acme", "Bad\u0007Name", "olympus")))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void publicBrandingIsTheTypedTenantOrTheDefaultTenant() {
        tenant("default", "Olympus", "olympus", RecordStatus.ACTIVE);
        tenant("acme", "Acme Portal", "sunset", RecordStatus.ACTIVE);
        tenant("frozen", "Frozen", "slate", RecordStatus.LOCKED);

        assertThat(service.publicBranding(" ACME ").appName()).isEqualTo("Acme Portal");
        assertThat(service.publicBranding("acme").paletteId()).isEqualTo("sunset");
        assertThat(service.publicBranding(null).appName()).isEqualTo("Olympus");
        assertThat(service.publicBranding("").paletteId()).isEqualTo("olympus");
        assertThatThrownBy(() -> service.publicBranding("missing")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.publicBranding("frozen")).isInstanceOf(ApiException.class);
    }

    @Test
    void allReturnsOnlyActiveTenants() {
        Tenant acme = tenant("acme", "Acme", "olympus", RecordStatus.ACTIVE);
        when(tenants.findAllByStatusOrderByNameAsc(RecordStatus.ACTIVE)).thenReturn(List.of(acme));
        when(users.countByTenantId(acme.getId())).thenReturn(1L);

        var listed = service.all();
        assertThat(listed).extracting(TenantResponse::status).containsExactly("ACTIVE");
        assertThat(listed).extracting(TenantResponse::key).containsExactly("acme");
        verify(tenants).findAllByStatusOrderByNameAsc(RecordStatus.ACTIVE);
    }
}
