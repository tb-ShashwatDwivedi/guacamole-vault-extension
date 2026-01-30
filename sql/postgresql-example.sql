-- =====================================================================
-- PostgreSQL Example: Creating Guacamole Connections with Vault Tokens
-- =====================================================================
-- This script shows how to create SSH connections that use the
-- Vault credential extension tokens instead of storing real passwords
-- =====================================================================

-- Example 1: Create a single SSH connection with vault tokens
-- =====================================================================

-- Insert the connection
INSERT INTO guacamole_connection (
    connection_name,
    protocol,
    parent_id,
    max_connections,
    max_connections_per_user
) VALUES (
    'Production Server - 192.168.0.183',
    'ssh',
    NULL,
    NULL,
    NULL
) RETURNING connection_id;

-- Note the connection_id returned above, or query it:
-- SELECT connection_id FROM guacamole_connection WHERE connection_name = 'Production Server - 192.168.0.183';

-- Insert connection parameters with vault tokens
-- Replace {CONNECTION_ID} with the actual connection_id from above
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    ({CONNECTION_ID}, 'hostname', '192.168.0.183'),
    ({CONNECTION_ID}, 'port', '22'),
    ({CONNECTION_ID}, 'username', '${guacamole_username}'),
    ({CONNECTION_ID}, 'password', '${guacamole_password}'),
    ({CONNECTION_ID}, 'color-scheme', 'gray-black'),
    ({CONNECTION_ID}, 'font-size', '12');

-- Grant READ permission to a specific user
-- Replace 'your_username' with actual Guacamole username
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT 
    ge.entity_id,
    {CONNECTION_ID},
    'READ'
FROM guacamole_entity ge
JOIN guacamole_user gu ON ge.entity_id = gu.entity_id
WHERE gu.username = 'your_username';


-- Example 2: Bulk create multiple connections with vault tokens
-- =====================================================================

-- This uses a CTE to create multiple connections at once
WITH new_connections AS (
    INSERT INTO guacamole_connection (connection_name, protocol, parent_id)
    VALUES 
        ('Web Server - 192.168.0.101', 'ssh', NULL),
        ('Database Server - 192.168.0.102', 'ssh', NULL),
        ('App Server - 192.168.0.103', 'ssh', NULL)
    RETURNING connection_id, connection_name
),
connection_params AS (
    SELECT 
        c.connection_id,
        params.param_name,
        params.param_value
    FROM new_connections c
    CROSS JOIN LATERAL (
        VALUES 
            ('hostname', SUBSTRING(c.connection_name FROM '([0-9.]+)$')),
            ('port', '22'),
            ('username', '${guacamole_username}'),
            ('password', '${guacamole_password}')
    ) AS params(param_name, param_value)
)
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
SELECT connection_id, param_name, param_value FROM connection_params;


-- Example 3: Update existing connection to use vault tokens
-- =====================================================================

-- Find connections that might have hardcoded credentials
SELECT 
    c.connection_id,
    c.connection_name,
    cp_user.parameter_value AS current_username,
    cp_pass.parameter_value AS current_password
FROM guacamole_connection c
LEFT JOIN guacamole_connection_parameter cp_user 
    ON c.connection_id = cp_user.connection_id 
    AND cp_user.parameter_name = 'username'
LEFT JOIN guacamole_connection_parameter cp_pass 
    ON c.connection_id = cp_pass.connection_id 
    AND cp_pass.parameter_name = 'password'
WHERE c.protocol = 'ssh'
    AND cp_user.parameter_value NOT LIKE '${%'
    AND cp_pass.parameter_value NOT LIKE '${%';

-- Update a specific connection to use vault tokens
-- Replace {CONNECTION_ID} with actual connection ID
UPDATE guacamole_connection_parameter 
SET parameter_value = '${guacamole_username}'
WHERE connection_id = {CONNECTION_ID} 
    AND parameter_name = 'username';

UPDATE guacamole_connection_parameter 
SET parameter_value = '${guacamole_password}'
WHERE connection_id = {CONNECTION_ID} 
    AND parameter_name = 'password';


-- Example 4: Query to verify vault tokens are in place
-- =====================================================================

-- Show all SSH connections with their authentication method
SELECT 
    c.connection_id,
    c.connection_name,
    cp_host.parameter_value AS hostname,
    cp_user.parameter_value AS username,
    CASE 
        WHEN cp_pass.parameter_value LIKE '${%' THEN '🔐 Vault Token'
        WHEN cp_pass.parameter_value IS NOT NULL THEN '⚠️  Hardcoded'
        ELSE '❌ No Password'
    END AS auth_method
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


-- Example 5: Create connection in a specific connection group
-- =====================================================================

-- First, find or create a connection group
INSERT INTO guacamole_connection_group (
    connection_group_name,
    type,
    parent_id,
    max_connections,
    max_connections_per_user
) VALUES (
    'Production Servers',
    'ORGANIZATIONAL',
    NULL,
    NULL,
    NULL
) ON CONFLICT DO NOTHING
RETURNING connection_group_id;

-- Then create connection in that group
-- Replace {GROUP_ID} with the connection_group_id from above
INSERT INTO guacamole_connection (
    connection_name,
    protocol,
    parent_id
) VALUES (
    'Prod App Server',
    'ssh',
    {GROUP_ID}
) RETURNING connection_id;


-- Example 6: Grant permissions to all users in a group
-- =====================================================================

-- Grant READ permission to all users in 'Developers' user group
-- Replace {CONNECTION_ID} with actual connection ID
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT 
    gug.entity_id,
    {CONNECTION_ID},
    'READ'
FROM guacamole_user_group_member gug
JOIN guacamole_user_group ug ON gug.user_group_id = ug.user_group_id
WHERE ug.name = 'Developers'
ON CONFLICT DO NOTHING;


-- =====================================================================
-- Cleanup / Rollback Examples
-- =====================================================================

-- Remove a connection and all its parameters
-- Replace {CONNECTION_ID} with actual connection ID
DELETE FROM guacamole_connection_parameter WHERE connection_id = {CONNECTION_ID};
DELETE FROM guacamole_connection_permission WHERE connection_id = {CONNECTION_ID};
DELETE FROM guacamole_connection WHERE connection_id = {CONNECTION_ID};


-- =====================================================================
-- Useful Queries for Management
-- =====================================================================

-- Count connections by authentication method
SELECT 
    CASE 
        WHEN cp_pass.parameter_value LIKE '${guacamole_%' THEN 'Vault Tokens'
        WHEN cp_pass.parameter_value IS NOT NULL THEN 'Hardcoded Credentials'
        ELSE 'No Password Auth'
    END AS auth_type,
    COUNT(*) as connection_count
FROM guacamole_connection c
LEFT JOIN guacamole_connection_parameter cp_pass 
    ON c.connection_id = cp_pass.connection_id 
    AND cp_pass.parameter_name = 'password'
WHERE c.protocol = 'ssh'
GROUP BY auth_type;

-- Find all connections for a specific IP/hostname
SELECT 
    c.connection_id,
    c.connection_name,
    cp_host.parameter_value AS hostname,
    cp_user.parameter_value AS username
FROM guacamole_connection c
JOIN guacamole_connection_parameter cp_host 
    ON c.connection_id = cp_host.connection_id 
    AND cp_host.parameter_name = 'hostname'
LEFT JOIN guacamole_connection_parameter cp_user 
    ON c.connection_id = cp_user.connection_id 
    AND cp_user.parameter_name = 'username'
WHERE cp_host.parameter_value = '192.168.0.183';
