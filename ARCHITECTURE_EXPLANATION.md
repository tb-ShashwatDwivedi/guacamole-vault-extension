# Architecture Explanation: How Token Resolution Works in Guacamole

## The Problem

After installing the vault extension, two critical issues occurred:

1. **Non-admin users cannot connect** with Vault-based credentials
2. **Session recording stops working** - `${HISTORY_UUID}` and other parameters are not substituted

## Understanding Guacamole's Token Resolution Flow

### Standard Flow (Without Vault Extension)

```
┌─────────────────────────────────────────────────────────────────┐
│ 1. User clicks "Connect"                                         │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 2. Connection.connect(info, tokens) called                       │
│    - tokens = {} (initially empty or with basic tokens)          │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 3. TokenInjectingUserContext intercepts                          │
│    - Calls addTokens(connection, tokens)                         │
│    - Adds extension-specific tokens to the map                   │
│    - Example: tokens.put("HISTORY_UUID", uuid.toString())        │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 4. AbstractGuacamoleTunnelService (JDBC Auth Provider)           │
│    - Adds more tokens: HISTORY_UUID, JDBC_DATE_TOKEN, etc.       │
│    - Creates TokenFilter with ALL tokens                         │
│    - Calls tokenFilter.filterValues(config.getParameters())      │
│    - Substitutes ALL ${TOKEN} patterns in config                 │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 5. ConfiguredGuacamoleSocket created with substituted config     │
│    - All tokens replaced with actual values                      │
│    - Connection established to guacd                             │
└─────────────────────────────────────────────────────────────────┘
```

### Broken Flow (Original Vault Extension)

```
┌─────────────────────────────────────────────────────────────────┐
│ 1. User clicks "Connect"                                         │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 2. VaultCredentialConnection.connect() intercepts                │
│    - Detects ${tbpam_username} and ${tbpam_password}     │
│    - Fetches credentials from Vault API                          │
│    - Adds to tokens: tokens.put("tbpam_username", "admin")   │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 3. Creates TokenFilter and substitutes tokens                    │
│    - tokenFilter.filterValues(config.getParameters())            │
│    - Substitutes ${tbpam_username} ✅                         │
│    - CANNOT substitute ${HISTORY_UUID} ❌ (not in tokens map)    │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 4. createTunnelWithConfig() - BYPASSES JDBC TUNNEL SERVICE ❌    │
│    - AbstractGuacamoleTunnelService NEVER RUNS                   │
│    - HISTORY_UUID is NEVER ADDED to tokens                       │
│    - Recording parameters remain as ${HISTORY_UUID} (literal)    │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 5. Connection sent to guacd with unsubstituted recording params  │
│    - recording-path: /recordings/${HISTORY_UUID} (literal) ❌    │
│    - Recording FAILS                                             │
└─────────────────────────────────────────────────────────────────┘
```

## The Correct Architecture: Extending TokenInjectingUserContext

### How Official Guacamole Vault Extension Works

Apache Guacamole's official vault extensions (KSM, CyberArk) use this pattern:

```java
public class VaultUserContext extends TokenInjectingUserContext {
    
    @Override
    protected void addTokens(Connection connection, Map<String, String> tokens) 
            throws GuacamoleException {
        
        // 1. Get connection configuration (with privileged access if needed)
        GuacamoleConfiguration config = getConnectionConfiguration(connection);
        
        // 2. Fetch secrets from vault based on connection parameters
        String hostname = config.getParameter("hostname");
        VaultCredential credential = vaultService.fetchCredentials(hostname);
        
        // 3. ADD credentials as tokens (NOT substitute directly)
        tokens.put("VAULT_USERNAME", credential.getUsername());
        tokens.put("VAULT_PASSWORD", credential.getPassword());
        
        // 4. Let Guacamole's standard flow handle substitution
        //    The connection proceeds to AbstractGuacamoleTunnelService
        //    which adds HISTORY_UUID and other tokens, then applies
        //    TokenFilter to substitute ALL tokens
    }
}
```

**Key Points:**
- ✅ Extends `TokenInjectingUserContext`
- ✅ Overrides `addTokens()` instead of `connect()`
- ✅ Adds vault credentials to tokens map
- ✅ Does NOT create tunnels manually
- ✅ Lets Guacamole handle the rest of the flow

## Fixed Flow (Corrected Vault Extension)

