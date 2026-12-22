#!/usr/bin/env bash
# Builds a signed APK, and the matching signed update file, without Gradle or
# the Google SDK download.
#
# Usage: build.sh ANDROID_JAR KEYSTORE KEYSTORE_PASSWORD_FILE OUT_FOLDER
#   ANDROID_JAR             the full Android 10 (API 29) framework jar, for example
#                           org.robolectric:android-all:10-robolectric-5803371 from Maven Central
#   KEYSTORE                a key store with one RSA key in it. Keep it out of the repository.
#   KEYSTORE_PASSWORD_FILE  a file that holds its password
#
# OUT_FOLDER gets aura-call.apk to install and update.aura for phones that have the app.
# Needs: JDK, aapt, dalvik-exchange, zipalign and apksigner, all Ubuntu packages.
# app/assets/bin/arm64 must hold proot and loader from native/build-proot.sh.
set -euo pipefail
android=$(realpath "$1"); keystore=$(realpath "$2"); password=$(realpath "$3"); out=$(realpath -m "$4")
root="$(cd "$(dirname "$0")" && pwd)"; app="$root/app"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/gen" "$work/classes" "$work/engine/app/auracall" "$work/assets/engine" "$out"

# --release 8 supplies java.*; the framework jar supplies android.* and org.json.
aapt package -f -m -J "$work/gen" -M "$app/AndroidManifest.xml" -S "$app/res" -I "$android"
find "$app/src" "$work/gen" -name '*.java' > "$work/sources"
javac -nowarn --release 8 -encoding UTF-8 -cp "$android" -d "$work/classes" @"$work/sources"

# The engine and the screen files are apart from the shell, so an update can replace them.
mv "$work/classes/app/auracall/engine" "$work/classes/app/auracall/core" "$work/engine/app/auracall/"
dalvik-exchange --dex --min-sdk-version=26 --output="$work/classes.dex" "$work/classes"
dalvik-exchange --dex --min-sdk-version=26 --output="$work/assets/engine/engine.dex" "$work/engine"
cp -r "$app/engine/ui" "$app/engine/ears" "$app/engine/voice" "$work/assets/engine/"
date +%s > "$work/assets/engine/build"

aapt package -f -M "$app/AndroidManifest.xml" -S "$app/res" -A "$app/assets" -A "$work/assets" \
  -I "$android" -0 "" -F "$work/app.apk"
(cd "$work" && aapt add app.apk classes.dex > /dev/null)
zipalign -f 4 "$work/app.apk" "$work/aligned.apk"
apksigner sign --ks "$keystore" --ks-pass "file:$password" --min-sdk-version 26 --out "$out/aura-call.apk" "$work/aligned.apk"
rm -f "$out/aura-call.apk.idsig"
apksigner verify --min-sdk-version 26 "$out/aura-call.apk"
java "$root/SignUpdate.java" "$work/assets/engine" "$keystore" "$password" "$out/update.aura"
