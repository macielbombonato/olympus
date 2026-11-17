package net.bombonato.olympus.core.config;

/** Refuses to boot the prod profile with the development secrets. */
public final class ProdSecretRules {

    public static final String DEV_INTERNAL_KEY = "dev-internal-key-change-me";
    public static final String DEV_DB_PASSWORD = "olympus";

    private ProdSecretRules() {
    }

    public static void assertProdSecrets(String internalKey, String dbPassword) {
        if (internalKey == null || internalKey.isBlank() || DEV_INTERNAL_KEY.equals(internalKey)) {
            throw new IllegalStateException("Refusing to start: OLYMPUS_INTERNAL_KEY is missing or still the development default");
        }
        if (dbPassword == null || dbPassword.isBlank() || DEV_DB_PASSWORD.equals(dbPassword)) {
            throw new IllegalStateException("Refusing to start: DB_PASSWORD is missing or still the development default");
        }
    }
}
