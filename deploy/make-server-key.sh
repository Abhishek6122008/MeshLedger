#!/usr/bin/env bash
# Makes the RSA key every replica shares, as deploy/server-key.pem (PKCS#8). Kept out of git.
set -euo pipefail
cd "$(dirname "$0")"
[ -f server-key.pem ] && { echo "deploy/server-key.pem already exists"; exit 0; }
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out server-key.pem 2>/dev/null
chmod 600 server-key.pem
echo "wrote deploy/server-key.pem"
