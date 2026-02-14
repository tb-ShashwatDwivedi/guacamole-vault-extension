# Token Rename Changes Summary

## Date
February 14, 2026

## Overview
Changed vault credential tokens from `${guacamole_username}` and `${guacamole_password}` to `${tbpam_username}` and `${tbpam_password}` throughout the entire vault extension codebase.

## Changes Made

### 1. Java Source Files

#### `/src/main/java/org/apache/guacamole/vault/ConnectionParameterTokenService.java`
- Updated `USERNAME_TOKEN` constant from `"${guacamole_username}"` to `"${tbpam_username}"`
- Updated `PASSWORD_TOKEN` constant from `"${guacamole_password}"` to `"${tbpam_password}"`
- Updated class documentation comments

#### `/src/main/java/org/apache/guacamole/vault/VaultCredentialUserContextV2.java`
- Updated token names in `addTokens()` method:
  - `tokens.put("guacamole_username", ...)` → `tokens.put("tbpam_username", ...)`
  - `tokens.put("guacamole_password", ...)` → `tokens.put("tbpam_password", ...)`
- Updated documentation comments referencing the tokens

#### `/src/main/java/org/apache/guacamole/vault/VaultCredentialUserContext.java`
- Updated token names in `connect()` method:
  - `tokens.put("guacamole_username", ...)` → `tokens.put("tbpam_username", ...)`
  - `tokens.put("guacamole_password", ...)` → `tokens.put("tbpam_password", ...)`
- Updated documentation comments

#### `/src/main/java/org/apache/guacamole/vault/VaultCredentialAuthenticationProvider.java`
- Updated class documentation comments

### 2. Build Configuration

#### `pom.xml`
- Updated project description to reflect new token names

### 3. SQL Example Scripts

#### `/sql/mysql-example.sql`
- Updated all connection parameter examples from `${guacamole_username}` to `${tbpam_username}`
- Updated all connection parameter examples from `${guacamole_password}` to `${tbpam_password}`

#### `/sql/postgresql-example.sql`
- Updated all connection parameter examples from `${guacamole_username}` to `${tbpam_username}`
- Updated all connection parameter examples from `${guacamole_password}` to `${tbpam_password}`

### 4. Deployment Scripts

#### `deploy.sh`
- Updated example output showing the new token names

### 5. Documentation Files

Updated all occurrences of token names in the following documentation files:
- `README.md`
- `START_HERE.md`
- `IMPLEMENTATION_COMPLETE.md`
- `COMPLETE_SOLUTION_SUMMARY.md`
- `README_V2.md`
- `TESTING_INSTRUCTIONS_V2.md`
- `MIGRATION_TO_V2.md`
- `ARCHITECTURE_EXPLANATION.md`
- `PARAMETER_RESOLUTION_ANALYSIS.md`
- `MIGRATION_GUIDE.md`
- `NON_ADMIN_CONFIG_CACHING_FIX.md`
- `DEPLOYMENT_STATUS.md`
- `NON_ADMIN_USER_FIX.md`
- `SECURITY_FIX_EXPLANATION.md`
- `TESTING_GUIDE.md`
- `QUICKSTART.md`
- `PROJECT_SUMMARY.md`

All references to:
- `${guacamole_username}` → `${tbpam_username}`
- `${guacamole_password}` → `${tbpam_password}`
- `tokens.put("guacamole_username", ...)` → `tokens.put("tbpam_username", ...)`
- `tokens.put("guacamole_password", ...)` → `tokens.put("tbpam_password", ...)`

## Files NOT Changed

### Guacamole Server C Code
The following files in `/opt/guacamole-server-1.6.0/` were NOT changed as they contain unrelated internal variables:
- `src/protocols/ssh/ssh.c`
- `src/protocols/ssh/settings.c`
- `src/protocols/ssh/settings.h`
- `src/protocols/ssh/command-acl.c`
- `src/protocols/ssh/command-acl.h`

These files use `guacamole_username` as a C struct member variable for SSH command ACL functionality, which is completely separate from the vault token substitution feature.

