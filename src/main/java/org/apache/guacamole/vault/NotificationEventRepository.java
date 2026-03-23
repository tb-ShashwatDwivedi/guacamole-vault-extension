package org.apache.guacamole.vault;

import com.google.gson.Gson;
import org.apache.guacamole.environment.Environment;
import org.apache.guacamole.environment.LocalEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;

/**
 * Writes HSM/vault events to the notification_events table.
 * Uses the same DB configuration pattern as sftp-log (vault-notification-db-*).
 */
public class NotificationEventRepository {

    private static final Logger logger = LoggerFactory.getLogger(NotificationEventRepository.class);

    private static final String INSERT_SQL =
            "INSERT INTO notification_events (event_type, message, context) VALUES (?, ?, ?::jsonb)";

    private String dbUrl;
    private String dbUsername;
    private String dbPassword;
    private volatile boolean configured;

    public NotificationEventRepository() {
        try {
            Environment env = LocalEnvironment.getInstance();
            this.dbUrl = env.getProperty(VaultCredentialProperties.VAULT_NOTIFICATION_DB_URL);
            this.dbUsername = env.getProperty(VaultCredentialProperties.VAULT_NOTIFICATION_DB_USERNAME);
            this.dbPassword = env.getProperty(VaultCredentialProperties.VAULT_NOTIFICATION_DB_PASSWORD);
            this.configured = (dbUrl != null && dbUsername != null && dbPassword != null);

            if (configured) {
                Class.forName("org.postgresql.Driver");
                logger.info("NotificationEventRepository initialized for DB: {}", dbUrl);
            } else {
                logger.debug("Notification event logging disabled (vault-notification-db-* not configured)");
            }
        } catch (Exception e) {
            logger.warn("NotificationEventRepository init failed, logging disabled: {}", e.getMessage());
            this.dbUrl = null;
            this.dbUsername = null;
            this.dbPassword = null;
            this.configured = false;
        }
    }

    /**
     * Logs an event to notification_events.
     *
     * @param eventType e.g. "hsm_events" or "hsm_event"
     * @param message   Human-readable message
     * @param context   JSON-serializable context (e.g. {"ip": "10.0.60.46"})
     */
    public void insert(String eventType, String message, Map<String, Object> context) {
        if (!configured) {
            logger.debug("Skipping notification insert (DB not configured): {} - {}", eventType, message);
            return;
        }
        String contextJson = context != null ? new Gson().toJson(context) : "{}";
        try (Connection conn = DriverManager.getConnection(dbUrl, dbUsername, dbPassword);
             PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            ps.setString(1, eventType);
            ps.setString(2, message);
            ps.setString(3, contextJson);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.error("Failed to write notification event [type={}, message={}]: {}",
                    eventType, message, e.getMessage());
            logger.debug("Notification event DB error", e);
        }
    }

}