```
┌─────────────────────────────────────────────────────────────────┐
│ 1. User clicks "Connect"                                         │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 2. TokenInjectingConnection.connect() wrapper                    │
│    - Calls addTokens(connection, tokens)                         │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 3. VaultUserContext.addTokens(connection, tokens) ✅              │
│    - Gets connection config with privileged access               │
│    - Detects ${tbpam_username} in config                     │
│    - Fetches credentials from Vault API                          │
│    - tokens.put("tbpam_username", "admin")                   │
│    - tokens.put("tbpam_password", "secret123")               │
│    - Returns control to standard flow                            │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 4. Connection flows to underlying JDBC connection                │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 5. AbstractGuacamoleTunnelService (JDBC) ✅                       │
│    - Adds HISTORY_UUID token: uuid.toString()                    │
│    - Adds other system tokens (JDBC_DATE_TOKEN, etc.)            │
│    - Creates TokenFilter with ALL tokens (vault + system)        │
│    - tokenFilter.filterValues(config.getParameters())            │
│    - Substitutes ALL tokens:                                     │
│      * ${tbpam_username} → admin ✅                           │
│      * ${tbpam_password} → secret123 ✅                       │
│      * ${HISTORY_UUID} → abc-123-def-456 ✅                       │
└────────────────────────────┬────────────────────────────────────┘
                             │
                             ▼
┌─────────────────────────────────────────────────────────────────┐
│ 6. ConfiguredGuacamoleSocket with fully substituted config ✅     │
│    - recording-path: /recordings/abc-123-def-456                 │
│    - username: admin                                             │
│    - password: secret123                                         │
│    - Recording WORKS! ✅                                          │
└─────────────────────────────────────────────────────────────────┘
```

## Handling Non-Admin Users

### The Permission Issue

Guacamole's JDBC authentication provider filters connection parameters based on permissions:

```java
// From ConnectionService.java
public Map<String, String> retrieveParameters(ModeledAuthenticatedUser user, 
                                                String identifier) {
    // Only return parameters if user has UPDATE permission
    boolean hasPermission = hasObjectPermission(user, identifier, 
                                                 ObjectPermission.Type.UPDATE);
    
    if (hasPermission) {
        // Return full parameter map with tokens
    }
    
    return parameterMap; // Empty for non-admin users!
}
```

### Solution: Privileged Configuration Access

The official vault extension handles this using `getPrivileged()`:

```java
private GuacamoleConfiguration getConnectionConfiguration(Connection connection)
        throws GuacamoleException {
    
    String identifier = connection.getIdentifier();
    
    // Obtain privileged access to parameters
    UserContext privilegedContext = getPrivileged();
    if (privilegedContext != null) {
        Connection privilegedConnection = 
            privilegedContext.getConnectionDirectory().get(identifier);
        
        if (privilegedConnection != null) {
            return privilegedConnection.getConfiguration(); // Has all parameters!
        }
    }
    
    // Fallback to unprivileged access
    return connection.getConfiguration();
}
```

**Why this works:**
- `getPrivileged()` returns a `UserContext` with admin-level access (if supported by the auth provider)
- The JDBC auth provider implements this and returns a privileged context
- Configuration retrieved through privileged context includes ALL parameters, including tokens
- This is secure because:
  - The config is only used server-side in `addTokens()`
  - Real credentials are fetched from Vault and never stored
  - The GUI and REST API still enforce permission checks
  - Non-admin users never see the tokens or real credentials

## Security Model

### What Non-Admin Users See

**GUI / REST API** (permission-enforced):
```
Connection Settings: [Access Denied - No UPDATE permission]
```

**Server-Side Token Resolution** (privileged access for extensions):
```java
// Extension can read tokens to determine which vault secrets to fetch
config.getParameter("username") → "${tbpam_username}"
config.getParameter("password") → "${tbpam_password}"

// Extension fetches credentials from Vault
vaultService.fetchCredentials(...) → {username: "admin", password: "secret"}

// Extension adds to tokens map (server-side only)
tokens.put("tbpam_username", "admin")
tokens.put("tbpam_password", "secret")

// Guacamole applies TokenFilter and establishes connection
// Real credentials are used but never exposed to user
```

### Why This Is Secure

1. **Token placeholders are not sensitive**: `${tbpam_username}` reveals nothing
2. **Real credentials never stored**: Only fetched at connection time from Vault
3. **Privileged access is server-side only**: Never sent to browser
4. **REST API still enforces permissions**: Non-admin can't query connection parameters
5. **Audit trail in Vault**: Every credential fetch is logged in Vault

## Benefits of Correct Architecture

| Aspect | Old Approach (Manual Tunnels) | New Approach (TokenInjectingUserContext) |
|--------|------------------------------|------------------------------------------|
| **Complexity** | ~500 lines of code | ~150 lines of code |
| **Token Support** | Only vault tokens | ALL tokens (vault + recording + system) |
| **Non-Admin Users** | Required caching workaround | Works automatically with privileged access |
| **Recording** | ❌ Broken | ✅ Works |
| **Compatibility** | Custom, fragile | Standard Guacamole pattern |
| **Maintainability** | Hard to maintain | Easy to maintain |
| **Extension Order** | Must load after JDBC | Works with any order |

