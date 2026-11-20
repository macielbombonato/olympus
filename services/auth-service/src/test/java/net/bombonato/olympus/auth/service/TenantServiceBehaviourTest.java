package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.api.TenantRequest;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;

class TenantServiceBehaviourTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final AuthProperties props = new AuthProperties();
    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private TenantService service;

    @BeforeEach
    void setUp() {
        props.setDefaultTenant("default");
        when(tenants.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(users.countByTenantId(any())).thenReturn(2L);
        service = new TenantService(tenants, users, crypto, props, refreshTokens, audit);
        signIn(UUID.randomUUID(), tenant("default", RecordStatus.ACTIVE), true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsGetsAndRejectsAMissingTenant() {
        Tenant row = tenant("acme", RecordStatus.ACTIVE);
        when(tenants.search(eq("%ac%"), any())).thenReturn(new PageImpl<>(java.util.List.of(row)));
        assertThat(service.list(0, 10, " AC ").content()).extracting(item -> item.key()).containsExactly("acme");
        assertThat(service.list(0, 10, " AC ").content().get(0).userCount()).isEqualTo(2L);
        when(tenants.findById(row.getId())).thenReturn(Optional.of(row));
        assertThat(service.get(row.getId()).name()).isEqualTo("acme");
        when(tenants.findById(row.getId())).thenReturn(Optional.empty());
        assertStatus(() -> service.get(row.getId()), HttpStatus.NOT_FOUND);
    }

    @Test
    void createStoresMailSettingsAndRejectsADuplicateOrBlankKey() {
        when(tenants.findByKey("acme")).thenReturn(Optional.empty());
        var created = service.create(request(" Acme ", "Acme Corp", "secret-smtp", 2525, false));
        assertThat(created.key()).isEqualTo("acme");
        assertThat(created.smtpPasswordSet()).isTrue();
        assertThat(created.smtpPort()).isEqualTo(2525);
        assertThat(created.smtpTls()).isFalse();
        assertThat(created.sendAuthEmail()).isTrue();
        assertThat(created.showAds()).isTrue();
        verify(audit).record(eq("auth-service"), eq("Tenant"), any(), eq("CREATE"), org.mockito.ArgumentMatchers.contains("acme"));

        when(tenants.findByKey("blank")).thenReturn(Optional.empty());
        var defaults = service.create(new TenantRequest("blank", "Blank", " ", null, null, null, " ", null, null, null, null,
                " ", null, null, " ", null, null));
        assertThat(defaults.appName()).isEqualTo("Olympus");
        assertThat(defaults.paletteId()).isEqualTo("olympus");
        assertThat(defaults.iconId()).isEqualTo("olympus");
        assertThat(defaults.showAds()).isFalse();
        assertThat(defaults.sendAuthEmail()).isFalse();
        assertThat(defaults.smtpTls()).isTrue();
        assertThat(defaults.smtpPasswordSet()).isFalse();
        assertThat(defaults.emailFrom()).isNull();

        when(tenants.findByKey("acme")).thenReturn(Optional.of(tenant("acme", RecordStatus.ACTIVE)));
        assertStatus(() -> service.create(request("acme", "Other", null, null, null)), HttpStatus.CONFLICT);
        assertStatus(() -> service.create(request("  ", "Other", null, null, null)), HttpStatus.BAD_REQUEST);
    }

    @Test
    void updateKeepsOmittedSecretsAndRefusesToRenameOrDeleteTheDefault() {
        Tenant row = tenant("default", RecordStatus.ACTIVE);
        row.setShowAds(true);
        row.setSmtpPasswordEnc("keep");
        row.setEmailFrom("keep@example.com");
        when(tenants.findById(row.getId())).thenReturn(Optional.of(row));
        when(tenants.existsByKeyAndIdNot(any(), any())).thenReturn(false);

        var updated = service.update(row.getId(), request("default", "Renamed", "  ", null, null));
        assertThat(updated.name()).isEqualTo("Renamed");
        assertThat(updated.showAds()).isTrue();
        assertThat(row.getSmtpPasswordEnc()).isEqualTo("keep");
        assertThat(row.getEmailFrom()).isEqualTo("from@example.com");
        service.update(row.getId(), new TenantRequest("default", "Renamed", null, null, null, null, null, null, null, null,
                null, null, null, null, null, "  ", null));
        assertThat(row.isShowAds()).isTrue();
        assertThat(row.getEmailFrom()).isEqualTo("from@example.com");
        assertThat(row.getSmtpPasswordEnc()).isEqualTo("keep");

        assertStatus(() -> service.update(row.getId(), request("other", "Renamed", null, null, null)), HttpStatus.CONFLICT);
        when(tenants.existsByKeyAndIdNot("taken", row.getId())).thenReturn(true);
        row.setKey("branch");
        props.setDefaultTenant("default");
        assertStatus(() -> service.update(row.getId(), request("taken", "Renamed", null, null, null)), HttpStatus.CONFLICT);
        assertStatus(() -> service.update(row.getId(), request(" ", "Renamed", null, null, null)), HttpStatus.BAD_REQUEST);

        assertThat(service.lock(row.getId()).status()).isEqualTo("LOCKED");
        verify(refreshTokens).revokeAllForTenant(eq(row.getId()), any());
        assertThat(service.unlock(row.getId()).status()).isEqualTo("ACTIVE");
        row.setKey("default");
        assertStatus(() -> service.delete(row.getId()), HttpStatus.CONFLICT);
        row.setKey("branch");
        when(users.countByTenantId(row.getId())).thenReturn(1L);
        assertStatus(() -> service.delete(row.getId()), HttpStatus.CONFLICT);
        when(users.countByTenantId(row.getId())).thenReturn(0L);
        service.delete(row.getId());
        verify(tenants).delete(row);
        verify(audit).record(eq("auth-service"), eq("Tenant"), eq(row.getId()), eq("DELETE"), any());
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void publicBrandingRejectsALockedOrUnknownTenant() {
        props.setDefaultTenant("  ");
        assertStatus(() -> service.publicBranding(null), HttpStatus.NOT_FOUND);
        props.setDefaultTenant("missing");
        when(tenants.findByKey("missing")).thenReturn(Optional.empty());
        assertStatus(() -> service.publicBranding(null), HttpStatus.NOT_FOUND);
        Tenant locked = tenant("acme", RecordStatus.LOCKED);
        when(tenants.findByKey("acme")).thenReturn(Optional.of(locked));
        assertStatus(() -> service.publicBranding("ACME"), HttpStatus.NOT_FOUND);
    }

    private static TenantRequest request(String key, String name, String smtpPassword, Integer port, Boolean tls) {
        return new TenantRequest(key, name, null, null, null, true, "ca-pub", "slot", "G-1", true, true,
                "from@example.com", "smtp.example.com", port, "mailer", smtpPassword, tls);
    }

    private static void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status));
    }
}
