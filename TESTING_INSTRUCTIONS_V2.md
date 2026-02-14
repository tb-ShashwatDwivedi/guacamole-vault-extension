# Testing Instructions for V2 Implementation

## Prerequisites

Before testing, ensure:

1. **Guacamole 1.6.0** is installed (both client and server)
2. **Vault credential broker** is running and accessible
3. **PostgreSQL/MySQL** database is set up with Guacamole schema
4. **Test users** are created (one admin, one non-admin)

## Build and Deploy V2

### Step 1: Build Extension

```bash
cd /opt/guacamole-vault-extension
mvn clean package

# Verify JAR was created
ls -lh target/guacamole-vault-extension-1.6.0.jar
```

Expected output:
```
-rw-r--r-- 1 user user 295K Feb 11 10:00 guacamole-vault-extension-1.6.0.jar
```

### Step 2: Deploy Extension

```bash
# Backup existing extension (if any)
sudo cp /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar \
        /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar.backup

# Deploy new V2 extension
sudo cp target/guacamole-vault-extension-1.6.0.jar /etc/guacamole/extensions/

# Set proper permissions
sudo chown tomcat:tomcat /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
sudo chmod 644 /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
```

### Step 3: Configure (if not already done)

```bash
# Edit guacamole.properties
sudo nano /etc/guacamole/guacamole.properties
```

Add/verify these lines:
```properties
# Vault Broker Configuration
vault-broker-url: http://192.168.0.184:8000/linux-creds
vault-broker-api-key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5
vault-broker-connection-timeout: 5000
vault-broker-read-timeout: 10000
vault-broker-cache-enabled: false
```

### Step 4: Restart Guacamole

```bash
sudo systemctl restart tomcat9
sudo systemctl restart guacd

# Wait for Tomcat to start
sleep 10

# Check status
sudo systemctl status tomcat9
```

### Step 5: Verify Extension Loaded

```bash
sudo tail -100 /var/log/tomcat9/catalina.out | grep -i vault
```

Expected output:
```
INFO: Vault Credential Extension initialized
```

## Test Case 1: Verify Vault Broker is Accessible

### Purpose
Ensure the vault broker API is reachable and returns credentials.

### Test Command

```bash
curl -v -X POST "http://192.168.0.184:8000/linux-creds?ip=192.168.0.183" \
     -H "X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5"
```

### Expected Response

```json
{
  "username": "jigar",
  "password": "Admin@123",
  "port": 22,
  "ttl": 3600
}
```

### Troubleshooting

**If connection refused:**
```bash
# Check broker is running
curl http://192.168.0.184:8000/health

# Check firewall
sudo iptables -L -n | grep 8000
```

**If 401 Unauthorized:**
- Check API key is correct in guacamole.properties
- Verify API key matches broker configuration

## Test Case 2: Create Test Connection with Vault Tokens

### Purpose
Set up a connection that uses vault tokens for credentials.

### SQL Script (PostgreSQL)

```sql
-- Create SSH connection with vault tokens
INSERT INTO guacamole_connection (connection_name, protocol)
VALUES ('Vault Test Server', 'ssh')
RETURNING connection_id;

-- Note the returned connection_id (e.g., 123)

-- Set connection parameters with vault tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (123, 'hostname', '192.168.0.183'),
    (123, 'port', '22'),
    (123, 'username', '${tbpam_username}'),
    (123, 'password', '${tbpam_password}');

-- Grant READ permission to admin user
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
VALUES (
    (SELECT entity_id FROM guacamole_entity WHERE name = 'guacadmin'),
    123,
    'READ'
);

-- Grant READ permission to non-admin test user
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
VALUES (
    (SELECT entity_id FROM guacamole_entity WHERE name = 'testuser'),
    123,
    'READ'
);
```

### Verify in GUI

1. Log in as `guacadmin`
2. Go to Settings → Connections
3. Find "Vault Test Server"
4. Click Edit
5. Verify parameters show:
   - Username: `${tbpam_username}`
   - Password: `${tbpam_password}`
   - Hostname: `192.168.0.183`

## Test Case 3: Admin User Connection (Vault Credentials)

### Purpose
Verify admin users can connect using vault-fetched credentials.

### Test Steps

1. **Log in as admin:**
   - Username: `guacadmin`
   - Password: (your admin password)

2. **Click on "Vault Test Server" connection**

3. **Monitor logs in real-time:**
   ```bash
   sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault
   ```

### Expected Log Output

```
INFO  [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Vault tokens detected for SSH connection: 123 (Vault Test Server), fetching credentials from vault
DEBUG [org.apache.guacamole.vault.VaultCredentialService] - Fetching credentials from vault broker for IP: 192.168.0.183
INFO  [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Successfully added vault credential tokens for connection: 123 (Vault Test Server) (vault username: jigar, target IP: 192.168.0.183)
DEBUG [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Token map now contains 15 tokens for connection: 123 (Vault Test Server)
```

