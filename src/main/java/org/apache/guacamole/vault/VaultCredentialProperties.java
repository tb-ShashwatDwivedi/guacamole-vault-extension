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

    /**
     * Whether to verify the broker HTTPS certificate. Set to false only for
     * development or when using self-signed certificates without a truststore.
     */
    public static final BooleanGuacamoleProperty VAULT_BROKER_SSL_VERIFY =
        new BooleanGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-ssl-verify";
            }
        };

    /**
     * Base URL for the rotation API (e.g. http://192.168.0.183:8000).
     * The extension calls /linux-rotate?ip=&lt;ip&gt; on connection close.
     */
    public static final StringGuacamoleProperty VAULT_BROKER_ROTATE_URL = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-rotate-url";
            }
        };

    /**
     * Base URL for the break-glass API (e.g. http://192.168.0.183:8000).
     * Called when credential fetch fails.
     */
    public static final StringGuacamoleProperty VAULT_BROKER_BREAK_GLASS_URL = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-broker-break-glass-url";
            }
        };

    /**
     * Database URL for notification_events logging (same format as sftp-log-db-url).
     */
    public static final StringGuacamoleProperty VAULT_NOTIFICATION_DB_URL = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-notification-db-url";
            }
        };

    /**
     * Database username for notification_events.
     */
    public static final StringGuacamoleProperty VAULT_NOTIFICATION_DB_USERNAME = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-notification-db-username";
            }
        };

    /**
     * Database password for notification_events.
     */
    public static final StringGuacamoleProperty VAULT_NOTIFICATION_DB_PASSWORD = 
        new StringGuacamoleProperty() {
            @Override
            public String getName() {
                return "vault-notification-db-password";
            }
        };
}
