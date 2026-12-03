package net.bombonato.olympus.auth.sso;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.auth.config.SsoProperties;
import net.bombonato.olympus.auth.domain.SsoProvider;

/**
 * Local-development mock IdP (docker/mock-oidc): tokens carrying {@link SsoClaims#MOCK_CLAIM} are accepted ONLY with
 * {@code olympus.auth.sso.allow-insecure-issuer=true} (the same switch that lets an {@code http://} mock issuer be
 * registered, always {@code false} in production), and every successful mock login is announced in the log in a block
 * that cannot be missed.
 */
@Component
public class SsoMockSupport {

    private static final Logger log = LoggerFactory.getLogger(SsoMockSupport.class);
    private static final String BAR = "#".repeat(78);

    private final SsoProperties props;

    public SsoMockSupport(SsoProperties props) {
        this.props = props;
    }

    /** Refuses a mock token when the development switch is off (defence in depth: a mock must never log anyone in). */
    public void requireAllowed(SsoProvider provider, SsoClaims claims) {
        if (claims.isMock() && !props.isAllowInsecureIssuer()) {
            log.error("SSO MOCK token REFUSED for provider '{}': mock tokens are only accepted in local development "
                    + "(olympus.auth.sso.allow-insecure-issuer=false)", clean(provider.getKey()));
            throw new SsoFlowException(SsoError.NOT_ALLOWED);
        }
    }

    /** Highlighted log block after a mock login was granted. */
    public void announce(SsoProvider provider, SsoClaims claims) {
        if (!claims.isMock()) {
            return;
        }
        log.warn("\n{}\n#  SSO MOCK  >>>  USUARIO AUTENTICADO VIA SSO MOCK (DESENVOLVIMENTO LOCAL)\n#  Usuario: {}\n"
                + "#  Provedor Olympus: {}   |   IdP simulado: {}\n#  Isto NAO e uma autenticacao real.\n{}",
                BAR, clean(claims.email()), clean(provider.getKey()), clean(claims.mockIdp()), BAR);
    }

    /** Values come from a token: strip control characters so they cannot forge extra log lines. */
    private static String clean(String value) {
        return value == null ? "-" : value.replaceAll("\\p{Cntrl}", " ");
    }
}
