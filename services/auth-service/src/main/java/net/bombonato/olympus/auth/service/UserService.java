package net.bombonato.olympus.auth.service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.CreateUserRequest;
import net.bombonato.olympus.auth.api.UpdateUserRequest;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PasswordPolicy;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.PrivilegeGuard;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.support.Pages;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.auth.tenancy.TenantHierarchy;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.PageResponse;

@Service
public class UserService {

    private static final String SERVICE = "auth-service";
    private static final String ROOT_USERNAME = "rootuser";
    private static final String MOVE_PERMISSION_VIEW = CorePermission.TENANT_LIST.name();
    private static final String MOVE_PERMISSION_EDIT = CorePermission.TENANT_EDIT.name();

    private final UserRepository users;
    private final TenantRepository tenants;
    private final GroupRepository groups;
    private final PasswordEncoder encoder;
    private final PermissionResolver permissions;
    private final PrivilegeGuard privilege;
    private final RefreshTokenService refreshTokens;
    private final AuditPublisher audit;
    private final TenantAccessService tenantAccess;

    public UserService(UserRepository users, TenantRepository tenants, GroupRepository groups, PasswordEncoder encoder,
            PermissionResolver permissions, PrivilegeGuard privilege, RefreshTokenService refreshTokens, AuditPublisher audit,
            TenantAccessService tenantAccess) {
        this.users = users;
        this.tenants = tenants;
        this.groups = groups;
        this.encoder = encoder;
        this.permissions = permissions;
        this.privilege = privilege;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.tenantAccess = tenantAccess;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> list(int page, int size, String q, boolean allTenants) {
        OlympusPrincipal caller = CurrentUser.get();
        UUID tenantId = allTenants && caller.has(CorePermission.USER_VIEW_ALL_DATA.name()) ? null : caller.tenantId();
        Page<AppUser> result = users.search(tenantId, Pages.like(q), Pages.of(page, size, Sort.by("username")));
        return PageResponse.of(result, this::toResponse);
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return toResponse(requireVisible(id));
    }

    @Transactional
    public UserResponse create(CreateUserRequest request) {
        OlympusPrincipal caller = CurrentUser.get();
        String username = Texts.lower(request.username());
        String email = Texts.lower(request.email());
        if (username == null || email == null) {
            throw ApiException.badRequest("Username and email are required");
        }
        if (ROOT_USERNAME.equals(username)) {
            throw ApiException.forbidden("rootuser is reserved");
        }
        PasswordPolicy.check(request.password());
        if (users.existsByUsername(username)) {
            throw ApiException.conflict("Username already exists");
        }
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("Email already exists");
        }
        List<PermissionGroup> membership = resolveGroups(request.groupIds());
        List<String> direct = Texts.permissions(request.permissions());
        for (PermissionGroup group : membership) {
            privilege.assertMayGrant(caller, group.getPermissions(), Set.of(), group.isRoot());
        }
        privilege.assertMayGrant(caller, direct, Set.of(), false);

        AppUser user = new AppUser();
        Tenant home = resolveCreateTenant(caller, request.tenantId());
        TenantPlan tenantPlan = planTenants(caller, user, home, request.tenantIds());
        user.setTenant(home);
        user.getAuthorizedTenants().addAll(tenantPlan.next());
        user.setUsername(username);
        user.setEmail(email);
        user.setName(request.name().trim());
        user.setMobile(Texts.trimToNull(request.mobile()));
        user.setLocale(checkedLocale(request.locale()));
        user.setPasswordHash(encoder.encode(request.password()));
        user.setStatus(RecordStatus.ACTIVE);
        user.setSystemUser(false);
        user.setCreatedBy(caller.username());
        user.getGroups().addAll(membership);
        user.getPermissions().addAll(direct);
        users.save(user);
        audit.record(SERVICE, "User", user.getId(), "CREATE", "username=" + username
                + (tenantPlan.next().size() > 1 ? ", tenants=" + keys(tenantPlan.next()) : ""));
        return toResponse(user);
    }

