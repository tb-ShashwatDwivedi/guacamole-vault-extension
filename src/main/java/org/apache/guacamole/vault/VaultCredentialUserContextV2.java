package org.apache.guacamole.vault;

import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.auth.Connection;
import org.apache.guacamole.net.auth.ConnectionGroup;
import org.apache.guacamole.net.auth.TokenInjectingUserContext;
import org.apache.guacamole.net.auth.UserContext;
import org.apache.guacamole.protocol.GuacamoleConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * CORRECTED UserContext implementation that extends TokenInjectingUserContext
 * to properly inject vault credentials as tokens, allowing Guacamole's standard
 * token substitution flow to handle ALL tokens including HISTORY_UUID, HISTORY_PATH,
 * and other system/extension tokens.
 * 
 * This implementation follows the same pattern as Apache Guacamole's official
 * vault extensions (KSM, CyberArk).
 * 
 * Key Differences from VaultCredentialUserContext:
 * - Extends TokenInjectingUserContext instead of DelegatingUserContext
 * - Overrides addTokens() instead of wrapping connections
 * - Uses privileged configuration access for non-admin users
 * - Does NOT manually create tunnels
 * - Lets Guacamole's AbstractGuacamoleTunnelService handle token substitution
 * 
 * Benefits:
 * - Works with ALL tokens (vault + recording + system + custom)
 * - Supports non-admin users without caching workarounds
 * - Much simpler (~150 lines vs ~500 lines)
 * - Standard Guacamole pattern
 * - Better maintainability
 */
public class VaultCredentialUserContextV2 extends TokenInjectingUserContext {

    private static final Logger logger = LoggerFactory.getLogger(VaultCredentialUserContextV2.class);

    private final VaultCredentialService vaultService;
    private final ConnectionParameterTokenService tokenService;

    /**
     * Creates a new VaultCredentialUserContext which automatically injects tokens
     * containing vault credentials for connections that use ${tbpam_username}
     * and ${tbpam_password} placeholders.
     *
     * @param userContext
     *     The UserContext to wrap.
     * @param vaultService
     *     Service for fetching credentials from the vault broker.
     * @param tokenService
     *     Service for detecting vault tokens and extracting IP addresses.
     */
    public VaultCredentialUserContextV2(UserContext userContext,
                                       VaultCredentialService vaultService,
                                       ConnectionParameterTokenService tokenService) {
        super(userContext);
        this.vaultService = vaultService;
        this.tokenService = tokenService;
    }

    /**
     * Retrieves the GuacamoleConfiguration of the given Connection with privileged
     * access if possible. This allows the extension to read connection parameters
     * (including token placeholders) even for non-admin users.
     * 
     * The privileged access is ONLY used server-side to determine which vault
     * secrets to fetch. Real credentials are never stored or exposed to users.
     * 
     * Security notes:
     * - Privileged access is server-side only, never sent to browser
     * - Token placeholders like ${tbpam_username} are not sensitive
     * - Real credentials are fetched from Vault dynamically
     * - REST API and GUI still enforce normal permission checks
     *
     * @param connection
     *     The connection to retrieve the configuration from.
     *
     * @return
     *     The GuacamoleConfiguration associated with the given connection,
     *     which may include parameters that would normally be filtered by
     *     permission checks.
     *
     * @throws GuacamoleException
     *     If an error prevents retrieval of the configuration.
     */
    private GuacamoleConfiguration getConnectionConfiguration(Connection connection)
            throws GuacamoleException {

        String identifier = connection.getIdentifier();

        // Attempt to obtain privileged access to parameters
        // (Note: The UserContext returned by getPrivileged() is not guaranteed
        // to actually be privileged - some auth providers may not support it)
        UserContext privilegedContext = getPrivileged();
        if (privilegedContext != null) {
            try {
                Connection privilegedConnection = 
                    privilegedContext.getConnectionDirectory().get(identifier);
                
                if (privilegedConnection != null) {
                    GuacamoleConfiguration config = privilegedConnection.getConfiguration();
                    if (config != null && config.getParameters() != null && !config.getParameters().isEmpty()) {
                        logger.debug("Retrieved connection configuration using privileged access " +
                                   "for connection: {} (protocol: {}, {} parameters)",
                                   identifier, config.getProtocol(), config.getParameters().size());
                        return config;
                    }
                }
            }
            catch (GuacamoleException e) {
                logger.debug("Failed to retrieve privileged connection configuration " +
                           "for connection: {}, falling back to unprivileged access. Error: {}",
                           identifier, e.getMessage());
            }
        }

        // Fall back to unprivileged access if privileged access is not supported
        // or fails. For admin users, this will work fine. For non-admin users,
        // parameters may be filtered by permission checks.
        GuacamoleConfiguration config = connection.getConfiguration();
        logger.debug("Retrieved connection configuration using standard access " +
                   "for connection: {} (protocol: {}, {} parameters)",
                   identifier, 
                   config != null ? config.getProtocol() : "null",
                   config != null && config.getParameters() != null ? config.getParameters().size() : 0);
        
        return config;
    }

