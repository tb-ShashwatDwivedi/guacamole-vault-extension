package org.apache.guacamole.vault;

import com.google.inject.AbstractModule;
import com.google.inject.Scopes;

/**
 * Guice module for dependency injection of Vault credential services.
 */
public class VaultCredentialModule extends AbstractModule {

    @Override
    protected void configure() {
        bind(VaultCredentialService.class).in(Scopes.SINGLETON);
        bind(ConnectionParameterTokenService.class).in(Scopes.SINGLETON);
        bind(NotificationEventRepository.class).in(Scopes.SINGLETON);
    }
}
