package net.bombonato.olympus.sdk.platform;

/** auth-service could not be reached or answered unexpectedly; rendered as {@code 503}. */
public class PlatformUnavailableException extends RuntimeException {

    public PlatformUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public PlatformUnavailableException(String message) {
        super(message);
    }
}
