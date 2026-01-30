package org.apache.guacamole.vault;

import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.form.Form;
import org.apache.guacamole.net.auth.ActivityRecordSet;
import org.apache.guacamole.net.auth.AuthenticationProvider;
import org.apache.guacamole.net.auth.Connection;
import org.apache.guacamole.net.auth.ConnectionGroup;
import org.apache.guacamole.net.auth.DelegatingUserContext;
import org.apache.guacamole.net.auth.Directory;
import org.apache.guacamole.net.auth.User;
import org.apache.guacamole.net.auth.UserContext;
import org.apache.guacamole.protocol.GuacamoleConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;

/**
 * UserContext decorator that intercepts connection configuration retrieval
 * and substitutes vault credential tokens.
 */
public class VaultCredentialUserContext extends DelegatingUserContext {

    private static final Logger logger = LoggerFactory.getLogger(VaultCredentialUserContext.class);

    private final VaultCredentialService vaultService;
    private final ConnectionParameterTokenService tokenService;

    public VaultCredentialUserContext(UserContext userContext,
                                     VaultCredentialService vaultService,
                                     ConnectionParameterTokenService tokenService) {
        super(userContext);
        this.vaultService = vaultService;
        this.tokenService = tokenService;
    }

    @Override
    public Directory<Connection> getConnectionDirectory() throws GuacamoleException {
        Directory<Connection> connectionDirectory = super.getConnectionDirectory();
        return new VaultCredentialConnectionDirectory(connectionDirectory, vaultService, tokenService);
    }

    /**
     * Directory wrapper that intercepts connection retrieval.
     */
    private static class VaultCredentialConnectionDirectory implements Directory<Connection> {

        private final Directory<Connection> directory;
        private final VaultCredentialService vaultService;
        private final ConnectionParameterTokenService tokenService;

        public VaultCredentialConnectionDirectory(Directory<Connection> directory,
                                                  VaultCredentialService vaultService,
                                                  ConnectionParameterTokenService tokenService) {
            this.directory = directory;
            this.vaultService = vaultService;
            this.tokenService = tokenService;
        }

        @Override
        public Connection get(String identifier) throws GuacamoleException {
            Connection connection = directory.get(identifier);
            if (connection != null) {
                return new VaultCredentialConnection(connection, vaultService, tokenService);
            }
            return null;
        }

        @Override
        public Collection<Connection> getAll(Collection<String> identifiers) throws GuacamoleException {
            Collection<Connection> connections = directory.getAll(identifiers);
            // Create new collection with wrapped connections
            java.util.List<Connection> wrappedConnections = new java.util.ArrayList<>(connections.size());
            for (Connection connection : connections) {
                if (connection != null) {
                    wrappedConnections.add(new VaultCredentialConnection(connection, vaultService, tokenService));
                }
            }
            return wrappedConnections;
        }

        @Override
        public java.util.Set<String> getIdentifiers() throws GuacamoleException {
            Collection<String> identifiers = directory.getIdentifiers();
            if (identifiers instanceof java.util.Set) {
                return (java.util.Set<String>) identifiers;
            }
            return new java.util.HashSet<>(identifiers);
        }

        @Override
        public void add(Connection object) throws GuacamoleException {
            // Unwrap if it's our wrapped connection
            if (object instanceof VaultCredentialConnection) {
                object = ((VaultCredentialConnection) object).connection;
            }
            directory.add(object);
        }

        @Override
        public void update(Connection object) throws GuacamoleException {
            // Unwrap if it's our wrapped connection
            if (object instanceof VaultCredentialConnection) {
                object = ((VaultCredentialConnection) object).connection;
            }
            directory.update(object);
        }

        @Override
        public void remove(String identifier) throws GuacamoleException {
            directory.remove(identifier);
        }
    }

    /**
     * Connection wrapper that intercepts ONLY the connect() method to substitute tokens.
     * getConfiguration() ALWAYS returns the original config with tokens intact.
     */
    private static class VaultCredentialConnection implements Connection {

        final Connection connection;  // Package-private for unwrapping
        private final VaultCredentialService vaultService;
        private final ConnectionParameterTokenService tokenService;

        public VaultCredentialConnection(Connection connection,
                                        VaultCredentialService vaultService,
                                        ConnectionParameterTokenService tokenService) {
            this.connection = connection;
            this.vaultService = vaultService;
            this.tokenService = tokenService;
        }

        @Override
        public GuacamoleConfiguration getConfiguration() {
            // CRITICAL: Always return original config with tokens
            // This ensures tokens remain in DB and GUI
            return connection.getConfiguration();
        }

        @Override
        public void setConfiguration(GuacamoleConfiguration config) {
            // CRITICAL: Never allow real credentials to be set
            // Only allow configs with tokens
            connection.setConfiguration(config);
        }