## Implementation Changes Required

### 1. Refactor VaultCredentialUserContext

**Before:**
```java
public class VaultCredentialUserContext extends DelegatingUserContext {
    @Override
    public Directory<Connection> getConnectionDirectory() {
        // Wrap all connections
    }
    
    private static class VaultCredentialConnection implements Connection {
        @Override
        public GuacamoleTunnel connect(...) {
            // Manually create tunnel ❌
        }
    }
}
```

**After:**
```java
public class VaultCredentialUserContext extends TokenInjectingUserContext {
    
    @Override
    protected void addTokens(Connection connection, Map<String, String> tokens) {
        // Get config with privileged access
        GuacamoleConfiguration config = getConnectionConfiguration(connection);
        
        // Check for vault tokens
        if (hasVaultTokens(config)) {
            // Fetch from vault
            VaultCredential cred = vaultService.fetchCredentials(...);
            
            // Add to tokens map
            tokens.put("tbpam_username", cred.getUsername());
            tokens.put("tbpam_password", cred.getPassword());
        }
    }
    
    private GuacamoleConfiguration getConnectionConfiguration(Connection conn) {
        // Use privileged access for non-admin users
        UserContext privileged = getPrivileged();
        if (privileged != null) {
            Connection privilegedConn = privileged.getConnectionDirectory().get(conn.getIdentifier());
            if (privilegedConn != null) {
                return privilegedConn.getConfiguration();
            }
        }
        return conn.getConfiguration();
    }
}
```

### 2. Remove Manual Tunnel Creation

Delete:
- `VaultCredentialConnection` wrapper class
- `VaultCredentialConnectionDirectory` wrapper class
- `VaultCredentialConnectionGroup` wrapper class
- `createTunnelWithConfig()` method

The standard Guacamole flow handles everything!

### 3. Update ConnectionParameterTokenService

No longer needs `processConfiguration()` method that manually substitutes tokens. Only needs helper methods:
- `hasVaultTokens()` - Check if config contains vault token placeholders
- `extractIpAddress()` - Extract IP from hostname for vault lookup

## Testing Checklist

After implementing the fix:

### ✅ Test 1: Vault Credentials Work for Admin Users
```sql
-- Set up connection with vault tokens
UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_username}' 
WHERE parameter_name = 'username';

UPDATE guacamole_connection_parameter 
SET parameter_value = '${tbpam_password}' 
WHERE parameter_name = 'password';
```
- [ ] Admin user can connect
- [ ] Credentials fetched from Vault
- [ ] Connection succeeds

### ✅ Test 2: Vault Credentials Work for Non-Admin Users
- [ ] Non-admin user (with READ permission on connection) can connect
- [ ] Credentials fetched from Vault
- [ ] Connection succeeds
- [ ] User cannot view connection settings (as expected)

### ✅ Test 3: Session Recording Works
```sql
-- Set up recording parameters
UPDATE guacamole_connection_parameter 
SET parameter_value = '/recordings/${HISTORY_UUID}' 
WHERE parameter_name = 'recording-path';

UPDATE guacamole_connection_parameter 
SET parameter_value = 'session-${HISTORY_UUID}' 
WHERE parameter_name = 'recording-name';
```
- [ ] Recording file is created
- [ ] File path contains actual UUID, not `${HISTORY_UUID}` literal
- [ ] Recording playback works

### ✅ Test 4: Other Tokens Work
- [ ] `${GUAC_USERNAME}` is substituted
- [ ] `${GUAC_DATE}` is substituted
- [ ] Other extensions' custom tokens work

### ✅ Test 5: Non-Vault Connections Unaffected
- [ ] Connections without vault tokens work normally
- [ ] No performance regression
- [ ] Recording still works for regular connections

## Conclusion

The original vault extension implementation was architecturally incorrect because it:

1. **Bypassed Guacamole's tunnel service** by creating tunnels directly
2. **Missed system tokens** like `HISTORY_UUID` that are added later in the flow
3. **Required complex workarounds** for non-admin users

The corrected implementation:

1. **Extends TokenInjectingUserContext** following the standard Guacamole pattern
2. **Uses privileged configuration access** for non-admin users
3. **Adds vault credentials as tokens** and lets Guacamole handle substitution
4. **Works with ALL tokens** including recording, system, and custom tokens
5. **Is simpler and more maintainable** (~70% less code)

This architecture is the same pattern used by Apache Guacamole's official vault extensions (KSM, CyberArk) and is the recommended approach for any extension that needs to inject dynamic values into connection parameters.

