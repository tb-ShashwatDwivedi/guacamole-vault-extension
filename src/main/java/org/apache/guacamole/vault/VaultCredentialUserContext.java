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
import org.apache.guacamole.token.TokenFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.HashMap;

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

    @Override
    public ConnectionGroup getRootConnectionGroup() throws GuacamoleException {
        ConnectionGroup rootGroup = super.getRootConnectionGroup();
        if (rootGroup == null) {
            return null;
        }
        logger.debug("Wrapping root connection group for Vault credential substitution");
        return new VaultCredentialConnectionGroup(rootGroup, vaultService, tokenService);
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
     * ConnectionGroup wrapper that ensures all child connections and groups
     * are wrapped with Vault credential substitution via wrapped directories.
     * This is critical for non-admin users who access connections via the group hierarchy.
     */
    private static class VaultCredentialConnectionGroup implements ConnectionGroup {
        
        private final ConnectionGroup connectionGroup;
        private final VaultCredentialService vaultService;
        private final ConnectionParameterTokenService tokenService;
        
        public VaultCredentialConnectionGroup(ConnectionGroup connectionGroup,
                                             VaultCredentialService vaultService,
                                             ConnectionParameterTokenService tokenService) {
            this.connectionGroup = connectionGroup;
            this.vaultService = vaultService;
            this.tokenService = tokenService;
        }
        
        @Override
        public String getIdentifier() {
            return connectionGroup.getIdentifier();
        }
        
        @Override
        public void setIdentifier(String identifier) {
            connectionGroup.setIdentifier(identifier);
        }
        
        @Override
        public String getName() {
            return connectionGroup.getName();
        }
        
        @Override
        public void setName(String name) {
            connectionGroup.setName(name);
        }
        
        @Override
        public String getParentIdentifier() {
            return connectionGroup.getParentIdentifier();
        }
        
        @Override
        public void setParentIdentifier(String parentIdentifier) {
            connectionGroup.setParentIdentifier(parentIdentifier);
        }
        
        @Override
        public void setType(Type type) {
            connectionGroup.setType(type);
        }
        
        @Override
        public Type getType() {
            return connectionGroup.getType();
        }
        
        @Override
        public int getActiveConnections() {
            return connectionGroup.getActiveConnections();
        }
        
        @Override
        public java.util.Set<String> getConnectionIdentifiers() throws GuacamoleException {
            return connectionGroup.getConnectionIdentifiers();
        }
        
        @Override
        public java.util.Set<String> getConnectionGroupIdentifiers() throws GuacamoleException {
            return connectionGroup.getConnectionGroupIdentifiers();
        }
        
        @Override
        public java.util.Map<String, String> getAttributes() {
            return connectionGroup.getAttributes();
        }
        
        @Override
        public void setAttributes(java.util.Map<String, String> attributes) {
            connectionGroup.setAttributes(attributes);
        }
        
        @Override
        public org.apache.guacamole.net.GuacamoleTunnel connect(
                org.apache.guacamole.protocol.GuacamoleClientInformation info,
                java.util.Map<String, String> tokens) throws GuacamoleException {
            // Connection groups themselves are not connectable in Guacamole 1.6
            // This delegates to the underlying group's connect if it supports balancing
            return connectionGroup.connect(info, tokens);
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
        
        /**
         * Cached configuration with parameters. This is captured when the connection
         * is wrapped to preserve the full configuration including tokens before
         * permission filtering occurs.
         */
        private final GuacamoleConfiguration cachedConfig;

        public VaultCredentialConnection(Connection connection,
                                        VaultCredentialService vaultService,
                                        ConnectionParameterTokenService tokenService) {
            this.connection = connection;
            this.vaultService = vaultService;
            this.tokenService = tokenService;
            
            // Cache the full configuration immediately
            // This captures the config before any permission-based filtering
            GuacamoleConfiguration originalConfig = connection.getConfiguration();
            this.cachedConfig = new GuacamoleConfiguration();
            this.cachedConfig.setProtocol(originalConfig.getProtocol());
            this.cachedConfig.setConnectionID(originalConfig.getConnectionID());
            
            // Deep copy parameters to preserve tokens
            java.util.Map<String, String> params = originalConfig.getParameters();
            if (params != null && !params.isEmpty()) {
                for (java.util.Map.Entry<String, String> entry : params.entrySet()) {
                    this.cachedConfig.setParameter(entry.getKey(), entry.getValue());
                }
            }
            
            logger.debug("Cached configuration for connection with protocol: {} and {} parameters",
                    cachedConfig.getProtocol(), 
                    cachedConfig.getParameters() != null ? cachedConfig.getParameters().size() : 0);
        }

        @Override
        public GuacamoleConfiguration getConfiguration() {
            // CRITICAL: Always return cached config with tokens
            // This ensures tokens remain accessible even for non-admin users
            return cachedConfig;
        }

        @Override
        public void setConfiguration(GuacamoleConfiguration config) {
            // Update the underlying connection (for DB persistence)
            connection.setConfiguration(config);
            
            // Also update our cached config to reflect the changes
            cachedConfig.setProtocol(config.getProtocol());
            cachedConfig.setConnectionID(config.getConnectionID());
            
            // Update cached parameters
            cachedConfig.setParameters(new java.util.HashMap<>(config.getParameters()));
            
            logger.debug("Updated cached configuration for connection");
        }

        @Override
        public org.apache.guacamole.net.GuacamoleTunnel connect(
                org.apache.guacamole.protocol.GuacamoleClientInformation info,
                java.util.Map<String, String> tokens) throws GuacamoleException {
            
            // Use cached configuration (which preserves tokens)
            GuacamoleConfiguration originalConfig = cachedConfig;
            
            // ONLY process SSH connections
            String protocol = originalConfig.getProtocol();
            if (!"ssh".equalsIgnoreCase(protocol)) {
                logger.debug("Skipping Vault substitution for non-SSH protocol: {}", protocol);
                return connection.connect(info, tokens);
            }
            
            // Debug: Log configuration parameters
            logger.debug("SSH connection {} parameters from cached config: {}", 
                        connection.getIdentifier(), 
                        originalConfig.getParameters());
            
            // Check if we need to substitute vault tokens
            if (!tokenService.hasVaultTokens(originalConfig)) {
                // No tokens, use underlying connection directly
                logger.debug("No Vault tokens found for SSH connection: {}", connection.getIdentifier());
                return connection.connect(info, tokens);
            }
            
            logger.info("Vault tokens detected for SSH connection: {}, fetching credentials from Vault", 
                        connection.getIdentifier());
            
            // Extract IP from hostname for Vault lookup
            String hostname = originalConfig.getParameter("hostname");
            if (hostname == null || hostname.trim().isEmpty()) {
                logger.warn("No hostname found for connection: {}, cannot fetch Vault credentials", 
                           connection.getIdentifier());
                return connection.connect(info, tokens);
            }
            
            String ipAddress = tokenService.extractIpAddress(hostname);
            if (ipAddress == null) {
                logger.debug("Could not extract IP from hostname: {}, using hostname directly", hostname);
                ipAddress = hostname;
            }
            
            // Fetch credentials from Vault
            VaultCredentialService.VaultCredential credential = vaultService.fetchCredentials(ipAddress);
            
            // CRITICAL FIX: Add vault credentials to tokens map (not substitute directly)
            // This allows Guacamole's TokenFilter to handle ALL token substitution
            // including ${HISTORY_UUID}, ${HISTORY_PATH}, and other tokens
            tokens = new HashMap<>(tokens); // Make modifiable copy
            tokens.put("guacamole_username", credential.getUsername());
            tokens.put("guacamole_password", credential.getPassword());
            
            logger.debug("Added vault credentials to tokens map for connection: {}", connection.getIdentifier());
            
            // Create TokenFilter with ALL tokens (vault + recording + system tokens)
            TokenFilter tokenFilter = new TokenFilter();
            tokenFilter.setTokens(tokens);
            
            // Create new configuration for this connection
            GuacamoleConfiguration substitutedConfig = new GuacamoleConfiguration();
            substitutedConfig.setProtocol(originalConfig.getProtocol());
            substitutedConfig.setConnectionID(originalConfig.getConnectionID());
            
            // Copy all parameters from original config
            java.util.Map<String, String> newParameters = new HashMap<>(originalConfig.getParameters());
            
            // Apply TokenFilter to substitute ALL tokens in parameters
            // This replaces ${guacamole_username}, ${guacamole_password},
            // ${HISTORY_UUID}, ${HISTORY_PATH}, and any other tokens
            tokenFilter.filterValues(newParameters);
            
            substitutedConfig.setParameters(newParameters);
            
            logger.info("Successfully substituted all tokens for connection: {} (vault username: {})", 
                       connection.getIdentifier(), credential.getUsername());
            
            // Create the tunnel using Guacamole's socket factory with fully substituted config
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
