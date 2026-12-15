package net.bombonato.olympus.common.security;

/**
 * Permissions owned by the core platform. Module permissions are plain strings declared in each
 * module manifest and must be prefixed with the module key (e.g. {@code EXAMPLE_TASK_READ}).
 */
public enum CorePermission {
    USER_LIST("users", "List users"),
    USER_VIEW("users", "View user details"),
    USER_CREATE("users", "Create users"),
    USER_EDIT("users", "Edit users, their groups and direct permissions"),
    USER_REMOVE("users", "Delete users"),
    USER_LOCK("users", "Lock and unlock users"),
    USER_VIEW_ALL_DATA("users", "See users of every tenant"),

    GROUP_LIST("groups", "List permission groups"),
    GROUP_CREATE("groups", "Create permission groups"),
    GROUP_EDIT("groups", "Edit permission groups and their permissions"),
    GROUP_REMOVE("groups", "Delete permission groups"),

    TENANT_LIST("tenants", "List tenants"),
    TENANT_CREATE("tenants", "Create tenants"),
    TENANT_EDIT("tenants", "Edit tenants"),
    TENANT_REMOVE("tenants", "Delete tenants"),
    TENANT_MANAGER("tenants", "Switch the active tenant"),

    MODULE_LIST("modules", "List registered modules"),
    MODULE_MANAGE("modules", "Register, configure, enable and disable modules"),
    MODULE_DEPLOY("modules", "Install, update, start, stop and uninstall hosted modules from source", true),

    AUDIT_LIST("audit", "Browse the audit trail"),
    CUSTOM_FIELD_MANAGE("users", "Manage custom user fields"),
    FILE_UPLOAD("files", "Upload and delete files"),

    SSO_MANAGE("sso", "Configure SSO providers of the tenants the operator may access"),
    SSO_GLOBAL_MANAGE("sso", "Configure global SSO providers (valid for every tenant)", true),

    BACKUP_EXPORT("backup", "Generate, list, download and delete full platform backups (every tenant)", true),
    BACKUP_IMPORT("backup", "Validate and restore full platform backups (replaces all data of every tenant)", true);

    private final String category;
    private final String description;
    private final boolean platformLevel;

    CorePermission(String category, String description) {
        this(category, description, false);
    }

    CorePermission(String category, String description, boolean platformLevel) {
        this.category = category;
        this.description = description;
        this.platformLevel = platformLevel;
    }

    public String category() {
        return category;
    }

    public String description() {
        return description;
    }

    /** Cross-tenant, platform-wide power: never granted automatically (only root or an explicit grant). */
    public boolean platformLevel() {
        return platformLevel;
    }
}
