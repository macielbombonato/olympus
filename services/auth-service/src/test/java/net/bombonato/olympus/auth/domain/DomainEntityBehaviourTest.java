package net.bombonato.olympus.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DomainEntityBehaviourTest {

    @Test
    void auditedEntitiesStampCreationAndPreserveAnExistingTimestamp() {
        Tenant tenant = new Tenant();
        assertThat(tenant.getCreatedAt()).isNull();
        tenant.onCreate();
        assertThat(tenant.getCreatedAt()).isNotNull();
        assertThat(tenant.getUpdatedAt()).isEqualTo(tenant.getCreatedAt());
        Instant created = Instant.parse("2020-01-01T00:00:00Z");
        tenant.setCreatedAt(created);
        tenant.onCreate();
        assertThat(tenant.getCreatedAt()).isEqualTo(created);
        assertThat(tenant.getUpdatedAt()).isAfter(created);
        Instant before = tenant.getUpdatedAt();
        tenant.onUpdate();
        assertThat(tenant.getUpdatedAt()).isAfterOrEqualTo(before);

        UUID id = UUID.randomUUID();
        tenant.setId(id);
        tenant.setCreatedBy("seed");
        tenant.setUpdatedBy("editor");
        assertThat(tenant.getId()).isEqualTo(id);
        assertThat(tenant.getCreatedBy()).isEqualTo("seed");
        assertThat(tenant.getUpdatedBy()).isEqualTo("editor");
    }

    @Test
    void tenantRoundTripsEveryColumn() {
        Tenant tenant = new Tenant();
        tenant.setKey("acme");
        tenant.setName("Acme");
        tenant.setAppName("Acme App");
        tenant.setPaletteId("forest");
        tenant.setIconId("leaf");
        tenant.setStatus(RecordStatus.LOCKED);
        tenant.setShowAds(true);
        tenant.setAdClient("ca");
        tenant.setAdSlot("slot");
        tenant.setAnalyticsId("G-1");
        tenant.setSendAuthEmail(true);
        tenant.setEmailUseTenantConfig(true);
        tenant.setEmailFrom("from@acme.test");
        tenant.setSmtpHost("smtp.acme.test");
        tenant.setSmtpPort(2525);
        tenant.setSmtpUsername("mailer");
        tenant.setSmtpPasswordEnc("cipher");
        tenant.setSmtpTls(false);

        assertThat(tenant.getKey()).isEqualTo("acme");
        assertThat(tenant.getName()).isEqualTo("Acme");
        assertThat(tenant.getAppName()).isEqualTo("Acme App");
        assertThat(tenant.getPaletteId()).isEqualTo("forest");
        assertThat(tenant.getIconId()).isEqualTo("leaf");
        assertThat(tenant.getStatus()).isEqualTo(RecordStatus.LOCKED);
        assertThat(tenant.isShowAds()).isTrue();
        assertThat(tenant.getAdClient()).isEqualTo("ca");
        assertThat(tenant.getAdSlot()).isEqualTo("slot");
        assertThat(tenant.getAnalyticsId()).isEqualTo("G-1");
        assertThat(tenant.isSendAuthEmail()).isTrue();
        assertThat(tenant.isEmailUseTenantConfig()).isTrue();
        assertThat(tenant.getEmailFrom()).isEqualTo("from@acme.test");
        assertThat(tenant.getSmtpHost()).isEqualTo("smtp.acme.test");
        assertThat(tenant.getSmtpPort()).isEqualTo(2525);
        assertThat(tenant.getSmtpUsername()).isEqualTo("mailer");
        assertThat(tenant.getSmtpPasswordEnc()).isEqualTo("cipher");
        assertThat(tenant.isSmtpTls()).isFalse();
        assertThat(RecordStatus.valueOf("ACTIVE")).isEqualTo(RecordStatus.ACTIVE);
    }

    @Test
    void userGroupAndCredentialRowsRoundTrip() {
        Tenant tenant = new Tenant();
        tenant.setKey("default");
        PermissionGroup group = new PermissionGroup();
        UUID groupId = UUID.randomUUID();
        group.setId(groupId);
        group.setName("Ops");
        group.setDescription("desk");
        group.setStatus(RecordStatus.LOCKED);
        group.setRoot(true);
        group.setSystemGroup(true);
        group.setPermissions(Set.of("USER_LIST"));
        group.onCreate();
        group.onUpdate();
        assertThat(group.getId()).isEqualTo(groupId);
        assertThat(group.getName()).isEqualTo("Ops");
        assertThat(group.getDescription()).isEqualTo("desk");
        assertThat(group.getStatus()).isEqualTo(RecordStatus.LOCKED);
        assertThat(group.isRoot()).isTrue();
        assertThat(group.isSystemGroup()).isTrue();
        assertThat(group.getPermissions()).containsExactly("USER_LIST");
        assertThat(group.getCreatedAt()).isNotNull();

        AppUser user = new AppUser();
        UUID userId = UUID.randomUUID();
        UUID avatar = UUID.randomUUID();
        Instant signIn = Instant.parse("2024-02-02T00:00:00Z");
        user.setId(userId);
        user.setTenant(tenant);
        user.setUsername("ada");
        user.setEmail("ada@example.com");
        user.setName("Ada");
        user.setMobile("555");
        user.setPasswordHash("hash");
        user.setStatus(RecordStatus.LOCKED);
        user.setSystemUser(true);
        user.setLocale("pt-BR");
        user.setAvatarFileId(avatar);
        user.setSignInCount(4);
        user.setCurrentSignInAt(signIn);
        user.setCurrentSignInIp("10.0.0.1");
        user.setLastSignInAt(signIn.minusSeconds(10));
        user.setLastSignInIp("10.0.0.2");
        user.setPermissions(Set.of("USER_VIEW"));
        user.setGroups(Set.of(group));
        user.onUpdate();

        assertThat(user.getId()).isEqualTo(userId);
        assertThat(user.getTenant()).isSameAs(tenant);
        assertThat(user.getUsername()).isEqualTo("ada");
        assertThat(user.getEmail()).isEqualTo("ada@example.com");
        assertThat(user.getName()).isEqualTo("Ada");
        assertThat(user.getMobile()).isEqualTo("555");
        assertThat(user.getPasswordHash()).isEqualTo("hash");
        assertThat(user.getStatus()).isEqualTo(RecordStatus.LOCKED);
        assertThat(user.isSystemUser()).isTrue();
        assertThat(user.getLocale()).isEqualTo("pt-BR");
        assertThat(user.getAvatarFileId()).isEqualTo(avatar);
        assertThat(user.getSignInCount()).isEqualTo(4);
        assertThat(user.getCurrentSignInAt()).isEqualTo(signIn);
        assertThat(user.getCurrentSignInIp()).isEqualTo("10.0.0.1");
        assertThat(user.getLastSignInAt()).isEqualTo(signIn.minusSeconds(10));
        assertThat(user.getLastSignInIp()).isEqualTo("10.0.0.2");
        assertThat(user.getPermissions()).containsExactly("USER_VIEW");
        assertThat(user.getGroups()).containsExactly(group);

        PasswordResetToken reset = new PasswordResetToken();
        reset.onCreate();
        assertThat(reset.getId()).isNotNull();
        assertThat(reset.getCreatedAt()).isNotNull();
        UUID resetId = UUID.randomUUID();
        Instant created = Instant.parse("2024-03-03T00:00:00Z");
        reset.setId(resetId);
        reset.setCreatedAt(created);
        reset.onCreate();
        reset.setUserId(userId);
        reset.setTokenHash("a".repeat(64));
        reset.setExpiresAt(created.plusSeconds(3600));
        reset.setUsedAt(created.plusSeconds(10));
        assertThat(reset.getId()).isEqualTo(resetId);
        assertThat(reset.getCreatedAt()).isEqualTo(created);
        assertThat(reset.getUserId()).isEqualTo(userId);
        assertThat(reset.getTokenHash()).hasSize(64);
        assertThat(reset.getExpiresAt()).isAfter(created);
        assertThat(reset.getUsedAt()).isAfter(created);

        RefreshToken session = new RefreshToken();
        session.onCreate();
        UUID sessionId = session.getId();
        Instant sessionCreated = session.getCreatedAt();
        session.onCreate();
        UUID family = UUID.randomUUID();
        UUID replaced = UUID.randomUUID();
        session.setUserId(userId);
        session.setTenantId(tenant.getId());
        session.setTokenHash("b".repeat(64));
        session.setFamilyId(family);
        session.setExpiresAt(created.plusSeconds(10));
        session.setUsedAt(created);
        session.setRevokedAt(created);
        session.setReplacedById(replaced);
        session.setUserAgent("agent");
        session.setIp("127.0.0.1");
        assertThat(session.getId()).isEqualTo(sessionId);
        assertThat(session.getCreatedAt()).isEqualTo(sessionCreated);
        assertThat(session.getUserId()).isEqualTo(userId);
        assertThat(session.getTenantId()).isNull();
        session.setTenantId(UUID.randomUUID());
        assertThat(session.getTenantId()).isNotNull();
        assertThat(session.getTokenHash()).startsWith("b");
        assertThat(session.getFamilyId()).isEqualTo(family);
        assertThat(session.getExpiresAt()).isAfter(created);
        assertThat(session.getUsedAt()).isEqualTo(created);
        assertThat(session.getRevokedAt()).isEqualTo(created);
        assertThat(session.getReplacedById()).isEqualTo(replaced);
        assertThat(session.getUserAgent()).isEqualTo("agent");
        assertThat(session.getIp()).isEqualTo("127.0.0.1");

        SigningKey key = new SigningKey();
        key.onCreate();
        assertThat(key.getCreatedAt()).isNotNull();
        assertThat(key.isActive()).isTrue();
        Instant stamped = Instant.parse("2024-04-04T00:00:00Z");
        key.setCreatedAt(stamped);
        key.onCreate();
        key.setKid("kid");
        key.setPublicPem("pub");
        key.setPrivatePem("priv");
        key.setActive(false);
        assertThat(key.getCreatedAt()).isEqualTo(stamped);
        assertThat(key.getKid()).isEqualTo("kid");
        assertThat(key.getPublicPem()).isEqualTo("pub");
        assertThat(key.getPrivatePem()).isEqualTo("priv");
        assertThat(key.isActive()).isFalse();
    }
}
