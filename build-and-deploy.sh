#!/bin/bash
#
# Build and Deploy Script for Guacamole Vault Extension V2
#
# This script builds the extension, deploys it to Guacamole, and verifies it loaded correctly.
#
# Usage:
#   ./build-and-deploy.sh [--backup] [--no-restart]
#
# Options:
#   --backup      Create backup of existing JAR before deploying
#   --no-restart  Don't restart Tomcat (for testing builds only)
#

set -e  # Exit on error

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

# Configuration
EXTENSION_DIR="/opt/guacamole-vault-extension"
DEPLOY_DIR="/etc/guacamole/extensions"
JAR_NAME="guacamole-vault-extension-1.6.0.jar"
TOMCAT_SERVICE="tomcat9"

# Parse arguments
BACKUP=false
NO_RESTART=false

for arg in "$@"; do
    case $arg in
        --backup)
            BACKUP=true
            shift
            ;;
        --no-restart)
            NO_RESTART=true
            shift
            ;;
        *)
            echo -e "${RED}Unknown option: $arg${NC}"
            echo "Usage: $0 [--backup] [--no-restart]"
            exit 1
            ;;
    esac
done

echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}Guacamole Vault Extension V2${NC}"
echo -e "${GREEN}Build and Deploy Script${NC}"
echo -e "${GREEN}========================================${NC}"
echo ""

# Check if running from correct directory
if [ ! -f "pom.xml" ]; then
    echo -e "${RED}Error: pom.xml not found. Please run this script from the extension directory.${NC}"
    exit 1
fi

# Step 1: Clean and build
echo -e "${YELLOW}Step 1: Building extension...${NC}"
mvn clean package

if [ $? -ne 0 ]; then
    echo -e "${RED}Build failed!${NC}"
    exit 1
fi

if [ ! -f "target/$JAR_NAME" ]; then
    echo -e "${RED}Error: JAR file not created: target/$JAR_NAME${NC}"
    exit 1
fi

echo -e "${GREEN}✓ Build successful${NC}"
echo ""

# Step 2: Verify JAR size (should be around 295KB)
JAR_SIZE=$(du -h "target/$JAR_NAME" | cut -f1)
echo -e "${GREEN}✓ JAR file created: target/$JAR_NAME (${JAR_SIZE})${NC}"
echo ""

# Step 3: Backup existing JAR (if requested)
if [ "$BACKUP" = true ]; then
    if [ -f "$DEPLOY_DIR/$JAR_NAME" ]; then
        BACKUP_NAME="$JAR_NAME.backup.$(date +%Y%m%d_%H%M%S)"
        echo -e "${YELLOW}Step 2: Creating backup...${NC}"
        sudo cp "$DEPLOY_DIR/$JAR_NAME" "$DEPLOY_DIR/$BACKUP_NAME"
        echo -e "${GREEN}✓ Backup created: $DEPLOY_DIR/$BACKUP_NAME${NC}"
        echo ""
    else
        echo -e "${YELLOW}No existing JAR to backup${NC}"
        echo ""
    fi
fi

# Step 4: Deploy JAR
echo -e "${YELLOW}Step 3: Deploying extension...${NC}"
sudo cp "target/$JAR_NAME" "$DEPLOY_DIR/"

if [ $? -ne 0 ]; then
    echo -e "${RED}Deployment failed!${NC}"
    exit 1
fi

# Set proper permissions
sudo chown tomcat:tomcat "$DEPLOY_DIR/$JAR_NAME"
sudo chmod 644 "$DEPLOY_DIR/$JAR_NAME"

echo -e "${GREEN}✓ Extension deployed to: $DEPLOY_DIR/$JAR_NAME${NC}"
echo ""

# Step 5: Restart Tomcat (unless --no-restart specified)
if [ "$NO_RESTART" = false ]; then
    echo -e "${YELLOW}Step 4: Restarting Tomcat...${NC}"
    sudo systemctl restart $TOMCAT_SERVICE
    
    if [ $? -ne 0 ]; then
        echo -e "${RED}Failed to restart Tomcat!${NC}"
        exit 1
    fi
    
    echo -e "${GREEN}✓ Tomcat restarted${NC}"
    echo ""
    
    # Wait for Tomcat to start
    echo -e "${YELLOW}Waiting for Tomcat to start (10 seconds)...${NC}"
    sleep 10
    echo ""
    
    # Step 6: Verify extension loaded
    echo -e "${YELLOW}Step 5: Verifying extension loaded...${NC}"
    
    if sudo grep -q "Vault Credential Extension initialized" /var/log/tomcat9/catalina.out; then
        echo -e "${GREEN}✓ Extension loaded successfully!${NC}"
        echo ""
        
        # Show recent vault-related log entries
        echo -e "${YELLOW}Recent vault-related log entries:${NC}"
        sudo tail -20 /var/log/tomcat9/catalina.out | grep -i vault || echo "No recent vault logs found"
        echo ""
    else
        echo -e "${RED}⚠ Extension may not have loaded. Check logs:${NC}"
        echo -e "${YELLOW}sudo tail -100 /var/log/tomcat9/catalina.out | grep -i vault${NC}"
        echo ""
        exit 1
    fi
else
    echo -e "${YELLOW}Skipping Tomcat restart (--no-restart specified)${NC}"
    echo -e "${YELLOW}Remember to restart Tomcat manually:${NC}"
    echo -e "  sudo systemctl restart $TOMCAT_SERVICE"
    echo ""
fi

# Step 7: Summary
echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}Deployment Complete!${NC}"
echo -e "${GREEN}========================================${NC}"
echo ""
echo -e "Extension: ${GREEN}$JAR_NAME${NC}"
echo -e "Location:  ${GREEN}$DEPLOY_DIR/$JAR_NAME${NC}"
echo -e "Size:      ${GREEN}$JAR_SIZE${NC}"
echo ""

if [ "$BACKUP" = true ] && [ -n "$BACKUP_NAME" ]; then
    echo -e "Backup:    ${GREEN}$DEPLOY_DIR/$BACKUP_NAME${NC}"
    echo ""
fi

echo -e "${YELLOW}Next Steps:${NC}"
echo -e "1. Test admin user connection with vault credentials"
echo -e "2. Test non-admin user connection with vault credentials"
echo -e "3. Test session recording (verify \${HISTORY_UUID} substitution)"
echo -e "4. Monitor logs: sudo tail -f /var/log/tomcat9/catalina.out | grep -i vault"
echo ""

echo -e "${YELLOW}Troubleshooting:${NC}"
echo -e "- Check logs:    sudo tail -100 /var/log/tomcat9/catalina.out | grep -E '(ERROR|WARN|vault)'"
echo -e "- Test broker:   curl -X POST 'http://192.168.0.184:8000/linux-creds?ip=192.168.0.183' -H 'X-API-Key: YOUR_KEY'"
echo -e "- Verify config: cat /etc/guacamole/guacamole.properties | grep vault"
echo ""

if [ "$BACKUP" = true ] && [ -n "$BACKUP_NAME" ]; then
    echo -e "${YELLOW}Rollback (if needed):${NC}"
    echo -e "sudo cp $DEPLOY_DIR/$BACKUP_NAME $DEPLOY_DIR/$JAR_NAME"
    echo -e "sudo systemctl restart $TOMCAT_SERVICE"
    echo ""
fi

echo -e "${GREEN}✓ All done!${NC}"

