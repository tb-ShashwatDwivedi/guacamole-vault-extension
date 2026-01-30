package org.apache.guacamole.vault;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.GuacamoleServerException;
import org.apache.guacamole.environment.Environment;
import org.apache.guacamole.environment.LocalEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service for fetching SSH credentials from the Vault credential broker.
 */
public class VaultCredentialService {

    private static final Logger logger = LoggerFactory.getLogger(VaultCredentialService.class);

    private final String brokerUrl;
    private final String apiKey;
    private final int connectionTimeout;
    private final int readTimeout;
    private final boolean cachingEnabled;
    private final ConcurrentHashMap<String, CachedCredential> credentialCache;

    @Inject
    public VaultCredentialService() throws GuacamoleException {
        Environment env = LocalEnvironment.getInstance();
        
        // Read configuration from guacamole.properties using GuacamoleProperty objects
        this.brokerUrl = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_URL, 
            "http://192.168.0.184:8000/linux-creds"
        );
        this.apiKey = env.getRequiredProperty(VaultCredentialProperties.VAULT_BROKER_API_KEY);
        this.connectionTimeout = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_CONNECTION_TIMEOUT, 
            5000
        );
        this.readTimeout = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_READ_TIMEOUT, 
            10000
        );
        this.cachingEnabled = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_CACHE_ENABLED, 
            false
        );
        
        this.credentialCache = new ConcurrentHashMap<>();
        
        logger.info("VaultCredentialService initialized with broker URL: {}", brokerUrl);
    }

    /**
     * Fetch credentials from the Vault broker for a given IP address.
     *
     * @param ipAddress The IP address of the target asset
     * @return VaultCredential object containing username, password, port, and TTL
     * @throws GuacamoleException if credential retrieval fails
     */
    public VaultCredential fetchCredentials(String ipAddress) throws GuacamoleException {
        
        // Check cache first
        if (cachingEnabled) {
            CachedCredential cached = credentialCache.get(ipAddress);
            if (cached != null && !cached.isExpired()) {
                logger.debug("Using cached credentials for IP: {}", ipAddress);
                return cached.credential;
            }
        }

        logger.info("Fetching credentials from Vault broker for IP: {}", ipAddress);

        HttpURLConnection conn = null;
        try {
            // Build URL with query parameter
            String urlWithParams = brokerUrl + "?ip=" + ipAddress;
            URL url = new URL(urlWithParams);
            
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-API-Key", apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(connectionTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);

            // Send empty JSON body for POST request
            try (OutputStream os = conn.getOutputStream()) {
                byte[] input = "{}".getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }

            int responseCode = conn.getResponseCode();
            if (responseCode != 200) {
                logger.error("Vault broker returned error code: {}", responseCode);
                throw new GuacamoleServerException("Failed to fetch credentials from Vault broker: HTTP " + responseCode);
            }

            // Read response
            StringBuilder response = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String responseLine;
                while ((responseLine = br.readLine()) != null) {
                    response.append(responseLine.trim());
                }
            }

            // Parse JSON response
            Gson gson = new Gson();
            JsonObject jsonResponse = gson.fromJson(response.toString(), JsonObject.class);
            
            String username = jsonResponse.get("username").getAsString();
            String password = jsonResponse.get("password").getAsString();
            int port = jsonResponse.has("port") ? jsonResponse.get("port").getAsInt() : 22;
            int ttl = jsonResponse.has("ttl") ? jsonResponse.get("ttl").getAsInt() : 3600;

            VaultCredential credential = new VaultCredential(username, password, port, ttl);
            
            // Cache if enabled
            if (cachingEnabled && ttl > 0) {
                long expiryTime = System.currentTimeMillis() + (ttl * 1000L);
                credentialCache.put(ipAddress, new CachedCredential(credential, expiryTime));
                logger.debug("Cached credentials for IP: {} (TTL: {}s)", ipAddress, ttl);
            }

            logger.info("Successfully fetched credentials for IP: {} (username: {})", ipAddress, username);
            return credential;

        } catch (IOException e) {
            logger.error("Failed to connect to Vault broker: {}", e.getMessage());
            throw new GuacamoleServerException("Failed to connect to Vault broker", e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * Clear the credential cache.
     */
    public void clearCache() {
        credentialCache.clear();
        logger.info("Credential cache cleared");
    }

    /**
     * Internal class for caching credentials with expiry.
     */
    private static class CachedCredential {
        final VaultCredential credential;
        final long expiryTime;

        CachedCredential(VaultCredential credential, long expiryTime) {
            this.credential = credential;
            this.expiryTime = expiryTime;
        }

        boolean isExpired() {
            return System.currentTimeMillis() >= expiryTime;
        }
    }

    /**
     * Credential object returned from Vault broker.
     */
    public static class VaultCredential {
        private final String username;
        private final String password;
        private final int port;
        private final int ttl;

        public VaultCredential(String username, String password, int port, int ttl) {
            this.username = username;
            this.password = password;
            this.port = port;
            this.ttl = ttl;
        }

        public String getUsername() {
            return username;
        }

        public String getPassword() {
            return password;
        }

        public int getPort() {
            return port;
        }

        public int getTtl() {
            return ttl;
        }
    }
}
