# Quick Start Guide

## Prerequisites

1. Apache Guacamole 1.6.0 installed and running
2. Credential broker API running (e.g., `/opt/cred_broker.py`)
3. Maven installed for building

## Step 1: Build and Deploy

```bash
cd /opt/guacamole-vault-extension
sudo ./deploy.sh
```

This will:
- Build the extension JAR
- Copy it to `/etc/guacamole/extensions/`
- Create example configuration if needed
- Optionally restart services

## Step 2: Configure Guacamole

Edit `/etc/guacamole/guacamole.properties`:

```properties
# Add these lines (or they may already be there from deploy.sh)
vault-broker-url: http://192.168.0.184:8000/linux-creds
vault-broker-api-key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5
```

**Important:** Replace the API key with your actual Vault token/broker API key.

## Step 3: Secure the Configuration

```bash
sudo chown tomcat:tomcat /etc/guacamole/guacamole.properties
sudo chmod 600 /etc/guacamole/guacamole.properties
```

## Step 4: Restart Services

```bash
sudo systemctl restart tomcat9
sudo systemctl restart guacd
```

## Step 5: Test Credential Broker

Before creating connections, verify your broker works:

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

## Step 6: Create Guacamole Connection

### Option A: Via Web UI

1. Log into Guacamole web interface
2. Go to Settings → Connections
3. Create New Connection
4. Fill in:
   - **Name:** My Linux Server
   - **Protocol:** SSH
   - **Hostname:** `192.168.0.183` (your target IP)
   - **Port:** `22`
   - **Username:** `${guacamole_username}`
   - **Password:** `${guacamole_password}`
5. Save

### Option B: Via SQL (PostgreSQL Example)

If using database authentication:

```sql
-- Insert connection
INSERT INTO guacamole_connection (connection_name, protocol, parent_id, max_connections)
VALUES ('Production Server', 'ssh', NULL, NULL);

-- Get the connection ID (assuming it's 1 for this example)
-- Replace with actual ID from previous insert

-- Insert connection parameters with tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (1, 'hostname', '192.168.0.183'),
    (1, 'port', '22'),
    (1, 'username', '${guacamole_username}'),
    (1, 'password', '${guacamole_password}');

-- Grant access to a user (replace 'myuser' with actual username)
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT guacamole_entity.entity_id, 1, 'READ'
FROM guacamole_entity
JOIN guacamole_user ON guacamole_entity.entity_id = guacamole_user.entity_id
WHERE guacamole_user.username = 'myuser';
```

### Option C: Via SQL (MySQL Example)

```sql
-- Insert connection
INSERT INTO guacamole_connection (connection_name, protocol, parent_id, max_connections)
VALUES ('Production Server', 'ssh', NULL, NULL);

-- Get the connection ID
SET @connection_id = LAST_INSERT_ID();

-- Insert connection parameters with tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@connection_id, 'hostname', '192.168.0.183'),
    (@connection_id, 'port', '22'),
    (@connection_id, 'username', '${guacamole_username}'),
    (@connection_id, 'password', '${guacamole_password}');

-- Grant access to a user
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT e.entity_id, @connection_id, 'READ'
FROM guacamole_entity e
JOIN guacamole_user u ON e.entity_id = u.entity_id
WHERE u.username = 'myuser';
```

## Step 7: Test Connection

1. In Guacamole web UI, click on the connection you created
2. The extension will:
   - Detect the `${guacamole_username}` and `${guacamole_password}` tokens
   - Extract IP `192.168.0.183` from hostname
   - Call broker API to fetch credentials
   - Substitute tokens with real credentials
   - Establish SSH connection

## Troubleshooting

### Check Extension Loaded

```bash
sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault
```

Look for: `INFO: Vault Credential Extension initialized`

### Check Token Substitution

When you connect, you should see logs like:
```
INFO: Vault tokens detected in connection configuration, fetching credentials...
INFO: Successfully fetched credentials for IP: 192.168.0.183 (username: jigar)
```

### Common Issues

**Issue:** Connection fails immediately
- **Check:** Is broker API running?
  ```bash
  curl http://192.168.0.184:8000/health
  ```

**Issue:** 401 Unauthorized from broker
- **Check:** API key in guacamole.properties matches broker configuration

**Issue:** Tokens not being replaced
- **Check:** You used exact format: `${guacamole_username}` (case-sensitive, no spaces)

**Issue:** Extension not loading
- **Check:** JAR file exists in `/etc/guacamole/extensions/`
- **Check:** Tomcat has read permission
  ```bash
  ls -la /etc/guacamole/extensions/
  ```

## Monitoring

### View Real-Time Logs

```bash
# Tomcat logs
sudo tail -f /var/log/tomcat9/catalina.out

# Filter for vault extension
sudo tail -f /var/log/tomcat9/catalina.out | grep org.apache.guacamole.vault

# guacd logs
sudo journalctl -u guacd -f
```