    /**
     * Adds vault credential tokens to the given tokens map for the specified
     * connection. This method is called by TokenInjectingUserContext during
     * the connection process, before the connection reaches the JDBC tunnel
     * service.
     * 
     * Flow:
     * 1. Get connection configuration (with privileged access)
     * 2. Check if connection uses vault tokens (${tbpam_username}, ${tbpam_password})
     * 3. If yes, extract IP address from hostname
     * 4. Fetch credentials from vault broker API
     * 5. Add credentials to tokens map
     * 6. Return control to Guacamole's standard flow
     * 
     * The connection then proceeds to AbstractGuacamoleTunnelService which:
     * - Adds HISTORY_UUID and other system tokens
     * - Creates TokenFilter with ALL tokens (vault + system)
     * - Applies TokenFilter to substitute all ${TOKEN} patterns
     * - Creates ConfiguredGuacamoleSocket with fully substituted config
     * 
     * @param connection
     *     The Connection on which connect() has been called.
     *
     * @param tokens
     *     A modifiable Map containing the tokens already supplied to connect().
     *     This method will add vault credential tokens to this map.
     *
     * @throws GuacamoleException
     *     If the connection configuration cannot be retrieved or vault
     *     credentials cannot be fetched.
     */
    @Override
    protected void addTokens(Connection connection, Map<String, String> tokens)
            throws GuacamoleException {

        String name = connection.getName();
        String identifier = connection.getIdentifier();
        
        // Get connection configuration with privileged access if available
        GuacamoleConfiguration config = getConnectionConfiguration(connection);
        
        if (config == null) {
            logger.warn("No configuration available for connection: {} ({}), " +
                       "skipping vault credential injection", identifier, name);
            return;
        }
        
        // Only process SSH connections
        String protocol = config.getProtocol();
        if (!"ssh".equalsIgnoreCase(protocol)) {
            logger.debug("Skipping vault credential injection for non-SSH protocol: {} " +
                       "(connection: {}, {})", protocol, identifier, name);
            return;
        }
        
        // Check if this connection uses vault tokens
        if (!tokenService.hasVaultTokens(config)) {
            logger.debug("No vault tokens found in configuration for connection: {} ({}), " +
                       "skipping vault credential injection", identifier, name);
            return;
        }
        
        logger.info("Vault tokens detected for SSH connection: {} ({}), " +
                   "fetching credentials from vault", identifier, name);
        
        // Extract IP address from hostname parameter for vault lookup
        Map<String, String> parameters = config.getParameters();
        String hostname = parameters.get("hostname");
        
        if (hostname == null || hostname.trim().isEmpty()) {
            logger.warn("No hostname found in configuration for connection: {} ({}), " +
                       "cannot fetch vault credentials", identifier, name);
            return;
        }
        
        // Try to extract IP address, fall back to hostname if not an IP
        String ipAddress = tokenService.extractIpAddress(hostname);
        if (ipAddress == null) {
            logger.debug("Could not extract IP from hostname: '{}', using hostname directly " +
                       "for vault lookup (connection: {}, {})", hostname, identifier, name);
            ipAddress = hostname;
        }
        
        try {
            // Fetch credentials from vault broker
            VaultCredentialService.VaultCredential credential = 
                vaultService.fetchCredentials(ipAddress);
            
            // Add vault credentials to tokens map
            // These will be substituted by Guacamole's TokenFilter along with
            // all other tokens (HISTORY_UUID, HISTORY_PATH, GUAC_USERNAME, etc.)
            tokens.put("tbpam_username", credential.getUsername());
            tokens.put("tbpam_password", credential.getPassword());

            // Track for rotation on tunnel close (same thread will receive TunnelConnectEvent)
            VaultTunnelTrackingService.setPendingVaultIp(ipAddress);
            
            logger.info("Successfully added vault credential tokens for connection: {} ({}) " +
                       "(vault username: {}, target IP: {})",
                       identifier, name, credential.getUsername(), ipAddress);
            
            logger.debug("Token map now contains {} tokens for connection: {} ({})",
                       tokens.size(), identifier, name);
            
        }
        catch (GuacamoleException e) {
            logger.error("Failed to fetch vault credentials for connection: {} ({}) " +
                       "(target IP: {}): {}",
                       identifier, name, ipAddress, e.getMessage(), e);
            throw e;
        }
    }

    /**
     * Connection groups are not supported by this vault extension since they
     * don't have the same connection parameters as individual connections.
     * This method is included for completeness but does nothing.
     *
     * @param connectionGroup
     *     The ConnectionGroup on which connect() has been called.
     *
     * @param tokens
     *     A modifiable Map containing the tokens already supplied to connect().
     *
     * @throws GuacamoleException
     *     If an error occurs.
     */
    @Override
    protected void addTokens(ConnectionGroup connectionGroup, Map<String, String> tokens)
            throws GuacamoleException {
        
        // Vault credential injection is not applicable to connection groups
        // since they don't have hostname/username/password parameters.
        // This is intentionally left empty.
        
        logger.debug("Vault credential injection not applicable for connection group: {} ({})",
                   connectionGroup.getIdentifier(), connectionGroup.getName());
    }
}
