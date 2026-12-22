#!/usr/bin/env bash
# Runs PartsTest on this computer, with a finished build.
#
# Usage: parts-test.sh ANDROID_10_JAR LIBS OUT KEYSTORE KEYSTORE_PASSWORD_FILE
#   LIBS  a folder from get-libraries.sh, its part "libs"
#   OUT   the folder that build.sh filled, with the same key
#
# Needs JDK 21, aapt and openssl.
set -euo pipefail
android=$(realpath "$1"); libs=$(realpath "$2"); out=$(realpath "$3"); keystore=$(realpath "$4"); password=$(realpath "$5")
test="$(cd "$(dirname "$0")" && pwd)"; app="$test/../app"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir "$work/gen" "$work/classes"
alias=$(keytool -list -keystore "$keystore" -storepass:file "$password" 2> /dev/null | grep PrivateKeyEntry | head -1 | cut -d, -f1)
keytool -exportcert -keystore "$keystore" -storepass:file "$password" -alias "$alias" -file "$work/key.cer" 2> /dev/null
aapt package -f -m -J "$work/gen" -M "$app/AndroidManifest.xml" -S "$app/res" -I "$android"
javac -nowarn -encoding UTF-8 -cp "$libs/*:$android" -d "$work/classes" $(find "$app/src" "$work/gen" -name '*.java') "$test/PartsTest.java"
java -Dupdate="$out/update.aura" -Dcert="$work/key.cer" -cp "$work/classes:$libs/*:$android" org.junit.runner.JUnitCore PartsTest
