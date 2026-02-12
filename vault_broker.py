from fastapi import FastAPI, HTTPException, Header
import requests
import ipaddress
import json
import time
import subprocess
import secrets
import string
import os

 

app = FastAPI(title="Linux Vault Broker (Encrypted Secret + Rotation)")

 

CONFIG_FILE = "/etc/vault-broker/config.json"
SECRET_FILE = "/root/secret.enc"

 

with open(CONFIG_FILE) as f:
    CONFIG = json.load(f)

 

VAULT_ADDR = CONFIG["VAULT_ADDR"]
ROLE_ID = CONFIG["VAULT_ROLE_ID"]
BROKER_API_KEY = CONFIG["BROKER_API_KEY"]
VAULT_MOUNT = CONFIG["LINUX_MOUNT"]

 

SSH_USER = CONFIG["VAULT_SSH_USER"]
SSH_KEY = CONFIG["VAULT_SSH_KEY"]

 

REQUEST_TIMEOUT = CONFIG.get("REQUEST_TIMEOUT", 10)

 

_cached_token = None
_token_expiry = 0

 

 

# ---------------- SECRET DECRYPTION ---------------- #

 

def decrypt_secret():
    passphrase = os.environ.get("VAULT_SECRET_PASSPHRASE")

 

    if not passphrase:
        raise Exception("VAULT_SECRET_PASSPHRASE environment variable not set")

 

    cmd = [
        "openssl",
        "enc",
        "-aes-256-cbc",
        "-d",
        "-pbkdf2",
        "-in",
        SECRET_FILE,
        "-pass",
        "env:VAULT_SECRET_PASSPHRASE"
    ]

 

    result = subprocess.run(
        cmd,
        capture_output=True,
        text=True
    )

 

    if result.returncode != 0:
        raise Exception(f"Secret decryption failed: {result.stderr}")

 

    return result.stdout.strip()

 

 

SECRET_ID = decrypt_secret()

 

 

# ---------------- HELPERS ---------------- #

 

def validate_ip(ip: str):
    try:
        ipaddress.ip_address(ip)
    except ValueError:
        raise HTTPException(status_code=400, detail="Invalid IP address")

 

 

def generate_password(length=32):
    chars = string.ascii_letters + string.digits + "!@#$%^&*()-_"
    return "".join(secrets.choice(chars) for _ in range(length))

 

 

# ---------------- VAULT AUTH ---------------- #

 

def get_vault_token():
    global _cached_token, _token_expiry
    now = time.time()

 

    if _cached_token and now < _token_expiry - 30:
        return _cached_token

 

    r = requests.post(
        f"{VAULT_ADDR}/v1/auth/approle/login",
        json={"role_id": ROLE_ID, "secret_id": SECRET_ID},
        timeout=REQUEST_TIMEOUT
    )

 

    if r.status_code != 200:
        raise HTTPException(status_code=502, detail="Vault login failed")

 

    auth = r.json()["auth"]
    _cached_token = auth["client_token"]
    _token_expiry = now + auth.get("lease_duration", 1800)

 

    return _cached_token

 

 

# ---------------- READ CREDS ---------------- #

 

@app.post("/linux-creds")
def linux_creds(ip: str, x_api_key: str = Header(None)):
    if x_api_key != BROKER_API_KEY:
        raise HTTPException(status_code=401, detail="Unauthorized")

 

    validate_ip(ip)
    token = get_vault_token()

 

    vault_url = f"{VAULT_ADDR}/v1/secret/data/{VAULT_MOUNT}/{ip}"

 

    r = requests.get(
        vault_url,
        headers={"X-Vault-Token": token},
        timeout=REQUEST_TIMEOUT
    )

 

    if r.status_code != 200:
        raise HTTPException(status_code=404, detail="No credentials for this IP")

 

    data = r.json()["data"]["data"]

 

    return {
        "username": data["username"],
        "password": data["password"],
        "port": 22,
        "ttl": 3600
    }

 

 

# ---------------- ROTATE CREDS ---------------- #

 

@app.post("/linux-rotate")
def linux_rotate(ip: str, x_api_key: str = Header(None)):
    if x_api_key != BROKER_API_KEY:
        raise HTTPException(status_code=401, detail="Unauthorized")

 

    validate_ip(ip)
    token = get_vault_token()

 

    vault_url = f"{VAULT_ADDR}/v1/secret/data/{VAULT_MOUNT}/{ip}"

 

    r = requests.get(
        vault_url,
        headers={"X-Vault-Token": token},
        timeout=REQUEST_TIMEOUT
    )

 

    if r.status_code != 200:
        raise HTTPException(status_code=404, detail="No credentials for this IP")

 

    data = r.json()["data"]["data"]
    username = data["username"]

 

    new_password = generate_password()

 

    cmd = [
        "ssh",
        "-i", SSH_KEY,
        f"{SSH_USER}@{ip}",
        f"echo '{username}:{new_password}' | sudo chpasswd"
    ]

 

    try:
        subprocess.run(cmd, check=True, timeout=20)
    except subprocess.CalledProcessError:
        raise HTTPException(status_code=500, detail="Password rotation failed on Linux")

 

    payload = {
        "data": {
            "username": username,
            "password": new_password
        }
    }

 

    r = requests.post(
        vault_url,
        headers={"X-Vault-Token": token},
        json=payload,
        timeout=REQUEST_TIMEOUT
    )

 

    if r.status_code != 200:
        raise HTTPException(status_code=502, detail="Vault update failed")

 

    return {
        "status": "rotated",
        "ip": ip,
        "user": username
    }