    @Transactional
    public UserResponse update(UUID id, UpdateUserRequest request) {
        OlympusPrincipal caller = CurrentUser.get();
        AppUser user = requireVisible(id);
        assertMayEdit(caller, user);
        String email = Texts.lower(request.email());
        if (email == null) {
            throw ApiException.badRequest("Email is required");
        }
        if (users.existsByEmailAndIdNot(email, user.getId())) {
            throw ApiException.conflict("Email already exists");
        }
        Tenant destination = resolveMoveTarget(caller, user, request.tenantId());
        TenantPlan tenantPlan = planTenants(caller, user, destination != null ? destination : user.getTenant(),
                request.tenantIds());
        List<PermissionGroup> membership = resolveGroups(request.groupIds());
        List<String> direct = Texts.permissions(request.permissions());
        if (user.isSystemUser() && (groupsChanged(user, membership) || !new HashSet<>(direct).equals(new HashSet<>(user.getPermissions())))) {
            throw ApiException.forbidden("rootuser groups and permissions cannot be changed");
        }
        if (!user.isSystemUser()) {
            Set<UUID> previous = new HashSet<>();
            for (PermissionGroup group : user.getGroups()) {
                previous.add(group.getId());
            }
            for (PermissionGroup group : membership) {
                if (!previous.contains(group.getId())) {
                    privilege.assertMayGrant(caller, group.getPermissions(), Set.of(), group.isRoot());
                }
            }
            privilege.assertMayGrant(caller, direct, user.getPermissions(), false);
        }
        user.setName(request.name().trim());
        user.setEmail(email);
        user.setMobile(Texts.trimToNull(request.mobile()));
        user.setLocale(checkedLocale(request.locale()));
        user.setAvatarFileId(request.avatarFileId());
        user.setUpdatedBy(caller.username());
        replaceGroups(user, membership);
        replacePermissions(user, direct);
        audit.record(SERVICE, "User", user.getId(), "UPDATE", "username=" + user.getUsername());
        if (destination != null) {
            moveToTenant(caller, user, destination);
        }
        applyTenantPlan(caller, user, tenantPlan, destination != null);
        return toResponse(user);
    }

    /** Authorized tenants after a create/update, plus what changed compared with the stored ones. */
    private record TenantPlan(List<Tenant> next, List<Tenant> added, List<Tenant> removed) {
    }

    /**
     * Validates the requested authorized tenants before anything is written. The home tenant is always part of the
     * result. Without {@code requested} (or when it matches the current set) nothing changes besides following a home
     * move; any other change needs {@code TENANT_LIST} + {@code TENANT_EDIT} (root bypasses), and every NEW tenant must
     * exist and be effectively active. Tenants already granted may be kept even if they are blocked now.
     */
    private TenantPlan planTenants(OlympusPrincipal caller, AppUser user, Tenant newHome, List<UUID> requested) {
        Map<UUID, Tenant> current = new LinkedHashMap<>();
        Tenant oldHome = user.getTenant();
        if (oldHome != null) {
            current.put(oldHome.getId(), oldHome);
        }
        user.getAuthorizedTenants().forEach(t -> current.putIfAbsent(t.getId(), t));
        Map<UUID, Tenant> next = new LinkedHashMap<>(current);
        if (oldHome != null && !oldHome.getId().equals(newHome.getId())) {
            next.remove(oldHome.getId());
        }
        next.put(newHome.getId(), newHome);
        if (requested != null) {
            Set<UUID> wanted = new LinkedHashSet<>();
            requested.stream().filter(Objects::nonNull).forEach(wanted::add);
            wanted.add(newHome.getId());
            if (!wanted.equals(next.keySet())) {
                if (!mayMoveTenants(caller)) {
                    throw ApiException.forbidden("Changing the tenants of a user requires " + MOVE_PERMISSION_VIEW
                            + " and " + MOVE_PERMISSION_EDIT);
                }
                next = resolveWanted(wanted, current, newHome);
            }
        }
        List<Tenant> added = next.values().stream().filter(t -> !current.containsKey(t.getId())).toList();
        Set<UUID> kept = next.keySet();
        List<Tenant> removed = current.values().stream().filter(t -> !kept.contains(t.getId())).toList();
        return new TenantPlan(List.copyOf(next.values()), added, removed);
    }

