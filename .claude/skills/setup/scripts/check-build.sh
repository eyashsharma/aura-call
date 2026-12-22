#!/usr/bin/env bash
# Checks a build. Usage: check-build.sh OUT_FOLDER
set -euo pipefail
home="${AURA_CALL_HOME:-$HOME/.aura-call}"
apk="$1/aura-call.apk"; update="$1/update.aura"
fail() { echo "Not good: $1"; exit 1; }
[ -s "$apk" ] && [ -s "$update" ] || fail "aura-call.apk or update.aura is missing"

signer=$(apksigner verify --min-sdk-version 26 --print-certs "$apk" 2> /dev/null | grep -m1 'SHA-256 digest' | grep -oE '[0-9a-f]{64}') || fail "the APK is not signed properly"
own=$(keytool -exportcert -keystore "$home/signing.keystore" -storepass:file "$home/password" -alias "$(keytool -list -keystore "$home/signing.keystore" -storepass:file "$home/password" 2> /dev/null | grep PrivateKeyEntry | head -1 | cut -d, -f1)" 2> /dev/null | sha256sum | cut -d' ' -f1)
[ "$signer" = "$own" ] || fail "the APK is signed with another key than the one in $home"
echo "Signed with your key"

aapt dump badging "$apk" 2> /dev/null | grep -q "^package: name='app.auracall'" || fail "the APK is not Aura Call"
files=$(unzip -Z1 "$apk")
for name in classes.dex assets/engine/engine.dex assets/engine/build assets/engine/ui/index.html assets/engine/ears/speech.bin assets/engine/voice/voice assets/bin/arm64/proot assets/bin/arm64/loader; do
  grep -qx "$name" <<< "$files" || fail "the APK has no $name"
done
echo "The APK has all its parts"

if grep -iE '\.(keystore|jks|p12|pem|key)$|password' <<< "$files"; then fail "the APK has a private file in it"; fi
if [ "$(head -c 16 "$update")" != AURA-CALL-UPDATE ]; then fail "update.aura has the wrong form"; fi
echo "No private file is in it"
echo "All good"
