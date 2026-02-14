# Quick Reference: tbPAM Token Names

## Token Names Changed

| Old Token Name | New Token Name |
|----------------|----------------|
| `${guacamole_username}` | `${tbpam_username}` |
| `${guacamole_password}` | `${tbpam_password}` |

## What Changed

### ✅ Updated Files
- All Java source files (7 files)
- Build configuration (pom.xml)
- SQL example scripts (2 files)
- Deployment scripts (deploy.sh)
- All documentation files (17 files)

### ✅ Build Status
- Successfully compiled
- JAR file created: `/opt/guacamole-vault-extension/target/guacamole-vault-extension-1.6.0.jar` (303KB)
- No compilation errors

### ❌ Not Changed
- Guacamole server C code (unrelated internal variables)
- Configuration file `/etc/guacamole/guacamole.properties` (no changes needed)

## Quick Deployment

```bash
# 1. Build (already done)
cd /opt/guacamole-vault-extension
mvn clean package

# 2. Deploy
sudo cp target/guacamole-vault-extension-1.6.0.jar /etc/guacamole/extensions/
sudo chown tomcat:tomcat /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
sudo chmod 644 /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar

# 3. Restart
sudo systemctl restart tomcat9

# 4. Verify
sudo tail -50 /var/log/tomcat9/catalina.out | grep -i vault
```

## Database Update Required

Update existing connections to use new token names:

```sql
-- PostgreSQL
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_username}' 
WHERE parameter_name = 'username' 
  AND parameter_value = '${guacamole_username}';

UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_password}' 
WHERE parameter_name = 'password' 
  AND parameter_value = '${guacamole_password}';

-- Verify changes
SELECT 
    c.connection_name,
    cp.parameter_name,
    cp.parameter_value
FROM guacamole_connection c
JOIN guacamole_connection_parameter cp ON c.connection_id = cp.connection_id
WHERE cp.parameter_value LIKE '%tbpam%'
ORDER BY c.connection_name, cp.parameter_name;
```

## Creating New Connections

When creating new SSH connections, use the new tokens:

**GUI:** (via Guacamole web interface)
- Username: `${tbpam_username}`
- Password: `${tbpam_password}`

**SQL:**
```sql
INSERT INTO guacamole_connection (connection_name, protocol)
VALUES ('My Server', 'ssh');

INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (LAST_INSERT_ID(), 'hostname', '192.168.0.100'),
    (LAST_INSERT_ID(), 'port', '22'),
    (LAST_INSERT_ID(), 'username', '${tbpam_username}'),
    (LAST_INSERT_ID(), 'password', '${tbpam_password}');
```

## Testing Checklist

- [ ] Extension deployed to `/etc/guacamole/extensions/`
- [ ] Tomcat restarted
- [ ] Extension loaded (check logs for "Vault Credential Extension initialized")
- [ ] Database updated with new token names
- [ ] Admin user can connect using new tokens
- [ ] Non-admin user can connect using new tokens
- [ ] Credentials are fetched from vault successfully
- [ ] Session recordings work (if enabled)

## Troubleshooting

**Extension not loading:**
```bash
sudo tail -100 /var/log/tomcat9/catalina.out | grep -E "(ERROR|WARN|vault)"
```

**Tokens not being detected:**
```bash
# Check database
SELECT parameter_name, parameter_value 
FROM guacamole_connection_parameter 
WHERE parameter_value LIKE '%tbpam%';

# Verify exact format (must include ${})
# Correct: ${tbpam_username}
# Wrong: $tbpam_username or {tbpam_username}
```

**Vault API not being called:**
```bash
# Check vault broker configuration
grep vault /etc/guacamole/guacamole.properties

# Test vault broker directly
curl -X POST 'http://192.168.0.183:8000/linux-creds?ip=192.168.0.183' \
  -H 'X-API-Key: Jigar@926'
```

## Support Files

- Complete details: `TOKEN_RENAME_CHANGES.md`
- Extension documentation: `README.md`
- Testing guide: `TESTING_GUIDE.md`
- Quick setup: `QUICKSTART.md`