### Enable Debug Logging

Create or edit `/etc/guacamole/logback.xml`:

```xml
<configuration>
    <appender name="GUAC_FILE" class="ch.qos.logback.core.FileAppender">
        <file>/var/log/guacamole/guacamole.log</file>
        <encoder>
            <pattern>%d{HH:mm:ss.SSS} [%thread] %-5level %logger{36} - %msg%n</pattern>
        </encoder>
    </appender>

    <!-- Debug level for vault extension -->
    <logger name="org.apache.guacamole.vault" level="DEBUG"/>

    <root level="INFO">
        <appender-ref ref="GUAC_FILE" />
    </root>
</configuration>
```

Restart Tomcat after creating this file.

## Success Indicators

✅ Extension JAR in `/etc/guacamole/extensions/`
✅ "Vault Credential Extension initialized" in logs
✅ Broker API responds to curl test
✅ Connection with tokens saved in Guacamole
✅ SSH connection succeeds without storing real credentials

## What's Stored in Database

The database will contain:
```
username: ${guacamole_username}  ← Token, not real credential
password: ${guacamole_password}  ← Token, not real credential
hostname: 192.168.0.183          ← Real IP address
```

The real credentials (`jigar` / `Admin@123`) are:
- ✅ Fetched from Vault at connection time
- ✅ Substituted in memory only
- ❌ Never stored in Guacamole database

## Next Steps

1. Create connections for all your assets using the token format
2. Configure multiple broker URLs if needed (requires code modification)
3. Consider enabling caching if you have high connection volume# Quick Start Guide

## Prerequisites

1. Apache Guacamole 1.6.0 installed and running
2. Credential broker API running (e.g., `/opt/cred_broker.py`)
3. Maven installed for building

## Step 1: Build and Deploy

```bash
cd /opt/guacamole-vault-extension
sudo ./deploy.sh
```

This will:
- Build the extension JAR
- Copy it to `/etc/guacamole/extensions/`
- Create example configuration if needed
- Optionally restart services

## Step 2: Configure Guacamole

Edit `/etc/guacamole/guacamole.properties`:

```properties
# Add these lines (or they may already be there from deploy.sh)
vault-broker-url: http://192.168.0.184:8000/linux-creds
vault-broker-api-key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5
```

**Important:** Replace the API key with your actual Vault token/broker API key.

## Step 3: Secure the Configuration

```bash
sudo chown tomcat:tomcat /etc/guacamole/guacamole.properties
sudo chmod 600 /etc/guacamole/guacamole.properties
```

## Step 4: Restart Services

```bash
sudo systemctl restart tomcat9
sudo systemctl restart guacd
```

## Step 5: Test Credential Broker

Before creating connections, verify your broker works:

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

## Step 6: Create Guacamole Connection

### Option A: Via Web UI

1. Log into Guacamole web interface
2. Go to Settings → Connections
3. Create New Connection
4. Fill in:
   - **Name:** My Linux Server
   - **Protocol:** SSH
   - **Hostname:** `192.168.0.183` (your target IP)
   - **Port:** `22`
   - **Username:** `${guacamole_username}`
   - **Password:** `${guacamole_password}`
5. Save

### Option B: Via SQL (PostgreSQL Example)

If using database authentication:

```sql
-- Insert connection
INSERT INTO guacamole_connection (connection_name, protocol, parent_id, max_connections)
VALUES ('Production Server', 'ssh', NULL, NULL);

-- Get the connection ID (assuming it's 1 for this example)
-- Replace with actual ID from previous insert

-- Insert connection parameters with tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (1, 'hostname', '192.168.0.183'),
    (1, 'port', '22'),
    (1, 'username', '${guacamole_username}'),
    (1, 'password', '${guacamole_password}');

-- Grant access to a user (replace 'myuser' with actual username)
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT guacamole_entity.entity_id, 1, 'READ'
FROM guacamole_entity
JOIN guacamole_user ON guacamole_entity.entity_id = guacamole_user.entity_id
WHERE guacamole_user.username = 'myuser';
```

### Option C: Via SQL (MySQL Example)

```sql
-- Insert connection
INSERT INTO guacamole_connection (connection_name, protocol, parent_id, max_connections)
VALUES ('Production Server', 'ssh', NULL, NULL);

-- Get the connection ID
SET @connection_id = LAST_INSERT_ID();

-- Insert connection parameters with tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@connection_id, 'hostname', '192.168.0.183'),
    (@connection_id, 'port', '22'),
    (@connection_id, 'username', '${guacamole_username}'),
    (@connection_id, 'password', '${guacamole_password}');

-- Grant access to a user
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT e.entity_id, @connection_id, 'READ'
FROM guacamole_entity e
JOIN guacamole_user u ON e.entity_id = u.entity_id
WHERE u.username = 'myuser';
```

