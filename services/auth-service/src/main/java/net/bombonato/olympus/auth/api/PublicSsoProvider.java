package net.bombonato.olympus.auth.api;

/** Pre-login view of an enabled provider: nothing but the button label and where it starts. */
public record PublicSsoProvider(String key, String displayName, String startUrl) {
}
