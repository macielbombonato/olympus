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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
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

class TenantServiceLifecycleTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private final AuthProperties props = new AuthProperties();
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private TenantService service;

    @BeforeEach
    void setUp() {
        props.setDefaultTenant("Default");
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findById(acme.getId())).thenReturn(Optional.of(acme));
        when(tenants.findByKey(any())).thenReturn(Optional.empty());
        service = new TenantService(tenants, users, crypto, props, refreshTokens, audit);
        signIn(UUID.randomUUID(), home, true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static TenantRequest full(String key) {
        return new TenantRequest(key, " Acme ", null, null, null, true, " ca-pub ", " slot ", " G-1 ", true, true,
                " mail@acme.io ", " smtp.acme.io ", 2525, " mailer ", "s3cret", false);
    }

    private static TenantRequest minimal(String key) {
        return new TenantRequest(key, "Acme", null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    @Test
    void listAndGet() {
        when(tenants.search(eq("%ac%"), any())).thenReturn(new PageImpl<>(List.of(acme)));
        assertThat(service.list(0, 10, "ac").content()).extracting(t -> t.key()).containsExactly("acme");
        assertThat(service.get(acme.getId()).key()).isEqualTo("acme");
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).hasMessageContaining("not found");
    }

    @Test
    void createWithEveryFieldEncryptsTheSmtpPassword() {
        service.create(full(" NEW "));

        org.mockito.ArgumentCaptor<Tenant> saved = org.mockito.ArgumentCaptor.forClass(Tenant.class);
        verify(tenants).save(saved.capture());
        Tenant t = saved.getValue();
        assertThat(t.getKey()).isEqualTo("new");
        assertThat(t.isShowAds()).isTrue();
        assertThat(t.getAdClient()).isEqualTo("ca-pub");
        assertThat(t.getAdSlot()).isEqualTo("slot");
        assertThat(t.getAnalyticsId()).isEqualTo("G-1");
        assertThat(t.isSendAuthEmail()).isTrue();
        assertThat(t.isEmailUseTenantConfig()).isTrue();
        assertThat(t.getEmailFrom()).isEqualTo("mail@acme.io");
        assertThat(t.getSmtpHost()).isEqualTo("smtp.acme.io");
        assertThat(t.getSmtpPort()).isEqualTo(2525);
        assertThat(t.getSmtpUsername()).isEqualTo("mailer");
        assertThat(t.isSmtpTls()).isFalse();
        assertThat(crypto.decrypt(t.getSmtpPasswordEnc())).isEqualTo("s3cret");
    }

    @Test
    void createWithDefaults() {
        service.create(minimal("new"));
        org.mockito.ArgumentCaptor<Tenant> saved = org.mockito.ArgumentCaptor.forClass(Tenant.class);
        verify(tenants).save(saved.capture());
        Tenant t = saved.getValue();
        assertThat(t.isShowAds()).isFalse();
        assertThat(t.isSendAuthEmail()).isFalse();
        assertThat(t.isEmailUseTenantConfig()).isFalse();
        assertThat(t.isSmtpTls()).isTrue();
        assertThat(t.getSmtpPasswordEnc()).isNull();
    }

    @Test
    void createValidation() {
        assertThatThrownBy(() -> service.create(minimal(" "))).hasMessageContaining("key is required");
        when(tenants.findByKey("acme")).thenReturn(Optional.of(acme));
        assertThatThrownBy(() -> service.create(minimal("acme"))).hasMessageContaining("already exists");
    }

    @Test
    void partialUpdateKeepsUnsetFields() {
        acme.setAdClient("keep");
        acme.setSmtpPasswordEnc("enc");
        acme.setSmtpTls(true);

        service.update(acme.getId(), minimal("acme"));

        assertThat(acme.getAdClient()).isEqualTo("keep");
        assertThat(acme.getSmtpPasswordEnc()).isEqualTo("enc");
        assertThat(acme.isSmtpTls()).isTrue();

        service.update(acme.getId(), full("acme2"));
        assertThat(acme.getKey()).isEqualTo("acme2");
        assertThat(acme.getSmtpPort()).isEqualTo(2525);
    }

    @Test
    void updateValidation() {
        assertThatThrownBy(() -> service.update(acme.getId(), minimal(null))).hasMessageContaining("key is required");
        assertThatThrownBy(() -> service.update(home.getId(), minimal("renamed")))
                .hasMessageContaining("default tenant key");
        when(tenants.existsByKeyAndIdNot("taken", acme.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(acme.getId(), minimal("taken"))).hasMessageContaining("already exists");
        assertThat(service.update(home.getId(), minimal("default")).key()).isEqualTo("default");
        Tenant keyless = tenant(null, RecordStatus.ACTIVE);
        when(tenants.findById(keyless.getId())).thenReturn(Optional.of(keyless));
        assertThat(service.update(keyless.getId(), minimal("fresh")).key()).isEqualTo("fresh");
    }

    @Test
    void lockRevokesSessionsAndUnlockRestores() {
        assertThat(service.lock(acme.getId()).status()).isEqualTo("LOCKED");
        verify(refreshTokens).revokeAllForTenant(eq(acme.getId()), any());
        assertThat(service.unlock(acme.getId()).status()).isEqualTo("ACTIVE");
        verify(audit).record(any(), eq("Tenant"), eq(acme.getId()), eq("LOCK"), eq("key=acme"));
        verify(audit).record(any(), eq("Tenant"), eq(acme.getId()), eq("UNLOCK"), eq("key=acme"));
    }

    @Test
    void deleteGuardsDefaultAndPopulatedTenants() {
        assertThatThrownBy(() -> service.delete(home.getId())).hasMessageContaining("default tenant cannot");
        when(users.countByTenantId(acme.getId())).thenReturn(3L);
        assertThatThrownBy(() -> service.delete(acme.getId())).hasMessageContaining("has users");
        verify(tenants, never()).delete(any());

        when(users.countByTenantId(acme.getId())).thenReturn(0L);
        service.delete(acme.getId());
        verify(tenants).delete(acme);
    }

    @Test
    void publicBrandingWithoutAnyDefaultIsNotFound() {
        props.setDefaultTenant(null);
        assertThatThrownBy(() -> service.publicBranding(null)).hasMessageContaining("not found");
    }
}
