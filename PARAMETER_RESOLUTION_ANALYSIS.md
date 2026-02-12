# Parameter Resolution Analysis: Vault Extension Issues

## Executive Summary

The Guacamole Vault extension currently **breaks Guacamole's standard parameter token substitution system**, causing issues with:
- Session recording parameters (`${HISTORY_UUID}`, `${HISTORY_PATH}`)
- Other built-in tokens (`${GUAC_USERNAME}`, `${GUAC_DATE}`, etc.)
- Non-admin user access (partially addressed by configuration caching)

**Root Cause:** The extension bypasses Guacamole's standard connection flow and `TokenFilter` mechanism, implementing its own direct parameter substitution that only handles `${guacamole_username}` and `${guacamole_password}`.

## How Guacamole's Parameter Resolution Works

### 1. Token Injection Architecture

Guacamole uses a **decorator pattern** for token injection:

```
┌─────────────────────────────────────────────────────────────┐
│ Extension's AuthenticationProvider                           │
│   └─> decorate(UserContext)                                  │
│         └─> Returns: TokenInjectingUserContext               │
│                └─> Wraps all connections                      │
│                     └─> TokenInjectingConnection              │
└─────────────────────────────────────────────────────────────┘
```

**Key Classes:**
- `TokenInjectingUserContext` - Wraps UserContext, adds tokens to connections
- `TokenInjectingConnection` - Overrides `connect()` to inject tokens into the `tokens` parameter
- `TokenFilter` - Performs actual `${TOKEN_NAME}` substitution in configuration parameters

### 2. Standard Connection Flow

```java
// 1. Extension provides tokens via TokenInjectingConnection
public GuacamoleTunnel connect(GuacamoleClientInformation info, 
                               Map<String, String> tokens) {
    tokens.put("HISTORY_UUID", uuid.toString());
    tokens.put("HISTORY_PATH", "/var/guacamole/recordings");
    tokens.put("guacamole_username", "fetchedFromVault");
    tokens.put("guacamole_password", "fetchedFromVault");
    
    return super.connect(info, tokens); // Pass to underlying connection
}

// 2. JDBC tunnel service receives these tokens
// From AbstractGuacamoleTunnelService.java:544-549
TokenFilter tokenFilter = new TokenFilter();
tokenFilter.setTokens(tokens);

// 3. TokenFilter substitutes ALL ${TOKEN} patterns in configuration
tokenFilter.filterValues(config.getParameters());

// 4. ConfiguredGuacamoleSocket created with fully substituted config
ConfiguredGuacamoleSocket socket = new ConfiguredGuacamoleSocket(
    getUnconfiguredGuacamoleSocket(...), config, info);
```

**Critical Point:** Token substitution happens in the `AbstractGuacamoleTunnelService` (JDBC auth provider), NOT in individual extensions. Extensions just provide token values.

### 3. Example: History Recording Extension

```java
// From HistoryUserContext.java
public class HistoryUserContext extends TokenInjectingUserContext {
    
    @Override
    protected Map<String, String> getTokens(Connection connection) {
        return Collections.singletonMap("HISTORY_PATH",
            HistoryAuthenticationProvider.getRecordingSearchPath().getAbsolutePath());
    }
}
```

The extension:
1. ✅ Extends `TokenInjectingUserContext`
2. ✅ Provides token VALUE (the actual path)
3. ✅ Does NOT substitute `${HISTORY_PATH}` in configuration itself
4. ✅ Lets Guacamole's `TokenFilter` handle substitution

Connection configuration in database:
```
recording-path: /recordings/${HISTORY_UUID}
recording-name: session-${HISTORY_UUID}
```

When user connects:
- Extension adds `HISTORY_UUID` token with actual UUID value
- `TokenFilter` substitutes `${HISTORY_UUID}` everywhere it appears
- Final config sent to guacd: `recording-path: /recordings/abc-123-def-456`

## How the Vault Extension Currently Works (BROKEN)

### Current Implementation

```java
// From VaultCredentialUserContext.java:287-323
@Override
public GuacamoleTunnel connect(GuacamoleClientInformation info,
                                Map<String, String> tokens) {
    
    GuacamoleConfiguration originalConfig = cachedConfig;
    
    if (!tokenService.hasVaultTokens(originalConfig)) {
        return connection.connect(info, tokens); // Pass through
    }
    
    // ❌ PROBLEM: Creates new config with substituted credentials
    GuacamoleConfiguration substitutedConfig = 
        tokenService.processConfiguration(originalConfig, vaultService);
    
    // ❌ PROBLEM: Bypasses standard connection flow
    return createTunnelWithConfig(substitutedConfig, info);
}

// From ConnectionParameterTokenService.java:87-100
Map<String, String> newParameters = new HashMap<>();
for (Map.Entry<String, String> entry : parameters.entrySet()) {
    String value = entry.getValue();
    if (value != null) {
        // ❌ ONLY substitutes vault tokens
        value = value.replace(USERNAME_TOKEN, credential.getUsername());
        value = value.replace(PASSWORD_TOKEN, credential.getPassword());
    }
    newParameters.put(key, value);
}
```

