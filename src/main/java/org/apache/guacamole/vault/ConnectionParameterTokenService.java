package org.apache.guacamole.vault;

import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.protocol.GuacamoleConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Service for substituting ${guacamole_username} and ${guacamole_password} tokens
 * in connection parameters with actual credentials from Vault.
 */
public class ConnectionParameterTokenService {

    private static final Logger logger = LoggerFactory.getLogger(ConnectionParameterTokenService.class);

    // Token patterns
    private static final String USERNAME_TOKEN = "${guacamole_username}";
    private static final String PASSWORD_TOKEN = "${guacamole_password}";
    private static final Pattern IP_PATTERN = Pattern.compile(
        "\\b((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\b"
    );

    /**
     * Process a GuacamoleConfiguration and substitute any vault tokens with real credentials.
     *
     * @param config The original configuration
     * @param vaultService The vault credential service
     * @return A new configuration with substituted credentials
     * @throws GuacamoleException if credential fetching fails
     */
    public GuacamoleConfiguration processConfiguration(GuacamoleConfiguration config, 
                                                        VaultCredentialService vaultService) 
            throws GuacamoleException {

        Map<String, String> parameters = config.getParameters();
        
        // Check if configuration contains vault tokens
        boolean hasUsernameToken = false;
        boolean hasPasswordToken = false;
        
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String value = entry.getValue();
            if (value != null) {
                if (value.contains(USERNAME_TOKEN)) {
                    hasUsernameToken = true;
                }
                if (value.contains(PASSWORD_TOKEN)) {
                    hasPasswordToken = true;
                }
            }
        }

        // If no tokens found, return original config
        if (!hasUsernameToken && !hasPasswordToken) {
            return config;
        }

        logger.info("Vault tokens detected in connection configuration, fetching credentials...");

        // Extract IP address from hostname parameter
        String hostname = parameters.get("hostname");
        if (hostname == null || hostname.trim().isEmpty()) {
            logger.warn("No hostname found in connection parameters, cannot fetch credentials");
            return config;
        }

        // Extract IP address (could be the hostname itself or embedded in another param)
        String ipAddress = extractIpAddress(hostname);
        if (ipAddress == null) {
            logger.warn("Could not extract IP address from hostname: {}", hostname);
            // If hostname is not an IP, try to use it directly (broker might accept hostnames)
            ipAddress = hostname;
        }

        // Fetch credentials from Vault
        VaultCredentialService.VaultCredential credential = vaultService.fetchCredentials(ipAddress);

        // Create new configuration with substituted values
        GuacamoleConfiguration newConfig = new GuacamoleConfiguration();
        newConfig.setProtocol(config.getProtocol());

        // Copy and substitute all parameters
        Map<String, String> newParameters = new HashMap<>();
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();

            if (value != null) {
                // Substitute tokens
                value = value.replace(USERNAME_TOKEN, credential.getUsername());
                value = value.replace(PASSWORD_TOKEN, credential.getPassword());
            }

            newParameters.put(key, value);
        }

        // Update port if it was fetched from vault and not explicitly set
        if (credential.getPort() != 22 && !newParameters.containsKey("port")) {
            newParameters.put("port", String.valueOf(credential.getPort()));
        }

        newConfig.setParameters(newParameters);

        logger.info("Successfully substituted vault tokens for IP: {} (username: {})", 
                    ipAddress, credential.getUsername());

        return newConfig;
    }

    /**
     * Extract an IP address from a string.
     *
     * @param text The text that might contain an IP address
     * @return The extracted IP address or null if not found
     */
    private String extractIpAddress(String text) {
        Matcher matcher = IP_PATTERN.matcher(text);
        if (matcher.find()) {
            return matcher.group();
        }
        return null;
    }

    /**
     * Check if a configuration contains vault tokens.
     *
     * @param config The configuration to check
     * @return true if vault tokens are present
     */
    public boolean hasVaultTokens(GuacamoleConfiguration config) {
        Map<String, String> parameters = config.getParameters();
        
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String value = entry.getValue();
            if (value != null && (value.contains(USERNAME_TOKEN) || value.contains(PASSWORD_TOKEN))) {
                return true;
            }
        }
        
        return false;
    }
}
