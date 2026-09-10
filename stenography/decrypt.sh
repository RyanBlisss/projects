#!/bin/bash

pass="hardtoguesspassword"

# Decrypt into a temp script
openssl enc -d -aes-256-cbc -in secret.enc -out decrypted.sh -k "$pass"

chmod +x decrypted.sh
./decrypted.sh

# Optional cleanup to hide decrypted content:
rm decrypted.sh
