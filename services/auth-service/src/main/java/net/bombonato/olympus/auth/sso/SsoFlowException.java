package net.bombonato.olympus.auth.sso;

/** Ends an SSO browser flow: the controller redirects to the login page with {@link SsoError#code()}. */
public class SsoFlowException extends RuntimeException {

    private final SsoError error;

    public SsoFlowException(SsoError error) {
        super("SSO failed: " + error.code());
        this.error = error;
    }

    public SsoError error() {
        return error;
    }
}