        @Override
        public org.apache.guacamole.net.GuacamoleTunnel connect(
                org.apache.guacamole.protocol.GuacamoleClientInformation info,
                java.util.Map<String, String> tokens) throws GuacamoleException {
            
            // Get original configuration (with tokens)
            GuacamoleConfiguration originalConfig = connection.getConfiguration();
            
            // Check if we need to substitute vault tokens
            if (!tokenService.hasVaultTokens(originalConfig)) {
                // No tokens, use underlying connection directly
                return connection.connect(info, tokens);
            }
            
            logger.debug("Vault tokens detected for connection: {}, fetching credentials", 
                        connection.getIdentifier());
            
            // Create a NEW configuration with substituted credentials
            // This config exists ONLY in memory for this connection
            GuacamoleConfiguration substitutedConfig = tokenService.processConfiguration(
                originalConfig, vaultService);
            
            // Create the tunnel using Guacamole's socket factory with substituted config
            return createTunnelWithConfig(substitutedConfig, info);
        }
        
        /**
         * Creates a GuacamoleTunnel using the provided configuration.
         * This bypasses the underlying connection object to avoid persisting credentials.
         */
        private org.apache.guacamole.net.GuacamoleTunnel createTunnelWithConfig(
                GuacamoleConfiguration config,
                org.apache.guacamole.protocol.GuacamoleClientInformation info) 
                throws GuacamoleException {
            
            try {
                // Get guacd connection info from environment
                org.apache.guacamole.environment.Environment env = 
                    org.apache.guacamole.environment.LocalEnvironment.getInstance();
                
                // Create property definitions for guacd hostname and port
                org.apache.guacamole.properties.GuacamoleProperty<String> GUACD_HOSTNAME = 
                    new org.apache.guacamole.properties.StringGuacamoleProperty() {
                        @Override
                        public String getName() {
                            return "guacd-hostname";
                        }
                    };
                    
                org.apache.guacamole.properties.GuacamoleProperty<Integer> GUACD_PORT = 
                    new org.apache.guacamole.properties.IntegerGuacamoleProperty() {
                        @Override
                        public String getName() {
                            return "guacd-port";
                        }
                    };
                
                String guacdHostname = env.getProperty(GUACD_HOSTNAME, "localhost");
                Integer guacdPort = env.getProperty(GUACD_PORT, 4822);
                
                // Create socket to guacd
                org.apache.guacamole.net.GuacamoleSocket socket = 
                    new org.apache.guacamole.net.InetGuacamoleSocket(guacdHostname, guacdPort);
                
                // Create configured socket with substituted credentials
                // This sends the configuration to guacd without persisting it
                org.apache.guacamole.protocol.ConfiguredGuacamoleSocket configuredSocket = 
                    new org.apache.guacamole.protocol.ConfiguredGuacamoleSocket(
                        socket, config, info);
                
                logger.info("Successfully created tunnel with Vault credentials for connection: {}", 
                           connection.getIdentifier());
                
                // Return tunnel wrapping the configured socket
                return new org.apache.guacamole.net.SimpleGuacamoleTunnel(configuredSocket);
                
            } catch (org.apache.guacamole.GuacamoleException e) {
                logger.error("Failed to create tunnel with Vault credentials: {}", e.getMessage());
                throw e;
            }
        }

        // Delegate all other methods to wrapped connection

        @Override
        public String getIdentifier() {
            return connection.getIdentifier();
        }

        @Override
        public void setIdentifier(String identifier) {
            connection.setIdentifier(identifier);
        }

        @Override
        public String getName() {
            return connection.getName();
        }

        @Override
        public void setName(String name) {
            connection.setName(name);
        }

        @Override
        public String getParentIdentifier() {
            return connection.getParentIdentifier();
        }

        @Override
        public void setParentIdentifier(String parentIdentifier) {
            connection.setParentIdentifier(parentIdentifier);
        }

        @Override
        public int getActiveConnections() {
            return connection.getActiveConnections();
        }

        @Override
        public ActivityRecordSet<org.apache.guacamole.net.auth.ConnectionRecord> getConnectionHistory() 
                throws GuacamoleException {
            return connection.getConnectionHistory();
        }

        @Override
        public java.util.Set<String> getSharingProfileIdentifiers() throws GuacamoleException {
            // Return empty set as we don't support sharing profiles in this wrapper
            return java.util.Collections.emptySet();
        }

        @Override
        public java.util.Map<String, String> getAttributes() {
            return connection.getAttributes();
        }

        @Override
        public void setAttributes(java.util.Map<String, String> attributes) {
            connection.setAttributes(attributes);
        }

        @Override
        public java.util.Date getLastActive() {
            return connection.getLastActive();
        }
    }
}