### What Goes Wrong

**Scenario:** Connection configured with:
```
hostname: 192.168.1.100
username: ${guacamole_username}
password: ${guacamole_password}
recording-path: /recordings/${HISTORY_UUID}
recording-name: ${HISTORY_UUID}
```

**Current Flow:**
1. Vault extension intercepts `connect()`
2. Fetches credentials from Vault: `username="admin"`, `password="secret123"`
3. Creates new config with **manual string replacement**:
   ```
   username: admin
   password: secret123
   recording-path: /recordings/${HISTORY_UUID}  ← NOT SUBSTITUTED
   recording-name: ${HISTORY_UUID}              ← NOT SUBSTITUTED
   ```
4. Creates `ConfiguredGuacamoleSocket` **directly**, bypassing `AbstractGuacamoleTunnelService`
5. Socket sends config to guacd with **unsubstituted** `${HISTORY_UUID}` tokens
6. guacd tries to create recording at path `/recordings/${HISTORY_UUID}` (literal)
7. ❌ Recording fails (invalid path)

**Other Broken Tokens:**
- `${GUAC_USERNAME}` - Current Guacamole username
- `${GUAC_DATE}` - Current date
- `${GUAC_TIME}` - Current time
- `${CONNECTION_NAME}` - Connection display name
- Any custom tokens from other extensions

## Why Admin vs Non-Admin Users Have Different Behavior

### Permission-Based Parameter Filtering

From JDBC authentication provider:
```java
// guacamole-auth-jdbc/.../ConnectionService.java
public Map<String, String> retrieveParameters(ModeledAuthenticatedUser user, 
                                                String identifier) {
    Map<String, String> parameterMap = new HashMap<>();
    
    // Check UPDATE permission
    boolean hasPermission = hasObjectPermission(user, identifier, 
                                                 ObjectPermission.Type.UPDATE);
    
    // Only return parameters if user has UPDATE permission
    if (hasPermission) {
        for (ConnectionParameterModel parameter : parameterMapper.select(identifier))
            parameterMap.put(parameter.getName(), parameter.getValue());
    }
    
    return parameterMap; // Empty for non-admin users!
}
```

### Impact on Vault Extension

**Admin User:**
1. Has `UPDATE` permission on connections
2. `connection.getConfiguration().getParameters()` returns full map with tokens
3. Extension caches this full configuration
4. Vault substitution works ✅

**Non-Admin User (Before Caching Fix):**
1. Lacks `UPDATE` permission
2. `connection.getConfiguration().getParameters()` returns **empty map**
3. Extension sees no `${guacamole_username}` token
4. Skips Vault API call
5. Connection fails ❌

**Non-Admin User (After Caching Fix):**
1. Extension caches configuration during wrapper creation
2. At creation time, configuration is loaded by system (not filtered)
3. Cached config contains all parameters including tokens
4. Extension uses cached config instead of calling `connection.getConfiguration()`
5. Vault substitution works ✅

### Why Caching Works

The caching fix in `VaultCredentialConnection` constructor:
```java
public VaultCredentialConnection(Connection connection, ...) {
    // Capture configuration IMMEDIATELY during wrapping
    // At this point, config is loaded by system before permission filtering
    GuacamoleConfiguration originalConfig = connection.getConfiguration();
    this.cachedConfig = new GuacamoleConfiguration();
    
    // Deep copy all parameters
    for (Map.Entry<String, String> entry : originalConfig.getParameters().entrySet()) {
        this.cachedConfig.setParameter(entry.getKey(), entry.getValue());
    }
}
```

**Why this works:**
- Connection wrapping happens during user context decoration
- At that point, connections are freshly loaded from database
- Permission filtering hasn't been applied yet
- Cached config preserves tokens for later use in `connect()`

**Security:** The cached config is only used server-side in `connect()`, never exposed via REST API or GUI (which still enforce permissions).

## Complete Solution: Make Vault Extension Use TokenFilter

### Approach 1: Use TokenInjectingConnection (RECOMMENDED)

