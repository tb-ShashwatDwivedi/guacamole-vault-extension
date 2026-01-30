-- =====================================================================
-- MySQL Example: Creating Guacamole Connections with Vault Tokens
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
);

-- Get the connection ID
SET @connection_id = LAST_INSERT_ID();

-- Insert connection parameters with vault tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@connection_id, 'hostname', '192.168.0.183'),
    (@connection_id, 'port', '22'),
    (@connection_id, 'username', '${guacamole_username}'),
    (@connection_id, 'password', '${guacamole_password}'),
    (@connection_id, 'color-scheme', 'gray-black'),
    (@connection_id, 'font-size', '12');

-- Grant READ permission to a specific user
-- Replace 'your_username' with actual Guacamole username
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT 
    e.entity_id,
    @connection_id,
    'READ'
FROM guacamole_entity e
JOIN guacamole_user u ON e.entity_id = u.entity_id
WHERE u.username = 'your_username';


-- Example 2: Create multiple connections with vault tokens
-- =====================================================================

-- Web Server
INSERT INTO guacamole_connection (connection_name, protocol) 
VALUES ('Web Server - 192.168.0.101', 'ssh');
SET @web_server_id = LAST_INSERT_ID();

INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@web_server_id, 'hostname', '192.168.0.101'),
    (@web_server_id, 'port', '22'),
    (@web_server_id, 'username', '${guacamole_username}'),
    (@web_server_id, 'password', '${guacamole_password}');

-- Database Server
INSERT INTO guacamole_connection (connection_name, protocol) 
VALUES ('Database Server - 192.168.0.102', 'ssh');
SET @db_server_id = LAST_INSERT_ID();

INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@db_server_id, 'hostname', '192.168.0.102'),
    (@db_server_id, 'port', '22'),
    (@db_server_id, 'username', '${guacamole_username}'),
    (@db_server_id, 'password', '${guacamole_password}');

-- App Server
INSERT INTO guacamole_connection (connection_name, protocol) 
VALUES ('App Server - 192.168.0.103', 'ssh');
SET @app_server_id = LAST_INSERT_ID();

INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@app_server_id, 'hostname', '192.168.0.103'),
    (@app_server_id, 'port', '22'),
    (@app_server_id, 'username', '${guacamole_username}'),
    (@app_server_id, 'password', '${guacamole_password}');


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
        WHEN cp_pass.parameter_value LIKE '${%' THEN 'Vault Token'
        WHEN cp_pass.parameter_value IS NOT NULL THEN 'Hardcoded'
        ELSE 'No Password'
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

-- First, create a connection group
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
);

SET @group_id = LAST_INSERT_ID();

-- Then create connection in that group
INSERT INTO guacamole_connection (
    connection_name,
    protocol,
    parent_id
) VALUES (
    'Prod App Server',
    'ssh',
    @group_id
);

SET @connection_id = LAST_INSERT_ID();

-- Add parameters with vault tokens
INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
VALUES 
    (@connection_id, 'hostname', '192.168.0.200'),
    (@connection_id, 'port', '22'),
    (@connection_id, 'username', '${guacamole_username}'),
    (@connection_id, 'password', '${guacamole_password}');


-- Example 6: Create stored procedure for easy connection creation
-- =====================================================================

DELIMITER //

CREATE PROCEDURE create_vault_ssh_connection(
    IN p_connection_name VARCHAR(128),
    IN p_hostname VARCHAR(255),
    IN p_port VARCHAR(10),
    IN p_parent_id INT
)
BEGIN
    DECLARE v_connection_id INT;
    
    -- Insert connection
    INSERT INTO guacamole_connection (connection_name, protocol, parent_id)
    VALUES (p_connection_name, 'ssh', p_parent_id);
    
    SET v_connection_id = LAST_INSERT_ID();
    
    -- Insert parameters with vault tokens
    INSERT INTO guacamole_connection_parameter (connection_id, parameter_name, parameter_value)
    VALUES 
        (v_connection_id, 'hostname', p_hostname),
        (v_connection_id, 'port', IFNULL(p_port, '22')),
        (v_connection_id, 'username', '${guacamole_username}'),
        (v_connection_id, 'password', '${guacamole_password}');
    
    -- Return the new connection ID
    SELECT v_connection_id AS connection_id, 'Connection created successfully' AS message;
END//

DELIMITER ;

-- Use the stored procedure
CALL create_vault_ssh_connection('My Server', '192.168.0.150', '22', NULL);


-- Example 7: Grant permissions to user group
-- =====================================================================

-- Grant READ permission to all users in 'Developers' user group
-- Replace @connection_id with actual connection ID
INSERT INTO guacamole_connection_permission (entity_id, connection_id, permission)
SELECT 
    m.entity_id,
    @connection_id,
    'READ'
FROM guacamole_user_group_member m
JOIN guacamole_user_group g ON m.user_group_id = g.user_group_id
WHERE g.name = 'Developers';


-- =====================================================================
-- Cleanup / Rollback Examples
-- =====================================================================

-- Remove a connection and all its parameters
-- Replace @connection_id with actual connection ID
DELETE FROM guacamole_connection_parameter WHERE connection_id = @connection_id;
DELETE FROM guacamole_connection_permission WHERE connection_id = @connection_id;
DELETE FROM guacamole_connection WHERE connection_id = @connection_id;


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

-- List all connections with vault tokens
SELECT 
    c.connection_id,
    c.connection_name,
    cp_host.parameter_value AS hostname
FROM guacamole_connection c
JOIN guacamole_connection_parameter cp_pass 
    ON c.connection_id = cp_pass.connection_id 
    AND cp_pass.parameter_name = 'password'
    AND cp_pass.parameter_value LIKE '${guacamole_%'
LEFT JOIN guacamole_connection_parameter cp_host 
    ON c.connection_id = cp_host.connection_id 
    AND cp_host.parameter_name = 'hostname'
WHERE c.protocol = 'ssh'
ORDER BY c.connection_name;
