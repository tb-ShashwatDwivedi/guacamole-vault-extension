# Guacamole Vault Credential Extension

A custom Apache Guacamole extension that dynamically fetches SSH credentials from a Vault credential broker without storing them in the database.

## Overview

This extension intercepts connection parameters containing token placeholders (`${tbpam_username}` and `${tbpam_password}`) and replaces them with real credentials fetched from a Vault credential broker API at connection time.

## Features

- **Dynamic Credential Fetching**: Credentials are fetched in real-time from Vault when a connection is initiated
- **No Database Storage**: Actual credentials are never stored in Guacamole's database
- **Token-Based Configuration**: Use `${tbpam_username}` and `${tbpam_password}` placeholders in connection settings
- **Optional Caching**: Cache credentials for their TTL period to reduce Vault API calls
- **Automatic IP Detection**: Extracts IP address from hostname parameter for Vault lookups
- **Password Rotation on Close**: Calls `/linux-rotate` when a Vault connection is closed
- **Break-Glass Fallback**: Calls `/break-glass` when credential fetch fails
- **Event Logging**: Logs rotation and break-glass events to `notification_events` table

## Architecture

```
┌─────────────────┐     ┌──────────────────┐     ┌──────────────────┐
│   Guacamole     │────▶│  Vault Extension │────▶│ Credential Broker│
│   Database      │     │  (This Project)  │     │  (FastAPI/Vault) │
└─────────────────┘     └──────────────────┘     └──────────────────┘
  Stores tokens           Substitutes tokens       Returns real creds
  ${tbpam_username}   with real credentials    from Vault
  ${tbpam_password}
```

## Prerequisites

- Apache Guacamole 1.6.0 (server and client)
- Java 8 or higher
- Maven 3.6 or higher
- Running credential broker API (e.g., the FastAPI broker in `/opt/cred_broker.py`)

## Building the Extension

```bash
cd /opt/guacamole-vault-extension
mvn clean package
```

This will create `target/guacamole-vault-extension-1.6.0.jar` with all dependencies bundled.

## Installation

1. **Copy the JAR to Guacamole extensions directory:**

```bash
sudo cp target/guacamole-vault-extension-1.6.0.jar /etc/guacamole/extensions/
```

2. **Configure guacamole.properties:**

Add the following to `/etc/guacamole/guacamole.properties`:

```properties
# Vault Credential Broker Configuration
vault-broker-url: http://192.168.0.184:8000/linux-creds
vault-broker-api-key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5
vault-broker-connection-timeout: 5000
vault-broker-read-timeout: 10000
vault-broker-cache-enabled: false
```

3. **Restart Guacamole:**

```bash
sudo systemctl restart tomcat9
sudo systemctl restart guacd
```

## Configuration

### guacamole.properties Parameters

| Parameter | Required | Default | Description |
|-----------|----------|---------|-------------|
| `vault-broker-url` | No | `http://192.168.0.184:8000/linux-creds` | URL of the credential broker API |
| `vault-broker-api-key` | Yes | - | API key for authenticating with the broker |
| `vault-broker-rotate-url` | No | - | Base URL for password rotation (calls `/linux-rotate?ip=` on connection close) |
| `vault-broker-break-glass-url` | No | `http://192.168.0.183:8000/break-glass` | Break-glass API when credential fetch fails |
| `vault-notification-db-url` | No | - | JDBC URL for `notification_events` logging |
| `vault-notification-db-username` | No | - | DB username for notification logging |
| `vault-notification-db-password` | No | - | DB password for notification logging |
| `vault-broker-connection-timeout` | No | `5000` | Connection timeout in milliseconds |
| `vault-broker-read-timeout` | No | `10000` | Read timeout in milliseconds |
| `vault-broker-cache-enabled` | No | `false` | Enable credential caching (uses TTL from broker) |

## Usage

### Setting Up Connections

1. **In Guacamole Web UI**, create a new SSH connection
2. **For the username field**, enter: `${tbpam_username}`
3. **For the password field**, enter: `${tbpam_password}`
4. **For the hostname field**, enter the IP address of the target asset (e.g., `192.168.0.183`)
5. **Save the connection**

### How It Works

**For All Users (Admin and Non-Admin):**