    private Map<UUID, Tenant> resolveWanted(Set<UUID> wanted, Map<UUID, Tenant> current, Tenant newHome) {
        List<UUID> missing = wanted.stream()
                .filter(id -> !current.containsKey(id) && !id.equals(newHome.getId()))
                .toList();
        Map<UUID, Tenant> found = new HashMap<>();
        if (!missing.isEmpty()) {
            tenants.findAllById(missing).forEach(t -> found.put(t.getId(), t));
            if (found.size() != missing.size()) {
                throw ApiException.badRequest("Unknown tenant");
            }
            TenantHierarchy tree = tenantAccess.hierarchy();
            for (Tenant tenant : found.values()) {
                if (!tree.isEffectivelyActive(tenant.getId())) {
                    throw ApiException.badRequest("Tenant is not active: " + tenant.getKey());
                }
            }
        }
        Map<UUID, Tenant> next = new LinkedHashMap<>();
        for (UUID id : wanted) {
            next.put(id, current.containsKey(id) ? current.get(id) : id.equals(newHome.getId()) ? newHome : found.get(id));
        }
        return next;
    }

    /**
     * Stores the planned tenants. Removing a tenant revokes every session of the user (a home move already did), so no
     * refresh token keeps acting in a tenant the user lost; already-issued access tokens expire on their own TTL and
     * {@code GET /me} refuses them at once.
     */
    private void applyTenantPlan(OlympusPrincipal caller, AppUser user, TenantPlan plan, boolean moved) {
        user.getAuthorizedTenants().clear();
        user.getAuthorizedTenants().addAll(plan.next());
        if (plan.added().isEmpty() && plan.removed().isEmpty()) {
            return;
        }
        if (!moved && !plan.removed().isEmpty()) {
            refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        }
        audit.record(SERVICE, "User", user.getId(), "TENANT_ACCESS", "username=" + user.getUsername()
                + ", added=" + keys(plan.added()) + ", removed=" + keys(plan.removed()) + ", by=" + caller.username());
    }

    private static String keys(Collection<Tenant> list) {
        return list.stream().map(Tenant::getKey).sorted().toList().toString();
    }

    /**
     * Moves {@code user}'s home tenant when {@code requestedTenantId} is a different active tenant.
     * Omitted or unchanged ids do nothing. Groups, direct permissions and the account itself are left as they are.
     * Callers without {@code TENANT_LIST} and {@code TENANT_EDIT} get 403 (root bypasses).
     */
    public void moveHomeTenant(OlympusPrincipal caller, AppUser user, UUID requestedTenantId) {
        Tenant destination = resolveMoveTarget(caller, user, requestedTenantId);
        if (destination != null) {
            moveToTenant(caller, user, destination);
        }
    }

    /** Whether the caller can list AND edit tenants (root always can). Gate of the tenant move. */
    public static boolean mayMoveTenants(OlympusPrincipal caller) {
        return caller.has(MOVE_PERMISSION_VIEW) && caller.has(MOVE_PERMISSION_EDIT);
    }

    /**
     * Validates a requested tenant move before anything is changed. Returns the destination tenant, or
     * {@code null} when no move was requested (omitted or same tenant).
     */
    private Tenant resolveMoveTarget(OlympusPrincipal caller, AppUser user, UUID requestedTenantId) {
        UUID current = user.getTenant() == null ? null : user.getTenant().getId();
        if (requestedTenantId == null || requestedTenantId.equals(current)) {
            return null;
        }
        if (!mayMoveTenants(caller)) {
            throw ApiException.forbidden("Moving a user to another tenant requires " + MOVE_PERMISSION_VIEW + " and " + MOVE_PERMISSION_EDIT);
        }
        Tenant target = tenants.findById(requestedTenantId).orElseThrow(() -> ApiException.notFound("Tenant"));
        if (!tenantAccess.hierarchy().isEffectivelyActive(target.getId())) {
            throw ApiException.badRequest("Tenant is not active");
        }
        return target;
    }

    /**
     * Groups and direct permissions are platform-wide (not tenant-scoped) so they are kept. The old home leaves the
     * authorized tenants and the new one joins them. Every session of the user is revoked, so no refresh token keeps
     * acting in the old tenant (access tokens expire on their own TTL).
     */
    private void moveToTenant(OlympusPrincipal caller, AppUser user, Tenant target) {
        Tenant previous = user.getTenant();
        String from = previous == null ? "?" : previous.getKey();
        if (previous != null) {
            user.getAuthorizedTenants().removeIf(t -> t.getId().equals(previous.getId()));
        }
        if (user.getAuthorizedTenants().stream().noneMatch(t -> t.getId().equals(target.getId()))) {
            user.getAuthorizedTenants().add(target);
        }
        user.setTenant(target);
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        audit.record(SERVICE, "User", user.getId(), "MOVE_TENANT",
                "username=" + user.getUsername() + ", from=" + from + ", to=" + target.getKey() + ", by=" + caller.username());
    }

