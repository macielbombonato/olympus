package net.bombonato.olympus.auth.service;

import java.util.Comparator;
import java.util.List;

import net.bombonato.olympus.auth.api.GroupRef;
import net.bombonato.olympus.auth.api.GroupResponse;
import net.bombonato.olympus.auth.api.Me;
import net.bombonato.olympus.auth.api.MeTenant;
import net.bombonato.olympus.auth.api.PublicTenantResponse;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.domain.TenantBranding;
import net.bombonato.olympus.auth.security.EffectivePermissions;
import net.bombonato.olympus.auth.support.Texts;

public final class Views {

    private Views() {
    }

    public static Me me(AppUser user, Tenant sessionTenant, EffectivePermissions access) {
        return new Me(
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.getEmail(),
                user.getMobile(),
                Texts.locale(user.getLocale()),
                user.getAvatarFileId(),
                access.root(),
                List.copyOf(access.permissions()),
                activeGroups(user),
                tenant(sessionTenant),
                user.getSignInCount(),
                user.getLastSignInAt(),
                user.getLastSignInIp());
    }

    public static UserResponse user(AppUser user, EffectivePermissions access) {
        List<PermissionGroup> groups = sortedGroups(user);
        return new UserResponse(
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.getEmail(),
                user.getMobile(),
                Texts.locale(user.getLocale()),
                user.getStatus() == null ? RecordStatus.ACTIVE.name() : user.getStatus().name(),
                user.isSystemUser(),
                access.root(),
                user.getTenant() == null ? null : user.getTenant().getId(),
                user.getTenant() == null ? null : user.getTenant().getKey(),
                user.getTenant() == null ? null : user.getTenant().getName(),
                groups.stream().map(PermissionGroup::getId).toList(),
                groups.stream().map(g -> new GroupRef(g.getId(), g.getName())).toList(),
                Texts.permissions(user.getPermissions()),
                List.copyOf(access.permissions()),
                user.getAvatarFileId(),
                user.getSignInCount(),
                user.getCurrentSignInAt(),
                user.getCurrentSignInIp(),
                user.getLastSignInAt(),
                user.getLastSignInIp(),
                user.getCreatedAt(),
                user.getUpdatedAt());
    }

    public static GroupResponse group(PermissionGroup group, long memberCount) {
        return new GroupResponse(
                group.getId(),
                group.getName(),
                group.getDescription(),
                group.getStatus() == null ? RecordStatus.ACTIVE.name() : group.getStatus().name(),
                group.isRoot(),
                group.isSystemGroup(),
                Texts.permissions(group.getPermissions()),
                memberCount,
                group.getCreatedAt(),
                group.getUpdatedAt());
    }

    public static TenantResponse tenant(Tenant tenant, long userCount) {
        String secret = tenant.getSmtpPasswordEnc();
        return new TenantResponse(
                tenant.getId(),
                tenant.getKey(),
                tenant.getName(),
                tenant.getAppName(),
                tenant.getPaletteId(),
                TenantBranding.resolveIcon(tenant.getIconId()),
                tenant.getStatus() == null ? RecordStatus.ACTIVE.name() : tenant.getStatus().name(),
                tenant.isShowAds(),
                tenant.getAdClient(),
                tenant.getAdSlot(),
                tenant.getAnalyticsId(),
                tenant.isSendAuthEmail(),
                tenant.isEmailUseTenantConfig(),
                tenant.getEmailFrom(),
                tenant.getSmtpHost(),
                tenant.getSmtpPort(),
                tenant.getSmtpUsername(),
                secret != null && !secret.isBlank(),
                tenant.isSmtpTls(),
                userCount,
                tenant.getCreatedAt(),
                tenant.getUpdatedAt());
    }

    public static PublicTenantResponse publicTenant(Tenant tenant) {
        return new PublicTenantResponse(tenant.getAppName(), tenant.getPaletteId(),
                TenantBranding.resolveIcon(tenant.getIconId()));
    }

    public static MeTenant tenant(Tenant tenant) {
        return new MeTenant(
                tenant.getId(),
                tenant.getKey(),
                tenant.getName(),
                tenant.getAppName(),
                tenant.getPaletteId(),
                TenantBranding.resolveIcon(tenant.getIconId()),
                tenant.isShowAds(),
                tenant.getAdClient(),
                tenant.getAdSlot(),
                tenant.getAnalyticsId());
    }

    public static List<String> activeGroupNames(AppUser user) {
        return sortedGroups(user).stream()
                .filter(g -> g.getStatus() == RecordStatus.ACTIVE)
                .map(PermissionGroup::getName)
                .toList();
    }

    private static List<GroupRef> activeGroups(AppUser user) {
        return sortedGroups(user).stream()
                .filter(g -> g.getStatus() == RecordStatus.ACTIVE)
                .map(g -> new GroupRef(g.getId(), g.getName()))
                .toList();
    }

    private static List<PermissionGroup> sortedGroups(AppUser user) {
        if (user.getGroups() == null || user.getGroups().isEmpty()) {
            return List.of();
        }
        return user.getGroups().stream()
                .sorted(Comparator.comparing(PermissionGroup::getName, Comparator.nullsLast(String::compareToIgnoreCase)))
                .toList();
    }
}
