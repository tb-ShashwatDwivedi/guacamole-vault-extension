package org.apache.guacamole.vault;

import com.google.inject.Guice;
import com.google.inject.Injector;

/**
 * Shared holder for Vault extension services.
 * Used by the tunnel close listener (which is instantiated via reflection
 * without Guice) to obtain VaultCredentialService and NotificationEventRepository.
 */
public final class VaultServiceHolder {

    private static volatile Injector injector;

    private VaultServiceHolder() {}

    private static Injector getInjector() {
        if (injector == null) {
            synchronized (VaultServiceHolder.class) {
                if (injector == null) {
                    injector = Guice.createInjector(new VaultCredentialModule());
                }
            }
        }
        return injector;
    }

    public static VaultCredentialService getVaultCredentialService() {
        return getInjector().getInstance(VaultCredentialService.class);
    }

    public static NotificationEventRepository getNotificationEventRepository() {
        return getInjector().getInstance(NotificationEventRepository.class);
    }
}
