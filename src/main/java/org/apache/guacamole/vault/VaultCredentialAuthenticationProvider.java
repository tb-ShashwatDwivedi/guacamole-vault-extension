package org.apache.guacamole.vault;

import com.google.inject.Guice;
import com.google.inject.Injector;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.auth.AbstractAuthenticationProvider;
import org.apache.guacamole.net.auth.AuthenticatedUser;
import org.apache.guacamole.net.auth.Credentials;
import org.apache.guacamole.net.auth.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authentication provider that intercepts connection parameters and substitutes
 * ${tbpam_username} and ${tbpam_password} tokens with credentials
 * fetched from a Vault credential broker.
 */
public class VaultCredentialAuthenticationProvider extends AbstractAuthenticationProvider {

    private static final Logger logger = LoggerFactory.getLogger(VaultCredentialAuthenticationProvider.class);

    private final Injector injector;

    public VaultCredentialAuthenticationProvider() {
        // Initialize Guice injector for dependency injection
        this.injector = Guice.createInjector(new VaultCredentialModule());
        logger.info("Vault Credential Extension initialized");
    }

    @Override
    public String getIdentifier() {
        return "vault-creds";
    }

    @Override
    public UserContext decorate(UserContext context,
                                AuthenticatedUser authenticatedUser,
                                Credentials credentials) throws GuacamoleException {
        
        // Wrap the user context to intercept connection parameter retrieval
        VaultCredentialService vaultService = injector.getInstance(VaultCredentialService.class);
        ConnectionParameterTokenService tokenService = injector.getInstance(ConnectionParameterTokenService.class);
        
        // Use V2 implementation which extends TokenInjectingUserContext
        // This allows all tokens (vault + recording + system) to work correctly
        return new VaultCredentialUserContextV2(context, vaultService, tokenService);
    }

    @Override
    public UserContext getUserContext(AuthenticatedUser authenticatedUser) throws GuacamoleException {
        // We only decorate existing contexts, not create new ones
        return null;
    }

    @Override
    public AuthenticatedUser authenticateUser(Credentials credentials) throws GuacamoleException {
        // We don't authenticate users, just decorate connections
        return null;
    }
}
