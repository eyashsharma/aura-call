#!/usr/bin/env bash
# Makes the person's own signing key in ~/.aura-call, with a random password that is never shown.
# Never replaces a key.
set -euo pipefail
home="${AURA_CALL_HOME:-$HOME/.aura-call}"
umask 077
mkdir -p "$home"; chmod 700 "$home"
if [ -e "$home/signing.keystore" ] || [ -e "$home/password" ]; then
  echo "There is a key in $home already, and it stays."
  exit 0
fi
od -An -N24 -tx1 /dev/urandom | tr -d ' \n' > "$home/password"
if ! keytool -genkeypair -keystore "$home/signing.keystore" -storetype PKCS12 -storepass:file "$home/password" \
  -alias aura-call -keyalg RSA -keysize 3072 -validity 20000 -dname "CN=Aura Call" > /dev/null 2>&1; then
  rm -f "$home/signing.keystore" "$home/password"
  echo "The key could not be made."
  exit 1
fi
echo "Made $home/signing.keystore and $home/password."
echo "Keep a copy of both in a safe, private place. Without them, the installed app takes no update."