## Build Verification

The extension was successfully built after all changes:
```bash
cd /opt/guacamole-vault-extension
mvn clean package
```

**Build Status:** ✅ SUCCESS

**Output JAR:** `/opt/guacamole-vault-extension/target/guacamole-vault-extension-1.6.0.jar`

## Next Steps

### 1. Update Database Connection Parameters
Update all existing SSH connections in your Guacamole database to use the new token names:

**PostgreSQL:**
```sql
-- Update username parameters
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_username}' 
WHERE parameter_name = 'username' 
  AND parameter_value = '${guacamole_username}';

-- Update password parameters
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_password}' 
WHERE parameter_name = 'password' 
  AND parameter_value = '${guacamole_password}';
```

**MySQL:**
```sql
-- Update username parameters
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_username}' 
WHERE parameter_name = 'username' 
  AND parameter_value = '${guacamole_username}';

-- Update password parameters
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_password}' 
WHERE parameter_name = 'password' 
  AND parameter_value = '${guacamole_password}';
```

### 2. Deploy the Updated Extension
```bash
sudo cp target/guacamole-vault-extension-1.6.0.jar /etc/guacamole/extensions/
sudo chown tomcat:tomcat /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
sudo chmod 644 /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
sudo systemctl restart tomcat9
```

### 3. Verify Extension Loaded
```bash
sudo tail -50 /var/log/tomcat9/catalina.out | grep -i vault
```

Look for: `Vault Credential Extension initialized`

### 4. Test Connections
1. Test admin user connecting to an SSH asset with `${tbpam_username}` and `${tbpam_password}`
2. Test non-admin user connecting to the same asset
3. Verify credentials are fetched from vault successfully
4. Check logs for any errors

### 5. Monitor Logs
```bash
sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault
```

## Configuration Reference

Your `guacamole.properties` doesn't need any changes. The vault configuration remains the same:

```properties
vault-broker-url: http://192.168.0.183:8000/linux-creds
vault-broker-api-key: Jigar@926
vault-broker-connection-timeout: 5000
vault-broker-read-timeout: 10000
vault-broker-cache-enabled: false
```

## Usage Example

When creating or editing SSH connections, use the new token names:

**Username field:** `${tbpam_username}`
**Password field:** `${tbpam_password}`

The extension will automatically:
1. Detect these tokens in the connection parameters
2. Extract the IP address from the hostname
3. Fetch credentials from the vault broker API
4. Substitute the tokens with real credentials at connection time

## Testing

To verify the changes work correctly:

1. **Create Test Connection:**
   ```sql
   INSERT INTO guacamole_connection (connection_name, protocol, parent_id)
   VALUES ('Test tbPAM Server', 'ssh', NULL);
   
   INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
   VALUES 
       (LAST_INSERT_ID(), 'hostname', '192.168.0.183'),
       (LAST_INSERT_ID(), 'port', '22'),
       (LAST_INSERT_ID(), 'username', '${tbpam_username}'),
       (LAST_INSERT_ID(), 'password', '${tbpam_password}');
   ```

2. **Connect to the test connection** and verify:
   - Extension detects the tokens
   - Vault API is called
   - Credentials are fetched
   - Connection succeeds

3. **Check logs** for confirmation:
   ```bash
   sudo tail -100 /var/log/tomcat9/catalina.out | grep -E "(Vault tokens detected|Successfully added vault credential tokens)"
   ```

## Rollback Procedure

If you need to revert to the old token names:

1. Keep a backup of the old JAR file
2. Restore the backup:
   ```bash
   sudo cp /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar.backup /etc/guacamole/extensions/guacamole-vault-extension-1.6.0.jar
   sudo systemctl restart tomcat9
   ```
3. Revert database changes using the opposite SQL commands

## Support

For issues or questions, refer to:
- `README.md` - Complete extension documentation
- `TESTING_GUIDE.md` - Detailed testing instructions
- `QUICKSTART.md` - Quick setup guide
- Logs: `/var/log/tomcat9/catalina.out`
