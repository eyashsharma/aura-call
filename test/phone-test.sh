#!/usr/bin/env bash
# Runs PhoneTest on this computer.
#
# Usage: phone-test.sh ANDROID_10_JAR LIBS SDK OUT
#   ANDROID_10_JAR  org.robolectric:android-all:10-robolectric-5803371
#   LIBS            a folder with org.robolectric:robolectric:4.18.1 and all it needs, and JUnit 4
#   SDK             a folder with org.robolectric:android-all:16-robolectric-13921718-2
#   OUT             a folder for the results. Pictures of the screens end up in OUT/pictures
#
# All of it comes from Maven Central. Needs JDK 21, python3 and aapt. The stubs
# folder stands in for the androidx.test library, which this test does not use.
set -euo pipefail
android=$(realpath "$1"); libs=$(realpath "$2"); sdk=$(realpath "$3"); mkdir -p "$4"; out=$(realpath "$4")
test="$(cd "$(dirname "$0")" && pwd)"; app="$test/../app"
framework=$(ls "$sdk"/android-all-16-*.jar)
rm -rf "$out/classes" "$out/assets"
mkdir -p "$out"/{classes,gen,pictures,assets/bin/arm64,assets/engine,config/com/android/tools}

cp "$test/fake-claude.py" "$out/assets/bin/arm64/proot"
cp "$app/assets/bin/arm64/loader" "$out/assets/bin/arm64/loader"
cp -r "$app/engine/ui" "$app/engine/ears" "$app/engine/voice" "$out/assets/engine/"
echo 1 > "$out/assets/engine/build"
aapt package -f -m -J "$out/gen" -M "$app/AndroidManifest.xml" -S "$app/res" -A "$out/assets" -I "$android" -0 "" -F "$out/test.apk"
cat > "$out/config/com/android/tools/test_config.properties" <<P
android_merged_manifest=$app/AndroidManifest.xml
android_merged_assets=$out/assets
android_merged_resources=$app/res
android_resource_apk=$out/test.apk
android_custom_package=app.auracall
P

find "$app/src" "$out/gen" -name '*.java' > "$out/sources"
javac -nowarn --release 8 -encoding UTF-8 -cp "$android" -d "$out/classes" @"$out/sources"
javac -nowarn -encoding UTF-8 -cp "$out/classes:$libs/*:$framework" -d "$out/classes" \
  $(find "$test/stubs" -name '*.java') "$test"/{PhoneTest,HearingTest,Room}.java
opens=()
for package in java.lang java.lang.reflect java.util java.util.concurrent java.io java.net java.nio java.security \
    java.text jdk.internal.access sun.nio.ch; do opens+=(--add-opens "java.base/$package=ALL-UNNAMED"); done
java -Dpictures="$out/pictures" -Dears="$app/engine/ears/speech.bin" -Dvoices="$test/voices" -Drobolectric.offline=true -Drobolectric.dependency.dir="$sdk" \
  -Drobolectric.usePreinstrumentedJars=false "${opens[@]}" \
  -cp "$out/classes:$out/config:$libs/*:$framework" org.junit.runner.JUnitCore ${TESTS:-PhoneTest HearingTest}
