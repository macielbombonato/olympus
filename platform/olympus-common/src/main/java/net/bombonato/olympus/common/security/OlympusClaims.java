package net.bombonato.olympus.common.security;

/** Names of the custom JWT claims issued by the auth service. */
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
    /** Present only on service tokens minted for module backup calls; platform services reject such tokens. */
    public static final String SERVICE = "svc";
    public static final String SCOPE = "scope";

    private OlympusClaims() {
    }
}
