package net.bombonato.olympus.sdk.security;

/** Custom claims of the access tokens issued by auth-service (contract shared with the platform). */
public final class OlympusClaims {
    public static final String USERNAME = "username";
    public static final String NAME = "name";
    public static final String EMAIL = "email";
    public static final String TENANT = "tenant";
    public static final String TENANT_ID = "tid";
    public static final String ROOT = "root";
    public static final String PERMISSIONS = "perms";
    public static final String GROUPS = "groups";
    public static final String LOCALE = "locale";
    public static final String AUDIENCE = "olympus";
    /** Service tokens only (platform → module calls such as backup): calling service and granted scope. */
    public static final String SERVICE = "svc";
    public static final String SCOPE = "scope";

    private OlympusClaims() {
    }
}
