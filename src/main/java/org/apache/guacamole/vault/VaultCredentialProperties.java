package org.apache.guacamole.vault;

import org.apache.guacamole.properties.BooleanGuacamoleProperty;
import org.apache.guacamole.properties.IntegerGuacamoleProperty;
import org.apache.guacamole.properties.StringGuacamoleProperty;

/**
 * Properties for configuring the Vault credential extension.
 */
public class VaultCredentialProperties {

    /**
     * The URL of the credential broker API.
     */
    public static final StringGuacamoleProperty VAULT_BROKER_URL = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-url";
            }
        };

    /**
     * The API key for authenticating with the credential broker.
     */
    public static final StringGuacamoleProperty VAULT_BROKER_API_KEY = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-api-key";
            }
        };

    /**
     * Connection timeout in milliseconds.
     */
    public static final IntegerGuacamoleProperty VAULT_BROKER_CONNECTION_TIMEOUT = 
        new IntegerGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-connection-timeout";
            }
        };

    /**
     * Read timeout in milliseconds.
     */
    public static final IntegerGuacamoleProperty VAULT_BROKER_READ_TIMEOUT = 
        new IntegerGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-read-timeout";
            }
        };

    /**
     * Whether credential caching is enabled.
     */
    public static final BooleanGuacamoleProperty VAULT_BROKER_CACHE_ENABLED = 
        new BooleanGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-cache-enabled";
            }
        };
}