    @Transactional
    public void changePassword(UUID id, String newPassword) {
        OlympusPrincipal caller = CurrentUser.get();
        AppUser user = requireVisible(id);
        if (user.isSystemUser() && !caller.root() && !caller.userId().equals(user.getId())) {
            throw ApiException.forbidden("rootuser password can only be changed by root");
        }
        PasswordPolicy.check(newPassword);
        user.setPasswordHash(encoder.encode(newPassword));
        user.setUpdatedBy(caller.username());
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        audit.record(SERVICE, "User", user.getId(), "PASSWORD_CHANGE", "password changed");
    }

    @Transactional
    public UserResponse lock(UUID id) {
        AppUser user = requireVisible(id);
        if (user.isSystemUser()) {
            throw ApiException.forbidden("rootuser cannot be locked");
        }
        user.setStatus(RecordStatus.LOCKED);
        user.setUpdatedBy(CurrentUser.get().username());
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        audit.record(SERVICE, "User", user.getId(), "LOCK", "username=" + user.getUsername());
        return toResponse(user);
    }

    @Transactional
    public UserResponse unlock(UUID id) {
        AppUser user = requireVisible(id);
        user.setStatus(RecordStatus.ACTIVE);
        user.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "User", user.getId(), "UNLOCK", "username=" + user.getUsername());
        return toResponse(user);
    }

    @Transactional
    public void delete(UUID id) {
        AppUser user = requireVisible(id);
        if (user.isSystemUser()) {
            throw ApiException.forbidden("rootuser cannot be deleted");
        }
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        audit.record(SERVICE, "User", user.getId(), "DELETE", "username=" + user.getUsername());
        users.delete(user);
    }

    private AppUser requireVisible(UUID id) {
        AppUser user = users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
        OlympusPrincipal caller = CurrentUser.get();
        if (!caller.has(CorePermission.USER_VIEW_ALL_DATA.name())
                && (user.getTenant() == null || !user.getTenant().getId().equals(caller.tenantId()))) {
            throw ApiException.notFound("User");
        }
        return user;
    }

    private void assertMayEdit(OlympusPrincipal caller, AppUser user) {
        if (user.isSystemUser() && !caller.root() && !caller.userId().equals(user.getId())) {
            throw ApiException.forbidden("rootuser can only be edited by root");
        }
    }

    private Tenant resolveCreateTenant(OlympusPrincipal caller, UUID tenantId) {
        if (tenantId == null || tenantId.equals(caller.tenantId())) {
            return tenants.findById(caller.tenantId()).orElseThrow(() -> ApiException.notFound("Tenant"));
        }
        if (!caller.has(CorePermission.USER_VIEW_ALL_DATA.name())) {
            throw ApiException.forbidden("Cannot create users in another tenant");
        }
        return tenants.findById(tenantId).orElseThrow(() -> ApiException.notFound("Tenant"));
    }

    private List<PermissionGroup> resolveGroups(List<UUID> ids) {
        List<UUID> wanted = ids == null ? List.of() : ids.stream().filter(Objects::nonNull).distinct().toList();
        if (wanted.isEmpty()) {
            return List.of();
        }
        List<PermissionGroup> found = groups.findByIdIn(wanted);
        if (found.size() != wanted.size()) {
            throw ApiException.badRequest("Unknown group");
        }
        return found;
    }

    private static boolean groupsChanged(AppUser user, List<PermissionGroup> membership) {
        Set<UUID> current = new HashSet<>();
        for (PermissionGroup group : user.getGroups()) {
            current.add(group.getId());
        }
        Set<UUID> next = new HashSet<>();
        for (PermissionGroup group : membership) {
            next.add(group.getId());
        }
        return !current.equals(next);
    }

    private static void replaceGroups(AppUser user, List<PermissionGroup> membership) {
        user.getGroups().clear();
        user.getGroups().addAll(membership);
    }

    private static void replacePermissions(AppUser user, List<String> direct) {
        user.getPermissions().clear();
        user.getPermissions().addAll(direct);
    }

    private static String checkedLocale(String locale) {
        String value = Texts.locale(locale);
        if (value.length() > 16) {
            throw ApiException.badRequest("Locale is too long");
        }
        return value;
    }

    private UserResponse toResponse(AppUser user) {
        return Views.user(user, permissions.resolve(user));
    }
}
