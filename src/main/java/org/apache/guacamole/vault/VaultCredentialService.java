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
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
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
    private final String rotateUrl;
    private final String breakGlassUrl;
    private final int connectionTimeout;
    private final int readTimeout;
    private final boolean cachingEnabled;
    private final boolean sslVerify;
    private final ConcurrentHashMap<String, CachedCredential> credentialCache;
    private NotificationEventRepository notificationRepo;

    @Inject
    public VaultCredentialService() throws GuacamoleException {
        Environment env = LocalEnvironment.getInstance();
        
        // Read configuration from guacamole.properties using GuacamoleProperty objects
        this.brokerUrl = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_URL, 
            "http://192.168.0.184:8000/linux-creds"
        );
        this.apiKey = env.getRequiredProperty(VaultCredentialProperties.VAULT_BROKER_API_KEY);
        this.rotateUrl = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_ROTATE_URL,
            null
        );
        this.breakGlassUrl = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_BREAK_GLASS_URL,
            "http://192.168.0.183:8000/break-glass"
        );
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
        this.sslVerify = env.getProperty(
            VaultCredentialProperties.VAULT_BROKER_SSL_VERIFY,
            true
        );
        
        this.credentialCache = new ConcurrentHashMap<>();
        
        logger.info("VaultCredentialService initialized with broker URL: {} (ssl-verify={})",
                brokerUrl, sslVerify);
        if (!sslVerify) {
            logger.warn("Vault broker TLS certificate verification is DISABLED");
        }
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
                Map<String, Object> cacheContext = new HashMap<>();
                cacheContext.put("ip", ipAddress);
                cacheContext.put("username", cached.credential.getUsername());
                cacheContext.put("source", "cache");
                logNotification("hsm_event", "Password fetched from cache", cacheContext);
                return cached.credential;
            }
        }

        logger.info("Fetching credentials from Vault broker for IP: {}", ipAddress);

        HttpURLConnection conn = null;
        try {
            // Build URL with query parameter
            String urlWithParams = brokerUrl + "?ip=" + ipAddress;
            URL url = new URL(urlWithParams);
            
            conn = VaultBrokerHttpConnections.openConnection(url, sslVerify);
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
                logger.error("Vault broker returned error code: {} for IP: {}", responseCode, ipAddress);
                triggerBreakGlass(ipAddress);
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
            Map<String, Object> fetchContext = new HashMap<>();
            fetchContext.put("ip", ipAddress);
            fetchContext.put("username", username);
            fetchContext.put("source", "broker");
            logNotification("hsm_event", "Password fetched successfully", fetchContext);
            return credential;

        } catch (IOException e) {
            logger.error("Failed to connect to Vault broker for IP {}: {}", ipAddress, e.getMessage());
            triggerBreakGlass(ipAddress);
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

    @Inject
    public void setNotificationEventRepository(NotificationEventRepository repo) {
        this.notificationRepo = repo;
    }

    /**
     * Triggers break-glass when credential fetch fails.
     * Calls the break-glass API and logs the event.
     */
    public void triggerBreakGlass(String ipAddress) {
        if (breakGlassUrl == null || breakGlassUrl.isEmpty()) {
            logger.warn("Break-glass URL not configured, skipping break-glass trigger for IP: {}", ipAddress);
            return;
        }
        logNotification("hsm_event", "Break-glass triggered due to credential fetch failure",
                Collections.singletonMap("ip", ipAddress));

        HttpURLConnection conn = null;
        try {
            String urlWithParams = breakGlassUrl + "?ip=" + ipAddress;
            URL url = new URL(urlWithParams);
            conn = VaultBrokerHttpConnections.openConnection(url, sslVerify);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-API-Key", apiKey);
            conn.setConnectTimeout(connectionTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);
            conn.getOutputStream().close();

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                logger.info("Break-glass triggered successfully for IP: {}", ipAddress);
            } else {
                logger.error("Break-glass API returned error {} for IP: {}", code, ipAddress);
                logNotification("hsm_event", "Break-glass execution failed",
                        Collections.singletonMap("ip", ipAddress));
            }
        } catch (IOException e) {
            logger.error("Break-glass API call failed for IP {}: {}", ipAddress, e.getMessage());
            logNotification("hsm_event", "Break-glass execution failed",
                    Collections.singletonMap("ip", ipAddress));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void logNotification(String eventType, String message, Map<String, Object> context) {
        if (notificationRepo != null) {
            notificationRepo.insert(eventType, message, context);
        }
    }

    /**
     * Calls the linux-rotate API to rotate the password for the given IP.
     *
     * @param ipAddress The target asset IP
     * @return true if rotation succeeded, false otherwise
     */
    public boolean rotateCredentials(String ipAddress) {
        if (rotateUrl == null || rotateUrl.isEmpty()) {
            logger.debug("Rotation URL not configured, skipping rotate for IP: {}", ipAddress);
            return false;
        }
        HttpURLConnection conn = null;
        try {
            String base = rotateUrl.trim().replaceAll("/$", "");
            String path = base.contains("linux-rotate") ? base : base + "/linux-rotate";
            String urlWithParams = path + "?ip=" + ipAddress;
            URL url = new URL(urlWithParams);
            conn = VaultBrokerHttpConnections.openConnection(url, sslVerify);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-API-Key", apiKey);
            conn.setConnectTimeout(connectionTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setDoOutput(true);
            conn.getOutputStream().close();

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                logger.info("Password rotation successful for IP: {}", ipAddress);
                return true;
            }
            logger.error("Rotation API returned error {} for IP: {}", code, ipAddress);
            return false;
        } catch (IOException e) {
            logger.error("Rotation API call failed for IP {}: {}", ipAddress, e.getMessage());
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public String getApiKey() {
        return apiKey;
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
