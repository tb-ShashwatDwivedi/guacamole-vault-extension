package org.apache.guacamole.vault;

import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.auth.Connection;
import org.apache.guacamole.net.auth.ConnectionGroup;
import org.apache.guacamole.net.auth.TokenInjectingUserContext;
import org.apache.guacamole.net.auth.UserContext;
import org.apache.guacamole.protocol.GuacamoleConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;

/**
 * Alternative implementation using TokenInjectingUserContext.
 * This is the RECOMMENDED approach as it follows Guacamole's standard pattern.
 * 
 * This implementation:
 * - Extends TokenInjectingUserContext (standard Guacamole pattern)
 * - Adds vault credentials as tokens (not direct substitution)
 * - Lets Guacamole's TokenFilter handle all ${TOKEN} substitution
 * - Automatically works with recording, history, and all other tokens
 * - Much simpler than custom connection wrapper approach
 * 
 * To use this implementation:
 * 1. Rename VaultCredentialUserContext to VaultCredentialUserContextLegacy
 * 2. Rename this class to VaultCredentialUserContext
 * 3. Update VaultCredentialAuthenticationProvider to use this class
 * 4. Rebuild and deploy
 */
public class VaultCredentialUserContextV2 extends TokenInjectingUserContext {

    private static final Logger logger = LoggerFactory.getLogger(VaultCredentialUserContextV2.class);

    private final VaultCredentialService vaultService;
    private final ConnectionParameterTokenService tokenService;

    /**
     * Creates a new VaultCredentialUserContextV2 that wraps the given UserContext,
     * automatically injecting vault credentials as tokens during connection.
     *
     * @param userContext
     *     The UserContext to wrap.
     *
     * @param vaultService
     *     Service for fetching credentials from Vault.
     *
     * @param tokenService
     *     Service for detecting and processing vault tokens.
     */
    public VaultCredentialUserContextV2(UserContext userContext,
                                       VaultCredentialService vaultService,
                                       ConnectionParameterTokenService tokenService) {
        super(userContext);
        this.vaultService = vaultService;
        this.tokenService = tokenService;
        logger.info("VaultCredentialUserContextV2 initialized (using TokenInjectingUserContext pattern)");
    }

    /**
     * Adds vault credential tokens to the tokens map for the given connection.
     * This method is called automatically by TokenInjectingConnection before connect().
     * 
     * The tokens are then substituted by Guacamole's TokenFilter, ensuring all
     * ${TOKEN} patterns in the configuration are properly replaced.
     *
     * @param connection
     *     The Connection on which connect() has been called.
     *
     * @param tokens
     *     A modifiable Map containing the tokens already supplied to connect().
     *     This may include HISTORY_UUID, HISTORY_PATH, GUAC_USERNAME, etc.
     *
     * @throws GuacamoleException
     *     If vault credentials cannot be fetched.
     */
    @Override
    protected void addTokens(Connection connection, Map<String, String> tokens) 
            throws GuacamoleException {
        
        // Get connection configuration
        GuacamoleConfiguration config = connection.getConfiguration();
        
        // Only process SSH connections
        if (!"ssh".equalsIgnoreCase(config.getProtocol())) {
            logger.debug("Skipping Vault token injection for non-SSH protocol: {}", 
                        config.getProtocol());
            return;
        }
        
        // Check if configuration contains vault tokens
        if (!tokenService.hasVaultTokens(config)) {
            logger.debug("No Vault tokens found in connection: {}", connection.getIdentifier());
            return;
        }
        
        // Extract hostname for Vault lookup
        String hostname = config.getParameter("hostname");
        if (hostname == null || hostname.trim().isEmpty()) {
            logger.warn("No hostname found for connection: {}, cannot fetch Vault credentials", 
                       connection.getIdentifier());
            return;
        }
        
        // Extract IP address from hostname
        String ipAddress = tokenService.extractIpAddress(hostname);
        if (ipAddress == null) {
            logger.debug("Could not extract IP from hostname: {}, using hostname directly", hostname);
            ipAddress = hostname;
        }
        
        logger.info("Fetching Vault credentials for connection: {} (IP: {})", 
                   connection.getIdentifier(), ipAddress);
        
        // Fetch credentials from Vault
        VaultCredentialService.VaultCredential credential = vaultService.fetchCredentials(ipAddress);
        
        // Add credentials as tokens
        // These will be substituted by Guacamole's TokenFilter:
        // - ${guacamole_username} -> credential.getUsername()
        // - ${guacamole_password} -> credential.getPassword()
        tokens.put("guacamole_username", credential.getUsername());
        tokens.put("guacamole_password", credential.getPassword());
        
        logger.info("Successfully added Vault credentials to tokens map for connection: {} (username: {})", 
                   connection.getIdentifier(), credential.getUsername());
        
        // Note: All other tokens (HISTORY_UUID, HISTORY_PATH, GUAC_USERNAME, etc.)
        // are already in the tokens map and will be substituted by Guacamole's TokenFilter
    }

    /**
     * Adds vault credential tokens to the tokens map for the given connection group.
     * For balancing connection groups, vault tokens may be needed.
     *
     * @param connectionGroup
     *     The ConnectionGroup on which connect() has been called.
     *
     * @param tokens
     *     A modifiable Map containing the tokens already supplied to connect().
     *
     * @throws GuacamoleException
     *     If vault credentials cannot be fetched.
     */
    @Override
    protected void addTokens(ConnectionGroup connectionGroup, Map<String, String> tokens) 
            throws GuacamoleException {
        // Connection groups don't have direct configurations in Guacamole 1.6
        // Vault tokens are handled per-connection within the group
        logger.debug("Skipping Vault token injection for connection group: {}", 
                    connectionGroup.getIdentifier());
    }
}