### Expected Result

✅ **Connection succeeds**
✅ **SSH session opens with credentials from vault**
✅ **You are logged in as the user returned by vault** (e.g., "jigar")

### Verify Credentials Used

In the SSH session:
```bash
whoami
# Expected output: jigar (or whatever username vault returned)
```

### Troubleshooting

**If connection fails with "Authentication failed":**

1. Check vault broker returned valid credentials:
   ```bash
   curl -X POST "http://192.168.0.184:8000/linux-creds?ip=192.168.0.183" \
        -H "X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5"
   ```

2. Manually test SSH with returned credentials:
   ```bash
   ssh jigar@192.168.0.183
   # Enter password from vault response
   ```

3. Check logs for errors:
   ```bash
   sudo grep ERROR /var/log/tomcat9/catalina.out | grep -i vault
   ```

**If logs show "No vault tokens found":**

1. Verify connection parameters:
   ```sql
   SELECT parameter_name, parameter_value 
   FROM guacamole_connection_parameter 
   WHERE connection_id = 123;
   ```

2. Ensure tokens use correct format: `${tbpam_username}` (with curly braces)

## Test Case 4: Non-Admin User Connection (Vault Credentials)

### Purpose
Verify non-admin users can connect using vault credentials WITHOUT needing UPDATE permission on the connection.

### Setup Non-Admin User (if not exists)

```sql
-- Create non-admin user
INSERT INTO guacamole_entity (name, type)
VALUES ('testuser', 'USER');

INSERT INTO guacamole_user (entity_id, password_hash, password_salt)
SELECT entity_id, 
       DECODE('HASH_HERE', 'hex'),  -- Use actual password hash
       DECODE('SALT_HERE', 'hex')    -- Use actual salt
FROM guacamole_entity WHERE name = 'testuser';

-- Grant READ permission on connection (NOT UPDATE)
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
VALUES (
    (SELECT entity_id FROM guacamole_entity WHERE name = 'testuser'),
    123,  -- connection_id from Test Case 2
    'READ'
);
```

### Test Steps

1. **Log out of admin account**

2. **Log in as non-admin user:**
   - Username: `testuser`
   - Password: (testuser password)

3. **Verify user CANNOT edit connection:**
   - Go to Settings → Connections
   - "Vault Test Server" should be listed
   - But clicking it should show "Access Denied" or no edit button
   - **This is expected behavior** - non-admin users can't edit settings

4. **Click on "Vault Test Server" to connect**

5. **Monitor logs:**
   ```bash
   sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault
   ```

### Expected Log Output

```
DEBUG [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Retrieved connection configuration using privileged access for connection: 123 (protocol: ssh, 4 parameters)
INFO  [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Vault tokens detected for SSH connection: 123 (Vault Test Server), fetching credentials from vault
INFO  [org.apache.guacamole.vault.VaultCredentialUserContextV2] - Successfully added vault credential tokens for connection: 123 (Vault Test Server) (vault username: jigar, target IP: 192.168.0.183)
```

**Key indicator:** "Retrieved connection configuration using privileged access"

### Expected Result