## Step 7: Test Connection

1. In Guacamole web UI, click on the connection you created
2. The extension will:
   - Detect the `${guacamole_username}` and `${guacamole_password}` tokens
   - Extract IP `192.168.0.183` from hostname
   - Call broker API to fetch credentials
   - Substitute tokens with real credentials
   - Establish SSH connection

## Troubleshooting

### Check Extension Loaded

```bash
sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault
```

Look for: `INFO: Vault Credential Extension initialized`

### Check Token Substitution

When you connect, you should see logs like:
```
INFO: Vault tokens detected in connection configuration, fetching credentials...
INFO: Successfully fetched credentials for IP: 192.168.0.183 (username: jigar)
```

### Common Issues

**Issue:** Connection fails immediately
- **Check:** Is broker API running?
  ```bash
  curl http://192.168.0.184:8000/health
  ```

**Issue:** 401 Unauthorized from broker
- **Check:** API key in guacamole.properties matches broker configuration

**Issue:** Tokens not being replaced
- **Check:** You used exact format: `${guacamole_username}` (case-sensitive, no spaces)

**Issue:** Extension not loading
- **Check:** JAR file exists in `/etc/guacamole/extensions/`
- **Check:** Tomcat has read permission
  ```bash
  ls -la /etc/guacamole/extensions/
  ```

## Monitoring

### View Real-Time Logs

```bash
# Tomcat logs
sudo tail -f /var/log/tomcat9/catalina.out

# Filter for vault extension
sudo tail -f /var/log/tomcat9/catalina.out | grep org.apache.guacamole.vault

# guacd logs
sudo journalctl -u guacd -f
```

### Enable Debug Logging

Create or edit `/etc/guacamole/logback.xml`:

```xml
<configuration>
    <appender name="GUAC_FILE" class="ch.qos.logback.core.FileAppender">
        <file>/var/log/guacamole/guacamole.log</file>
        <encoder>
            <pattern>%d{HH:mm:ss.SSS} [%thread] %-5level %logger{36} - %msg%n</pattern>
        </encoder>
    </appender>

    <!-- Debug level for vault extension -->
    <logger name="org.apache.guacamole.vault" level="DEBUG"/>

    <root level="INFO">
        <appender-ref ref="GUAC_FILE" />
    </root>
</configuration>
```

Restart Tomcat after creating this file.

## Success Indicators

✅ Extension JAR in `/etc/guacamole/extensions/`
✅ "Vault Credential Extension initialized" in logs
✅ Broker API responds to curl test
✅ Connection with tokens saved in Guacamole
✅ SSH connection succeeds without storing real credentials

## What's Stored in Database

The database will contain:
```
username: ${guacamole_username}  ← Token, not real credential
password: ${guacamole_password}  ← Token, not real credential
hostname: 192.168.0.183          ← Real IP address
```

The real credentials (`jigar` / `Admin@123`) are:
- ✅ Fetched from Vault at connection time
- ✅ Substituted in memory only
- ❌ Never stored in Guacamole database

## Next Steps

1. Create connections for all your assets using the token format
2. Configure multiple broker URLs if needed (requires code modification)
3. Consider enabling caching if you have high connection volume
4. Set up monitoring and alerting for broker API
5. Rotate broker API keys regularly

## Getting Help

Check these in order:
1. Extension logs: `sudo tail -f /var/log/tomcat9/catalina.out`
2. Broker API: `curl http://192.168.0.184:8000/health`
3. Guacamole database: Verify tokens are stored correctly
4. Network: Ensure Guacamole server can reach broker API

## Security Checklist

- [ ] `guacamole.properties` has restrictive permissions (600)
- [ ] Broker API uses HTTPS in production
- [ ] API key is strong and rotated regularly
- [ ] Broker API only accessible from Guacamole server
- [ ] Vault tokens have appropriate TTL
- [ ] Guacamole database backed up regularly
- [ ] Extension logs don't contain sensitive data

4. Set up monitoring and alerting for broker API
5. Rotate broker API keys regularly

## Getting Help

Check these in order:
1. Extension logs: `sudo tail -f /var/log/tomcat9/catalina.out`
2. Broker API: `curl http://192.168.0.184:8000/health`
3. Guacamole database: Verify tokens are stored correctly
4. Network: Ensure Guacamole server can reach broker API

## Security Checklist

- [ ] `guacamole.properties` has restrictive permissions (600)
- [ ] Broker API uses HTTPS in production
- [ ] API key is strong and rotated regularly
- [ ] Broker API only accessible from Guacamole server
- [ ] Vault tokens have appropriate TTL
- [ ] Guacamole database backed up regularly
- [ ] Extension logs don't contain sensitive data