**Change 1:** Make VaultCredentialUserContext extend TokenInjectingUserContext

```java
public class VaultCredentialUserContext extends TokenInjectingUserContext {
    
    private final VaultCredentialService vaultService;
    private final ConnectionParameterTokenService tokenService;
    
    public VaultCredentialUserContext(UserContext userContext,
                                     VaultCredentialService vaultService,
                                     ConnectionParameterTokenService tokenService) {
        super(userContext); // No static tokens
        this.vaultService = vaultService;
        this.tokenService = tokenService;
    }
    
    @Override
    protected void addTokens(Connection connection, Map<String, String> tokens) 
            throws GuacamoleException {
        
        // Get configuration (use cached if available)
        GuacamoleConfiguration config = connection.getConfiguration();
        
        // Only fetch vault credentials for SSH connections with vault tokens
        if (!"ssh".equalsIgnoreCase(config.getProtocol())) {
            return; // Skip non-SSH
        }
        
        if (!tokenService.hasVaultTokens(config)) {
            return; // Skip if no vault tokens
        }
        
        // Extract IP from hostname
        String hostname = config.getParameter("hostname");
        if (hostname == null) {
            return;
        }
        
        String ipAddress = tokenService.extractIpAddress(hostname);
        if (ipAddress == null) {
            ipAddress = hostname;
        }
        
        // Fetch credentials from Vault
        VaultCredentialService.VaultCredential credential = 
            vaultService.fetchCredentials(ipAddress);
        
        // Add credentials as tokens (NOT substitute directly)
        tokens.put("guacamole_username", credential.getUsername());
        tokens.put("guacamole_password", credential.getPassword());
        
        // Let Guacamole's TokenFilter handle ${guacamole_username} substitution
    }
}
```

**Change 2:** Remove VaultCredentialConnection wrapper entirely

The `TokenInjectingUserContext` handles connection wrapping automatically. We don't need a custom connection wrapper.

**Change 3:** Update ConnectionParameterTokenService

```java
public class ConnectionParameterTokenService {
    
    private static final String USERNAME_TOKEN = "guacamole_username";
    private static final String PASSWORD_TOKEN = "guacamole_password";
    
    /**
     * Check if configuration contains vault tokens.
     */
    public boolean hasVaultTokens(GuacamoleConfiguration config) {
        Map<String, String> parameters = config.getParameters();
        
        for (String value : parameters.values()) {
            if (value != null && (
                value.contains("${" + USERNAME_TOKEN + "}") || 
                value.contains("${" + PASSWORD_TOKEN + "}"))) {
                return true;
            }
        }
        return false;
    }
    
    /**
     * Extract IP address from hostname.
     */
    public String extractIpAddress(String text) {
        Pattern IP_PATTERN = Pattern.compile(
            "\\b((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}" +
            "(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\b");
        Matcher matcher = IP_PATTERN.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }
}
```

### Approach 2: Preserve Current Architecture but Add TokenFilter Support

If you must keep the current `createTunnelWithConfig` approach (for maximum security isolation), you can fix it by applying `TokenFilter` before creating the socket:

```java
@Override
public GuacamoleTunnel connect(GuacamoleClientInformation info,
                                Map<String, String> tokens) 
        throws GuacamoleException {
    
    GuacamoleConfiguration originalConfig = cachedConfig;
    
    // ONLY process SSH connections
    if (!"ssh".equalsIgnoreCase(originalConfig.getProtocol())) {
        return connection.connect(info, tokens);
    }
    
    if (!tokenService.hasVaultTokens(originalConfig)) {
        return connection.connect(info, tokens);
    }
    
    // Fetch credentials from Vault
    String hostname = originalConfig.getParameter("hostname");
    String ipAddress = tokenService.extractIpAddress(hostname);
    VaultCredentialService.VaultCredential credential = 
        vaultService.fetchCredentials(ipAddress != null ? ipAddress : hostname);
    
    // Add vault credentials to tokens map
    tokens.put("guacamole_username", credential.getUsername());
    tokens.put("guacamole_password", credential.getPassword());
    
    // Create token filter with ALL tokens (including vault + history + others)
    TokenFilter tokenFilter = new TokenFilter();
    tokenFilter.setTokens(tokens);
    
    // Create new config for this connection
    GuacamoleConfiguration substitutedConfig = new GuacamoleConfiguration();
    substitutedConfig.setProtocol(originalConfig.getProtocol());
    substitutedConfig.setConnectionID(originalConfig.getConnectionID());
    
    // Copy parameters
    Map<String, String> newParameters = new HashMap<>(originalConfig.getParameters());
    
    // Apply TokenFilter to substitute ALL tokens (vault + recording + etc)
    tokenFilter.filterValues(newParameters);
    
    substitutedConfig.setParameters(newParameters);
    
    // Create tunnel with fully substituted config
    return createTunnelWithConfig(substitutedConfig, info);
}
```

