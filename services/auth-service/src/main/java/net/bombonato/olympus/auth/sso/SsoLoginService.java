package net.bombonato.olympus.auth.sso;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.SsoIdentity;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.repo.SsoIdentityRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.common.web.ApiException;

/**
 * Maps a validated IdP identity to an EXISTING Olympus user (never creates one) and opens the session through
 * {@link AuthService#ssoLogin}, i.e. the same status/tenant checks, refresh token, audit and sign-in e-mail as the
 * password login.
 * <ol>
 *   <li>Known {@code (provider, sub)} in {@code sso_identity}: that user, whatever e-mail the IdP sends now.</li>
 *   <li>Otherwise the IdP must assert {@code email_verified=true}; the user with that e-mail is linked (the
 *       {@code sub} is stored only after the session was granted).</li>
 * </ol>
 * Global providers land on the tenant typed on the login page or the user's home tenant; tenant providers always
 * issue the session in their own tenant, so only users who may enter it are accepted.
 */
@Service
public class SsoLoginService {

    private final SsoIdentityRepository identities;
    private final UserRepository users;
    private final AuthService auth;

    public SsoLoginService(SsoIdentityRepository identities, UserRepository users, AuthService auth) {
        this.identities = identities;
        this.users = users;
        this.auth = auth;
    }

    @Transactional
    public TokenResponse complete(SsoProvider provider, SsoClaims claims, String tenantKey, String ip, String userAgent) {
        if (Texts.blank(claims.subject())) {
            throw new SsoFlowException(SsoError.INVALID_REQUEST);
        }
        if (!hostedDomainAllowed(provider, claims)) {
            throw new SsoFlowException(SsoError.NOT_ALLOWED);
        }
        SsoIdentity link = identities.findByProviderIdAndExternalSubject(provider.getId(), claims.subject()).orElse(null);
        AppUser user;
        if (link != null) {
            user = users.findById(link.getUserId()).orElse(null);
        } else {
            String email = Texts.lower(claims.email());
            if (email == null || !claims.emailVerified()) {
                throw new SsoFlowException(SsoError.EMAIL_NOT_VERIFIED);
            }
            user = users.findByEmail(email).orElse(null);
        }
        if (user == null) {
            throw new SsoFlowException(SsoError.NOT_ALLOWED);
        }
        TokenResponse tokens;
        try {
            tokens = provider.isGlobal()
                    ? auth.ssoLogin(user, null, tenantKey, provider.getKey(), ip, userAgent)
                    : auth.ssoLogin(user, provider.getTenantId(), null, provider.getKey(), ip, userAgent);
        } catch (ApiException ex) {
            throw new SsoFlowException(SsoError.NOT_ALLOWED);
        }
        if (link == null) {
            SsoIdentity created = new SsoIdentity();
            created.setProviderId(provider.getId());
            created.setExternalSubject(claims.subject());
            created.setUserId(user.getId());
            identities.save(created);
        }
        return tokens;
    }

    /** {@code allowed_hosted_domain} set: the {@code hd} claim (Google Workspace) must match it. */
    static boolean hostedDomainAllowed(SsoProvider provider, SsoClaims claims) {
        String required = Texts.lower(provider.getAllowedHostedDomain());
        return required == null || required.equals(Texts.lower(claims.hostedDomain()));
    }
}
