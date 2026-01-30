# Guacamole Vault Extension - Testing Guide

## ✅ Current Status

Based on your logs, the extension is **successfully loaded**:

```
07:06:52.358 INFO o.a.g.vault.VaultCredentialService - VaultCredentialService initialized with broker URL: http://192.168.0.184:8000/linux-creds
```

**Deployment Status:**
- ✅ Extension JAR deployed to `/etc/guacamole/extensions/`
- ✅ Configuration added to `guacamole.properties`
- ✅ Credential broker running at `http://192.168.0.184:8000`
- ✅ Extension loaded successfully on Guacamole startup
- ✅ Debug logging enabled in `/etc/guacamole/logback.xml`

---

## 🧪 Testing Steps

### Step 1: Store Test Credentials in Vault

First, store credentials for a test server in Vault:

```bash
# Example: Store credentials for server 192.168.0.183
vault kv put secret/linux/192.168.0.183 \
  username="your-ssh-username" \
  password="your-ssh-password"

# Verify the credentials were stored
vault kv get secret/linux/192.168.0.183
```

**Expected output:**
```
====== Data ======
Key         Value
---         -----
password    your-ssh-password
username    your-ssh-username
```

### Step 2: Test Credential Broker Directly

Test that the broker can fetch credentials:

```bash
curl -X POST "http://192.168.0.184:8000/linux-creds?ip=192.168.0.183" \
     -H "X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5"
```

**Expected response:**
```json
{
  "username": "your-ssh-username",
  "password": "your-ssh-password",
  "port": 22,
  "ttl": 3600
}
```

### Step 3: Create a Test Connection in Guacamole

#### Option A: Via Web UI

1. Log into Guacamole web interface
2. Go to **Settings** → **Connections** → **New Connection**
3. Fill in the form:

   **Basic Settings:**
   - **Name:** `Test Vault Server - 192.168.0.183`
   - **Location:** (leave as default)
   - **Protocol:** `SSH`

   **Parameters:**
   - **Hostname:** `192.168.0.183`
   - **Port:** `22`
   - **Username:** `${guacamole_username}` ← **Use this exact token!**
   - **Password:** `${guacamole_password}` ← **Use this exact token!**

4. Click **Save**

#### Option B: Via SQL (PostgreSQL)

```sql
-- Connect to your database
\c tbpam

-- Insert the connection
INSERT INTO guacamole_connection (connection_name, protocol, parent_id)
VALUES ('Test Vault Server - 192.168.0.183', 'ssh', NULL)
RETURNING connection_id;

-- Use the returned connection_id (e.g., 42) in the next queries
-- Replace {CONNECTION_ID} with the actual ID

-- Insert connection parameters with vault tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    ({CONNECTION_ID}, 'hostname', '192.168.0.183'),
    ({CONNECTION_ID}, 'port', '22'),
    ({CONNECTION_ID}, 'username', '${guacamole_username}'),
    ({CONNECTION_ID}, 'password', '${guacamole_password}');

-- Grant permission to guacadmin user
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT e.entity_id, {CONNECTION_ID}, 'READ'
FROM guacamole_entity e
JOIN guacamole_user u ON e.entity_id = u.entity_id
WHERE u.username = 'guacadmin';
```

### Step 4: Test the Connection

1. **In Guacamole UI**, find your new connection: "Test Vault Server - 192.168.0.183"
2. **Click on it** to connect
3. **Watch the logs** in real-time:

```bash
sudo tail -f /var/log/guacamole/guacamole.log | grep -i vault
```

**Expected log output:**
```
DEBUG o.a.g.vault.ConnectionParameterTokenService - Processing vault tokens for connection: ...
INFO  o.a.g.vault.VaultCredentialService - Fetching credentials from Vault broker for IP: 192.168.0.183
INFO  o.a.g.vault.VaultCredentialService - Successfully fetched credentials for IP: 192.168.0.183 (username: your-ssh-username)
DEBUG o.a.g.vault.ConnectionParameterTokenService - Successfully substituted vault tokens for IP: 192.168.0.183
```

4. **SSH connection should succeed** and you should see the remote terminal

---

## 🔍 Troubleshooting

### Connection Fails

#### Check 1: Verify Tokens in Database
```sql
-- Check if tokens are stored correctly
SELECT c.connection_name, cp.parameter_name, cp.parameter_value
FROM guacamole_connection c
JOIN guacamole_connection_parameter cp ON c.connection_id = cp.connection_id
WHERE c.connection_name LIKE '%Vault%'
ORDER BY c.connection_id, cp.parameter_name;
```

**Expected output:**
```
        connection_name         | parameter_name |    parameter_value
--------------------------------+----------------+-------------------------
 Test Vault Server - 192.168... | hostname       | 192.168.0.183
 Test Vault Server - 192.168... | password       | ${guacamole_password}
 Test Vault Server - 192.168... | port           | 22
 Test Vault Server - 192.168... | username       | ${guacamole_username}
```

#### Check 2: Test Broker Manually
```bash
curl -v -X POST "http://192.168.0.184:8000/linux-creds?ip=192.168.0.183" \
     -H "X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5"
```

