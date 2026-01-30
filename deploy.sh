#!/bin/bash

# ====================================================================
# Guacamole Vault Extension Deployment Script
# ====================================================================
# This script builds and deploys the Guacamole Vault Extension
# ====================================================================

set -e  # Exit on error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

# Configuration
GUACAMOLE_HOME="${GUACAMOLE_HOME:-/etc/guacamole}"
EXTENSIONS_DIR="$GUACAMOLE_HOME/extensions"
TOMCAT_SERVICE="${TOMCAT_SERVICE:-tomcat9}"
GUACD_SERVICE="${GUACD_SERVICE:-guacd}"

echo -e "${GREEN}=====================================================================${NC}"
echo -e "${GREEN}Guacamole Vault Extension Deployment${NC}"
echo -e "${GREEN}=====================================================================${NC}"

# Check if running as root
if [ "$EUID" -ne 0 ]; then 
    echo -e "${RED}Error: This script must be run as root${NC}"
    echo "Please run with: sudo ./deploy.sh"
    exit 1
fi

# Check if Maven is installed
if ! command -v mvn &> /dev/null; then
    echo -e "${RED}Error: Maven is not installed${NC}"
    echo "Install Maven with: sudo apt-get install maven"
    exit 1
fi

# Step 1: Build the extension
echo -e "\n${YELLOW}[1/5] Building extension...${NC}"
cd /opt/guacamole-vault-extension
mvn clean package

if [ ! -f "target/guacamole-vault-extension-1.6.0.jar" ]; then
    echo -e "${RED}Error: Build failed - JAR file not found${NC}"
    exit 1
fi

echo -e "${GREEN}✓ Build successful${NC}"

# Step 2: Create extensions directory if it doesn't exist
echo -e "\n${YELLOW}[2/5] Preparing Guacamole extensions directory...${NC}"
mkdir -p "$EXTENSIONS_DIR"
echo -e "${GREEN}✓ Extensions directory ready: $EXTENSIONS_DIR${NC}"

# Step 3: Backup existing extension if present
if [ -f "$EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar" ]; then
    echo -e "\n${YELLOW}[3/5] Backing up existing extension...${NC}"
    BACKUP_FILE="$EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar.backup.$(date +%Y%m%d_%H%M%S)"
    cp "$EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar" "$BACKUP_FILE"
    echo -e "${GREEN}✓ Backup created: $BACKUP_FILE${NC}"
else
    echo -e "\n${YELLOW}[3/5] No existing extension found, skipping backup${NC}"
fi

# Step 4: Deploy the extension
echo -e "\n${YELLOW}[4/5] Deploying extension...${NC}"
cp target/guacamole-vault-extension-1.6.0.jar "$EXTENSIONS_DIR/"
chown root:root "$EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar"
chmod 644 "$EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar"
echo -e "${GREEN}✓ Extension deployed to: $EXTENSIONS_DIR/guacamole-vault-extension-1.6.0.jar${NC}"

# Step 5: Check configuration
echo -e "\n${YELLOW}[5/5] Checking configuration...${NC}"
if [ ! -f "$GUACAMOLE_HOME/guacamole.properties" ]; then
    echo -e "${RED}Warning: guacamole.properties not found at $GUACAMOLE_HOME${NC}"
    echo -e "${YELLOW}Creating example configuration...${NC}"
    cp guacamole.properties.example "$GUACAMOLE_HOME/guacamole.properties"
    chmod 600 "$GUACAMOLE_HOME/guacamole.properties"
    echo -e "${GREEN}✓ Example configuration created${NC}"
    echo -e "${YELLOW}  Please edit $GUACAMOLE_HOME/guacamole.properties with your settings${NC}"
else
    # Check if vault broker configuration exists
    if grep -q "vault-broker-api-key" "$GUACAMOLE_HOME/guacamole.properties"; then
        echo -e "${GREEN}✓ Vault broker configuration found${NC}"
    else
        echo -e "${YELLOW}Warning: Vault broker configuration not found in guacamole.properties${NC}"
        echo -e "${YELLOW}Please add the following to $GUACAMOLE_HOME/guacamole.properties:${NC}"
        echo ""
        echo "vault-broker-url: http://192.168.0.184:8000/linux-creds"
        echo "vault-broker-api-key: YOUR_API_KEY_HERE"
        echo ""
    fi
fi

# Ask if user wants to restart services
echo -e "\n${GREEN}=====================================================================${NC}"
echo -e "${GREEN}Deployment Complete!${NC}"
echo -e "${GREEN}=====================================================================${NC}"
echo ""
read -p "Do you want to restart Tomcat and guacd now? (y/n) " -n 1 -r
echo ""

if [[ $REPLY =~ ^[Yy]$ ]]; then
    echo -e "\n${YELLOW}Restarting services...${NC}"
    
    # Restart Tomcat
    echo -e "${YELLOW}Stopping Tomcat...${NC}"
    systemctl stop "$TOMCAT_SERVICE" || true
    sleep 2
    echo -e "${YELLOW}Starting Tomcat...${NC}"
    systemctl start "$TOMCAT_SERVICE"
    
    # Restart guacd
    echo -e "${YELLOW}Restarting guacd...${NC}"
    systemctl restart "$GUACD_SERVICE"
    
    echo -e "\n${GREEN}✓ Services restarted${NC}"
    
    # Check service status
    echo -e "\n${YELLOW}Service Status:${NC}"
    systemctl status "$TOMCAT_SERVICE" --no-pager -l | head -n 5
    systemctl status "$GUACD_SERVICE" --no-pager -l | head -n 5
else
    echo -e "\n${YELLOW}Services not restarted.${NC}"
    echo -e "${YELLOW}To apply changes, run:${NC}"
    echo "  sudo systemctl restart $TOMCAT_SERVICE"
    echo "  sudo systemctl restart $GUACD_SERVICE"
fi

# Final instructions
echo -e "\n${GREEN}=====================================================================${NC}"
echo -e "${GREEN}Next Steps:${NC}"
echo -e "${GREEN}=====================================================================${NC}"
echo "1. Ensure guacamole.properties is configured with:"
echo "   - vault-broker-url"
echo "   - vault-broker-api-key"
echo ""
echo "2. In Guacamole web UI, create connections with:"
echo "   - Username: \${guacamole_username}"
echo "   - Password: \${guacamole_password}"
echo "   - Hostname: (IP address of target)"
echo ""
echo "3. Monitor logs for any issues:"
echo "   sudo tail -f /var/log/$TOMCAT_SERVICE/catalina.out"
echo ""
echo "4. Test your credential broker:"
echo "   curl -X POST 'http://192.168.0.184:8000/linux-creds?ip=192.168.0.183' \\"
echo "        -H 'X-API-Key: YOUR_API_KEY'"
echo ""
echo -e "${GREEN}=====================================================================${NC}"