✅ **Connection succeeds** (even though user can't edit settings)
✅ **SSH session opens with credentials from vault**
✅ **User is logged in as the vault-provided user**

### This is the Critical Test!

**In V1 (old implementation):** Non-admin users could NOT connect - they would get authentication failures.

**In V2 (new implementation):** Non-admin users CAN connect because V2 uses privileged configuration access to read the token placeholders.

### Troubleshooting

**If non-admin user can't connect:**

1. **Check READ permission:**
   ```sql
   SELECT e.name as user, cp.permission, c.connection_name
   FROM guacamole_connection_permission cp
   JOIN guacamole_entity e ON cp.entity_id = e.entity_id
   JOIN guacamole_connection c ON cp.connection_id = c.connection_id
   WHERE e.name = 'testuser';
   ```

2. **Check logs for privileged access:**
   ```bash
   sudo grep "privileged access" /var/log/tomcat9/catalina.out
   ```
   
   If you see "Failed to retrieve privileged connection configuration", the auth provider may not support `getPrivileged()`.

3. **Verify Guacamole version is 1.4.0+:**
   ```bash
   dpkg -l | grep guacamole
   ```

## Test Case 5: Session Recording with HISTORY_UUID Token

### Purpose
Verify that Guacamole's standard tokens (like `${HISTORY_UUID}`) are properly substituted, confirming V2 doesn't break other token types.

### Setup Recording Parameters

```sql
-- Enable recording for the test connection
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (123, 'recording-path', '/var/lib/guacamole/recordings/${HISTORY_UUID}'),
    (123, 'recording-name', 'session-${HISTORY_UUID}')
ON CONFLICT (connection_id, parameter_name) 
DO UPDATE SET parameter_value = EXCLUDED.parameter_value;
```

### Prepare Recording Directory

```bash
# Create directory
sudo mkdir -p /var/lib/guacamole/recordings

# Set ownership to Tomcat
sudo chown tomcat:tomcat /var/lib/guacamole/recordings

# Set permissions
sudo chmod 755 /var/lib/guacamole/recordings

# Verify
ls -ld /var/lib/guacamole/recordings
```

Expected output:
```
drwxr-xr-x 2 tomcat tomcat 4096 Feb 11 10:00 /var/lib/guacamole/recordings
```

### Test Steps

1. **Connect to "Vault Test Server"** (as admin or non-admin user)

2. **Perform some actions in the SSH session:**
   ```bash
   # Run some commands to generate recording data
   ls -la
   whoami
   date
   echo "Testing recording with vault credentials"
   ```

3. **Disconnect from the session**

4. **Check recording files were created:**
   ```bash
   sudo ls -lh /var/lib/guacamole/recordings/
   ```

### Expected Result

✅ **Recording file exists**
✅ **Filename contains a real UUID** (e.g., `session-abc-123-def-456.guac`)
✅ **Filename does NOT contain literal `${HISTORY_UUID}`**

Example expected output:
```
-rw-r--r-- 1 tomcat tomcat 1.2M Feb 11 10:15 session-550e8400-e29b-41d4-a716-446655440000.guac
```

### Verify Recording Content

```bash
# Check first few lines of recording file
sudo head -20 /var/lib/guacamole/recordings/session-*.guac
```

Should show Guacamole protocol data, not errors.

### Playback Test

1. In Guacamole GUI, go to Settings → Connections
2. Click on "Vault Test Server"
3. Go to "History" tab
4. Find the recent session
5. Click "Play" icon
6. Recording should play back smoothly

### This is the Critical Recording Test!

**In V1 (old implementation):** 
- Recording files would have literal `${HISTORY_UUID}` in the path
- Recording would FAIL because the directory doesn't exist
- OR files would be created but corrupted

**In V2 (new implementation):**
- `${HISTORY_UUID}` is properly substituted with actual UUID
- Recording works correctly
- Playback works

### Troubleshooting

**If no recording files are created:**

1. **Check directory permissions:**
   ```bash
   sudo ls -ld /var/lib/guacamole/recordings/
   sudo -u tomcat touch /var/lib/guacamole/recordings/test.txt
   ```

2. **Check guacd can write to directory:**
   ```bash
   sudo -u guacd touch /var/lib/guacamole/recordings/test2.txt
   ```

3. **Check Tomcat logs for recording errors:**
   ```bash
   sudo grep recording /var/log/tomcat9/catalina.out
   ```

4. **Verify recording is enabled globally:**
   ```bash
   grep recording /etc/guacamole/guacamole.properties
   ```

**If files have literal `${HISTORY_UUID}` in name:**

This means V2 is NOT being used. Check:

1. **Verify VaultCredentialAuthenticationProvider uses V2:**
   ```bash
   cd /opt/guacamole-vault-extension
   grep VaultCredentialUserContextV2 src/main/java/org/apache/guacamole/vault/VaultCredentialAuthenticationProvider.java
   ```

2. **Rebuild and redeploy:**
   ```bash
   mvn clean package
   sudo cp target/guacamole-vault-extension-1.6.0.jar /etc/guacamole/extensions/
   sudo systemctl restart tomcat9
   ```

## Test Case 6: Non-Vault Connections Still Work

### Purpose
Ensure V2 doesn't break connections that don't use vault tokens.

### Create Regular SSH Connection

```sql
-- Create regular SSH connection without vault tokens
INSERT INTO guacamole_connection (connection_name, protocol)
VALUES ('Regular SSH Server', 'ssh')
RETURNING connection_id;

-- Set parameters with real credentials (not vault tokens)
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (124, 'hostname', '192.168.0.183'),
    (124, 'port', '22'),
    (124, 'username', 'jigar'),          -- Real username, not token
    (124, 'password', 'Admin@123');      -- Real password, not token

-- Grant permission
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
VALUES (
    (SELECT entity_id FROM guacamole_entity WHERE name = 'guacadmin'),
    124,
    'READ'
);
```

### Test Steps

1. Log in to Guacamole
2. Connect to "Regular SSH Server"

### Expected Log Output

```
DEBUG [org.apache.guacamole.vault.VaultCredentialUserContextV2] - No vault tokens found in configuration for connection: 124 (Regular SSH Server), skipping vault credential injection
```

### Expected Result

✅ **Connection succeeds**
✅ **No vault API call is made**
✅ **Logs show "skipping vault credential injection"**

This confirms V2 only processes connections with vault tokens and doesn't interfere with regular connections.

## Test Case 7: Other Guacamole Tokens Work

### Purpose
Verify that system tokens like `${GUAC_USERNAME}`, `${GUAC_DATE}`, etc. still work.

### Create Test Connection with System Tokens

```sql
-- Create connection with various token types
INSERT INTO guacamole_connection (connection_name, protocol)
VALUES ('Token Test Server', 'ssh')
RETURNING connection_id;

INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (125, 'hostname', '192.168.0.183'),
    (125, 'username', '${tbpam_username}'),      -- Vault token
    (125, 'password', '${tbpam_password}'),      -- Vault token
    (125, 'recording-path', '/var/lib/guacamole/recordings/${GUAC_USERNAME}/${GUAC_DATE}/${HISTORY_UUID}'),  -- Multiple token types
    (125, 'recording-name', '${GUAC_USERNAME}-${GUAC_DATE}-${HISTORY_UUID}');
```

### Test Steps

1. Connect to "Token Test Server"
2. Perform actions and disconnect
3. Check recording file path

### Expected Result

✅ Recording file path includes:
- Real Guacamole username (e.g., `guacadmin`)
- Real date (e.g., `20260211`)
- Real UUID (e.g., `550e8400-e29b-41d4-a716-446655440000`)

Example expected path:
```
/var/lib/guacamole/recordings/guacadmin/20260211/session-550e8400-e29b-41d4-a716-446655440000.guac
```

## Test Case 8: Performance and Stress Test

### Purpose
Ensure V2 doesn't introduce performance regressions.

### Test Script

```bash
#!/bin/bash
# performance_test.sh

echo "Creating 10 concurrent connections..."

for i in {1..10}; do
    (
        echo "Connection $i starting..."
        time curl -s -X POST "http://localhost:8080/guacamole/api/session/data/postgresql/connections/123/connect" \
             -H "Cookie: GUAC_AUTH=..." \
             -o /dev/null
        echo "Connection $i completed"
    ) &
done

wait
echo "All connections completed"
```

### Expected Result

✅ **All connections succeed**
✅ **Average connection time < 500ms** (excluding vault API latency)
✅ **No memory leaks** (check with `jstat -gcutil <tomcat_pid> 1000`)

### Check Memory Usage

```bash
# Before test
ps aux | grep tomcat | grep -v grep

# After test (should be similar)
ps aux | grep tomcat | grep -v grep
```

## Complete Test Summary Checklist

After running all tests, verify:

- [ ] **Test 1:** Vault broker accessible ✅
- [ ] **Test 2:** Test connection created with vault tokens ✅
- [ ] **Test 3:** Admin user can connect with vault credentials ✅
- [ ] **Test 4:** Non-admin user can connect with vault credentials ✅ (Critical for V2)
- [ ] **Test 5:** Session recording works, ${HISTORY_UUID} substituted ✅ (Critical for V2)
- [ ] **Test 6:** Non-vault connections unaffected ✅
- [ ] **Test 7:** Other Guacamole tokens work ✅
- [ ] **Test 8:** No performance regression ✅

If all tests pass, V2 is working correctly! 🎉

## Rollback Procedure (If Tests Fail)

If V2 doesn't work:

```bash
# Restore V1 backup
sudo cp /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar.backup \
        /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar

# Restart
sudo systemctl restart tomcat9

# Verify V1 works
sudo tail -100 /var/log/tomcat9/catalina.out | grep -i vault
```

Then investigate the specific failure and provide logs for debugging.

## Success Criteria

V2 is considered successfully deployed when:

1. ✅ Extension loads without errors
2. ✅ Admin users connect with vault credentials
3. ✅ Non-admin users connect with vault credentials (V1 FAILED this)
4. ✅ Session recording files created with real UUIDs (V1 FAILED this)
5. ✅ Recording playback works
6. ✅ Regular connections unaffected
7. ✅ No performance regression
8. ✅ No errors in logs after 100+ connections

## Next Steps After Successful Testing

1. **Update documentation:** Mark V2 as production-ready
2. **Monitor logs:** Watch for any unexpected errors over 24-48 hours
3. **Delete V1 files:** Remove old implementation after confidence in V2
4. **Update README:** Document V2 architecture and benefits

```bash
# After 48 hours of successful operation
cd /opt/guacamole-vault-extension
rm src/main/java/org/apache/guacamole/vault/VaultCredentialUserContext.java
rm NON_ADMIN_CONFIG_CACHING_FIX.md
git commit -m "Remove V1 implementation, V2 is stable"
```

Congratulations! You've successfully migrated to the V2 architecture! 🚀