**Key Changes:**
1. ✅ Add vault credentials to `tokens` map (not substitute directly)
2. ✅ Create `TokenFilter` with full tokens map
3. ✅ Use `tokenFilter.filterValues()` to substitute ALL tokens
4. ✅ Now `${HISTORY_UUID}`, `${HISTORY_PATH}`, and all other tokens work

### Comparison

| Aspect | Approach 1 (TokenInjectingUserContext) | Approach 2 (Fix Current Code) |
|--------|---------------------------------------|-------------------------------|
| **Complexity** | Simpler, ~100 lines of code | More complex, ~200 lines |
| **Compatibility** | Standard Guacamole pattern | Custom implementation |
| **Token Support** | All tokens work automatically | All tokens work with fix |
| **Security** | Credentials in tokens map (standard) | Credentials isolated until last moment |
| **Maintainability** | Easier to maintain | More code to maintain |
| **Risk** | Lower risk (standard approach) | Higher risk (custom logic) |

**Recommendation:** Use **Approach 1** unless you have specific security requirements that mandate credential isolation.

## Implementation Plan

### Phase 1: Fix Token Filtering (Approach 2)

This can be done quickly to restore recording functionality:

1. Import `org.apache.guacamole.token.TokenFilter`
2. Modify `VaultCredentialConnection.connect()` to use `TokenFilter`
3. Test with recording parameters

### Phase 2: Refactor to TokenInjectingUserContext (Approach 1)

For long-term maintainability:

1. Create new `VaultCredentialUserContext extends TokenInjectingUserContext`
2. Move vault credential fetching to `addTokens()` method
3. Remove `VaultCredentialConnection` wrapper
4. Simplify `ConnectionParameterTokenService`
5. Test extensively

### Phase 3: Address Non-Admin User Access

The current caching fix works but is a workaround. Better solutions:

**Option A:** Grant READ permission to connection parameters
- Non-admin users get READ (but not UPDATE) on connection parameters
- They can view tokens (not a security issue since tokens are placeholders)
- No caching needed

**Option B:** Create dedicated connection parameter permission
- New permission: `READ_PARAMETERS` (separate from UPDATE)
- Non-admin users get this permission for connections they can access
- More granular control

**Option C:** Keep caching but make it explicit
- Document that configuration caching is intentional
- Add comments explaining why it's needed
- Consider security implications if any

## Testing Checklist

### Test 1: Vault Credentials Work
- [ ] Admin user can connect with `${guacamole_username}`/`${guacamole_password}`
- [ ] Non-admin user can connect with vault tokens
- [ ] Credentials are fetched from Vault API
- [ ] Connection succeeds

### Test 2: Recording Parameters Work
```sql
UPDATE guacamole_connection_parameter SET parameter_value = '/recordings/${HISTORY_UUID}'
WHERE parameter_name = 'recording-path';

UPDATE guacamole_connection_parameter SET parameter_value = 'session-${HISTORY_UUID}'
WHERE parameter_name = 'recording-name';
```
- [ ] Recording path contains actual UUID, not `${HISTORY_UUID}`
- [ ] Recording file is created
- [ ] Recording playback works

### Test 3: Other Tokens Work
- [ ] `${GUAC_USERNAME}` is substituted with actual username
- [ ] `${GUAC_DATE}` is substituted with current date
- [ ] Custom tokens from other extensions work

### Test 4: Non-Vault Connections Still Work
- [ ] Connections without vault tokens work normally
- [ ] Recording still works for regular connections
- [ ] No performance regression

### Test 5: Security
- [ ] Real credentials never appear in database
- [ ] Real credentials never appear in GUI
- [ ] Real credentials never appear in logs
- [ ] Non-admin users cannot view real credentials

## Conclusion

The Vault extension's current approach of bypassing Guacamole's standard connection flow and implementing direct parameter substitution is architecturally incorrect and breaks compatibility with Guacamole's token system.

**The fix is straightforward:**
1. Add vault credentials as **tokens** (values in the tokens map)
2. Use Guacamole's **TokenFilter** to perform substitution
3. Let Guacamole handle ALL token substitution, not just vault tokens

This will restore compatibility with recording parameters and all other Guacamole token-based features.