1. Guacamole loads the connection configuration from the database
2. The extension **caches the full configuration** (including tokens) when wrapping connections
3. User clicks connect
4. Extension detects SSH protocol and token placeholders (`${tbpam_username}`, `${tbpam_password}`)
5. It extracts the IP address from the hostname parameter
6. It calls the credential broker API: `POST http://192.168.0.184:8000/linux-creds?ip=192.168.0.183`
7. The broker returns credentials: `{"username":"jigar","password":"Admin@123","port":22,"ttl":3600}`
8. The extension substitutes the tokens with real credentials **in memory only**
9. Guacamole establishes the SSH connection with the real credentials
10. Credentials are **never persisted** to database or visible in GUI

**Important Notes:**
- ✅ **Works for non-admin users**: Configuration caching ensures tokens are available for all users
- ✅ **No permission changes needed**: Non-admin users still cannot view/edit settings
- ✅ **Zero-trust model**: Real credentials never stored, only exist during connection
- ✅ **SSH only**: Only SSH connections with vault tokens trigger the API call

For technical details on how non-admin users are supported, see [NON_ADMIN_CONFIG_CACHING_FIX.md](NON_ADMIN_CONFIG_CACHING_FIX.md).

### Example Connection Configuration in Database

```sql
-- Connection stored in database
INSERT INTO guacamole_connection (connection_name, protocol) VALUES ('Production Server', 'ssh');
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value) VALUES 
    (1, 'hostname', '192.168.0.183'),
    (1, 'port', '22'),
    (1, 'username', '${tbpam_username}'),
    (1, 'password', '${tbpam_password}');
```

## Credential Broker API

The extension expects the broker API to:

**Endpoint:** `POST /linux-creds?ip={ip_address}`

**Headers:**
- `X-API-Key`: Authentication token

**Response:**
```json
{
  "username": "jigar",
  "password": "Admin@123",
  "port": 22,
  "ttl": 3600
}
```

### Example Broker Implementation

See `/opt/cred_broker.py` for a FastAPI-based credential broker that integrates with HashiCorp Vault.

## Security Considerations

1. **API Key Security**: Store the `vault-broker-api-key` securely in `guacamole.properties` with restricted file permissions
2. **HTTPS**: Use HTTPS for the broker URL in production
3. **Network Security**: Ensure the broker API is only accessible from the Guacamole server
4. **Credential TTL**: Short TTL values improve security but increase Vault API load
5. **Caching**: Enable caching carefully - it stores credentials in memory for the TTL period

## Troubleshooting

### Extension Not Loading

Check Guacamole logs:
```bash
sudo tail -f /var/log/tomcat9/catalina.out
```

Look for:
```
INFO: Vault Credential Extension initialized
```

### Credentials Not Being Fetched

Enable debug logging in `logback.xml`:
```xml
<logger name="org.apache.guacamole.vault" level="DEBUG"/>
```

### Common Issues

1. **"Failed to connect to Vault broker"**
   - Verify broker URL is correct and accessible
   - Check network connectivity
   - Verify broker service is running

2. **"Vault broker returned error code: 401"**
   - Check API key configuration
   - Verify `vault-broker-api-key` matches broker configuration

3. **"Could not extract IP address from hostname"**
   - Ensure hostname parameter contains a valid IP address
   - If using hostnames, modify broker to accept hostnames

## Development

### Project Structure

```
guacamole-vault-extension/
├── pom.xml
├── README.md
├── src/
│   └── main/
│       ├── java/org/apache/guacamole/vault/
│       │   ├── VaultCredentialAuthenticationProvider.java
│       │   ├── VaultCredentialModule.java
│       │   ├── VaultCredentialService.java
│       │   ├── ConnectionParameterTokenService.java
│       │   └── VaultCredentialUserContext.java
│       └── resources/
│           └── guac-manifest.json
└── target/
    └── guacamole-vault-extension-1.6.0.jar
```

### Extending the Extension

To add support for additional tokens or protocols:

1. Modify `ConnectionParameterTokenService` to recognize new tokens
2. Update `VaultCredentialService` to fetch additional credential types
3. Rebuild and redeploy

## License

This extension follows Apache Guacamole's Apache License 2.0.

## Support

For issues or questions:
1. Check Guacamole logs for detailed error messages
2. Verify broker API is responding correctly with curl
3. Review configuration in guacamole.properties

## Example Curl Test

Test your broker API directly:

```bash
curl -X POST "http://192.168.0.184:8000/linux-creds?ip=192.168.0.183" \
     -H "X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5"
```

Expected response:
```json
{
  "username": "jigar",
  "password": "Admin@123",
  "port": 22,
  "ttl": 3600
}
```
