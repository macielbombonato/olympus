package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.security.EffectivePermissions;
import net.bombonato.olympus.auth.tenancy.TenantHierarchy;

class ViewsCoverageTest {

    @Test
    void rendersMissingStatusGroupsAndSecretsAsSafeDefaults() {
        Tenant tenant = new Tenant();
        tenant.setId(UUID.randomUUID());
        tenant.setKey("acme");
        tenant.setName("Acme");
        tenant.setAppName("Acme");
        tenant.setPaletteId("forest");
        tenant.setIconId("not-a-real-icon");
        tenant.setStatus(null);
        tenant.setSmtpPasswordEnc("  ");

        var response = Views.tenant(tenant, 3, TenantHierarchy.of(List.of(tenant)), false);
        assertThat(response.status()).isEqualTo("ACTIVE");
        assertThat(response.iconId()).isEqualTo("olympus");
        assertThat(response.smtpPasswordSet()).isFalse();
        assertThat(response.userCount()).isEqualTo(3);
        tenant.setSmtpPasswordEnc("cipher");
        tenant.setStatus(RecordStatus.LOCKED);
        tenant.setIconId("leaf");
        assertThat(Views.tenant(tenant, 0, TenantHierarchy.of(List.of(tenant)), true).smtpPasswordSet()).isTrue();
        assertThat(Views.tenant(tenant, 0, TenantHierarchy.of(List.of(tenant)), true).status()).isEqualTo("LOCKED");
        assertThat(Views.tenant(tenant, 0, TenantHierarchy.of(List.of(tenant)), true).iconId()).isEqualTo("leaf");
        assertThat(Views.publicTenant(tenant).iconId()).isEqualTo("leaf");
        assertThat(Views.tenant(tenant).iconId()).isEqualTo("leaf");
        assertThat(Views.tenant(tenant).showAds()).isFalse();

        PermissionGroup locked = group("Zed", RecordStatus.LOCKED);
        PermissionGroup unnamed = group(null, RecordStatus.ACTIVE);
        PermissionGroup ops = group("Ops", RecordStatus.ACTIVE);
        AppUser user = new AppUser();
        user.setId(UUID.randomUUID());
        user.setUsername("ada");
        user.setName("Ada");
        user.setEmail("ada@example.com");
        user.setStatus(null);
        user.setLocale(null);
        user.setGroups(null);
        user.setPermissions(null);
        user.setSignInCount(2);
        user.setLastSignInAt(Instant.parse("2024-01-01T00:00:00Z"));
        EffectivePermissions access = new EffectivePermissions(true, null);

        assertThat(Views.user(user, access).status()).isEqualTo("ACTIVE");
        assertThat(Views.user(user, access).tenantId()).isNull();
        assertThat(Views.user(user, access).groups()).isEmpty();
        assertThat(Views.user(user, access).root()).isTrue();
        assertThat(Views.me(user, tenant, access).locale()).isEqualTo("en");
        assertThat(Views.me(user, tenant, access).groups()).isEmpty();
        assertThat(Views.activeGroupNames(user)).isEmpty();

        user.setGroups(Set.of(locked, unnamed, ops));
        user.setTenant(tenant);
        user.setStatus(RecordStatus.LOCKED);
        user.setPermissions(new java.util.HashSet<>(java.util.List.of("USER_LIST")));
        assertThat(Views.activeGroupNames(user)).containsExactly("Ops", null);
        assertThat(Views.user(user, access).groups()).extracting(group -> group.name()).containsExactly("Ops", "Zed", null);
        assertThat(Views.user(user, access).tenantKey()).isEqualTo("acme");
        assertThat(Views.me(user, tenant, access).groups()).extracting(group -> group.name()).containsExactly("Ops", null);

        PermissionGroup bare = new PermissionGroup();
        bare.setId(UUID.randomUUID());
        bare.setName("Bare");
        assertThat(Views.group(bare, 4).status()).isEqualTo("ACTIVE");
        assertThat(Views.group(bare, 4).memberCount()).isEqualTo(4);
        bare.setStatus(RecordStatus.LOCKED);
        assertThat(Views.group(bare, 0).status()).isEqualTo("LOCKED");
    }

    private static PermissionGroup group(String name, RecordStatus status) {
        PermissionGroup group = new PermissionGroup();
        group.setId(UUID.randomUUID());
        group.setName(name);
        group.setStatus(status);
        return group;
    }
}
