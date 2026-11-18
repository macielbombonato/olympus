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

    AUDIT_LIST("audit", "Browse the audit trail"),
    CUSTOM_FIELD_MANAGE("users", "Manage custom user fields"),
    FILE_UPLOAD("files", "Upload and delete files"),
    BRANDING_MANAGE("platform", "Change the application name and colour palette");

    private final String category;
    private final String description;

    CorePermission(String category, String description) {
        this.category = category;
        this.description = description;
    }

    public String category() {
        return category;
    }

    public String description() {
        return description;
    }
}