#### Check 3: View Detailed Logs
```bash
# All Vault extension logs
sudo tail -100 /var/log/guacamole/guacamole.log | grep vault

# Tomcat catalina logs
sudo tail -100 /var/log/tomcat9/catalina.out | grep vault

# Real-time monitoring
sudo tail -f /var/log/guacamole/guacamole.log
```

#### Check 4: Verify Credentials in Vault
```bash
# Check if credentials exist for the IP
vault kv get secret/linux/192.168.0.183

# List all Linux credentials
vault kv list secret/linux/
```

### Common Issues

#### Issue: "Failed to connect to Vault broker"
**Solution:** Check if broker is running:
```bash
curl http://192.168.0.184:8000/health
```

#### Issue: "Vault broker returned error code: 401"
**Solution:** API key mismatch
- Check `/etc/guacamole/guacamole.properties` → `vault-broker-api-key`
- Check `/etc/vault-broker/config.json` → `BROKER_API_KEY`
- They must match exactly

#### Issue: "No Linux creds found for this IP" (404)
**Solution:** Credentials not stored in Vault
```bash
# Store credentials
vault kv put secret/linux/{IP_ADDRESS} \
  username="ssh-user" \
  password="ssh-password"
```

#### Issue: Tokens not being replaced
**Solution:** Check exact token format
- Must be exactly: `${guacamole_username}` and `${guacamole_password}`
- Case-sensitive
- No spaces
- Use curly braces `{}` not parentheses

---

## 📊 Verification Checklist

- [ ] Extension JAR exists at `/etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar`
- [ ] Configuration added to `/etc/guacamole/guacamole.properties`
- [ ] Credential broker running and accessible
- [ ] Credentials stored in Vault at `secret/linux/{IP}`
- [ ] Test connection created with `${guacamole_username}` and `${guacamole_password}` tokens
- [ ] Extension initialization message in logs
- [ ] Debug logging enabled in `/etc/guacamole/logback.xml`
- [ ] Connection succeeds and SSH session opens

---

## 🎯 Expected Behavior

### What Happens When You Connect:

1. **User clicks connection** in Guacamole UI
2. **Extension detects tokens** `${guacamole_username}` and `${guacamole_password}`
3. **Extension extracts IP** from hostname parameter (192.168.0.183)
4. **Extension calls broker:**
   ```
   POST http://192.168.0.184:8000/linux-creds?ip=192.168.0.183
   Header: X-API-Key: hvs.HJmpsdYQ3xYwcphH8nTbQ6J5
   ```
5. **Broker authenticates** with Vault using AppRole
6. **Broker fetches** credentials from `secret/linux/192.168.0.183`
7. **Broker returns** real username and password
8. **Extension substitutes** tokens with real credentials
9. **Guacamole connects** to SSH server with real credentials
10. **User sees** SSH terminal (without ever knowing the real credentials!)

---

## 📝 What's in the Database?

```sql
-- View what's actually stored (no real credentials!)
SELECT 
    c.connection_name,
    cp_host.parameter_value AS hostname,
    cp_user.parameter_value AS username,
    cp_pass.parameter_value AS password
FROM guacamole_connection c
LEFT JOIN guacamole_connection_parameter cp_host 
    ON c.connection_id = cp_host.connection_id 
    AND cp_host.parameter_name = 'hostname'
LEFT JOIN guacamole_connection_parameter cp_user 
    ON c.connection_id = cp_user.connection_id 
    AND cp_user.parameter_name = 'username'
LEFT JOIN guacamole_connection_parameter cp_pass 
    ON c.connection_id = cp_pass.connection_id 
    AND cp_pass.parameter_name = 'password'
WHERE c.protocol = 'ssh'
ORDER BY c.connection_name;
```

**Example output:**
```
        connection_name         |    hostname     |       username         |        password
--------------------------------+-----------------+------------------------+-------------------------
 Test Vault Server - 192.168... | 192.168.0.183   | ${guacamole_username} | ${guacamole_password}
```

**Notice:** Only tokens are stored, not real credentials! 🔒

---

## 🎉 Success Indicators

You'll know it's working when:

1. ✅ Log shows: `VaultCredentialService initialized with broker URL`
2. ✅ Connection with tokens appears in Guacamole UI
3. ✅ Clicking connection shows credential fetch in logs
4. ✅ SSH session opens successfully
5. ✅ No real credentials stored in database (only tokens)

---

## 📞 Getting Help

If you encounter issues:

1. Check logs: `/var/log/guacamole/guacamole.log`
2. Test broker: `curl http://192.168.0.184:8000/linux-creds?ip=...`
3. Verify tokens in database (SQL query above)
4. Check Vault credentials exist
5. Confirm API keys match

---

## 🔐 Security Notes

**What's Protected:**
- ✅ Credentials never stored in Guacamole database
- ✅ Credentials fetched in real-time from Vault
- ✅ Short-lived credential access (TTL-based)
- ✅ Vault audit trail of all credential access
- ✅ Centralized credential rotation via Vault

**What's in the Database:**
- Tokens: `${guacamole_username}` and `${guacamole_password}`
- Hostnames: IP addresses (not sensitive)
- Connection metadata

**Result:** Database compromise does NOT leak credentials! 🛡️
