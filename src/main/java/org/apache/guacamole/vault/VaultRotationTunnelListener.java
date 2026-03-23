package org.apache.guacamole.vault;

import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.GuacamoleTunnel;
import org.apache.guacamole.net.event.TunnelCloseEvent;
import org.apache.guacamole.net.event.TunnelConnectEvent;
import org.apache.guacamole.net.event.listener.Listener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/**
 * Listener that:
 * 1. On TunnelConnectEvent: Registers vault tunnels for rotation tracking
 * 2. On TunnelCloseEvent: Calls linux-rotate API and logs to notification_events
 */
public class VaultRotationTunnelListener implements Listener {

    private static final Logger logger = LoggerFactory.getLogger(VaultRotationTunnelListener.class);
    private static final String EVENT_TYPE_ROTATION = "hsm_events";
    private static final String MSG_ROTATION_SUCCESS = "Password rotation successful";
    private static final String MSG_ROTATION_FAILED = "Password rotation failed";

    @Override
    public void handleEvent(Object event) throws GuacamoleException {
        if (event instanceof TunnelConnectEvent) {
            TunnelConnectEvent e = (TunnelConnectEvent) event;
            GuacamoleTunnel tunnel = e.getTunnel();
            if (tunnel != null) {
                UUID uuid = tunnel.getUUID();
                if (uuid != null) {
                    VaultTunnelTrackingService.registerTunnelIfVault(uuid);
                }
            }
        } else if (event instanceof TunnelCloseEvent) {
            TunnelCloseEvent e = (TunnelCloseEvent) event;
            GuacamoleTunnel tunnel = e.getTunnel();
            if (tunnel == null) return;
            UUID uuid = tunnel.getUUID();
            if (uuid == null) return;

            String ip = VaultTunnelTrackingService.removeTunnel(uuid);
            if (ip == null) return; // Not a vault connection

            logger.info("Vault connection closed for IP: {}, triggering password rotation", ip);

            VaultCredentialService vaultService = VaultServiceHolder.getVaultCredentialService();
            NotificationEventRepository notificationRepo = VaultServiceHolder.getNotificationEventRepository();
            Map<String, Object> context = Collections.singletonMap("ip", ip);

            boolean success = vaultService.rotateCredentials(ip);
            if (success) {
                notificationRepo.insert(EVENT_TYPE_ROTATION, MSG_ROTATION_SUCCESS, context);
            } else {
                notificationRepo.insert(EVENT_TYPE_ROTATION, MSG_ROTATION_FAILED, context);
            }
        }
    }
}
