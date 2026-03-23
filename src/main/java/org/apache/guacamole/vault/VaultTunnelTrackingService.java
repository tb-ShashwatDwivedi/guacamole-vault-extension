package org.apache.guacamole.vault;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks which tunnel UUIDs correspond to Vault credential connections,
 * so we can trigger rotation when those tunnels close.
 * Uses ThreadLocal to pass IP from addTokens (same thread) to connect listener.
 */
public final class VaultTunnelTrackingService {

    private static final Logger logger = LoggerFactory.getLogger(VaultTunnelTrackingService.class);
    private static final ThreadLocal<String> PENDING_VAULT_IP = new ThreadLocal<>();
    private static final Map<UUID, String> TUNNEL_TO_IP = new ConcurrentHashMap<>();

    private VaultTunnelTrackingService() {}

    /**
     * Call from addTokens when vault credentials are successfully injected.
     */
    public static void setPendingVaultIp(String ipAddress) {
        PENDING_VAULT_IP.set(ipAddress);
    }

    /**
     * Call from TunnelConnectEvent listener. If a vault connection was just established,
     * associates the tunnel UUID with the IP and clears the thread-local.
     */
    public static void registerTunnelIfVault(UUID tunnelUuid) {
        String ip = PENDING_VAULT_IP.get();
        try {
            if (ip != null) {
                TUNNEL_TO_IP.put(tunnelUuid, ip);
                logger.debug("Registered vault tunnel {} for IP {}", tunnelUuid, ip);
            }
        } finally {
            PENDING_VAULT_IP.remove();
        }
    }

    /**
     * Call from TunnelCloseEvent listener. Returns and removes the IP for this tunnel.
     * Returns null if this was not a vault connection.
     */
    public static String removeTunnel(UUID tunnelUuid) {
        return TUNNEL_TO_IP.remove(tunnelUuid);
    }
}
