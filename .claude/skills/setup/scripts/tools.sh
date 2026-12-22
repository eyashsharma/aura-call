#!/usr/bin/env bash
# Installs what build.sh needs: Ubuntu packages, and the Android library from Maven Central.
# Leaves alone what is there already.
set -euo pipefail
home="${AURA_CALL_HOME:-$HOME/.aura-call}"
name=android-all-10-robolectric-5803371.jar
path="org/robolectric/android-all/10-robolectric-5803371/$name"
# Maven Central, and Google's copy of it for when that is busy.
sites=(https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2)
sum=a0ad701eedd47bdaefbac1c2cc80dd400c0adea3cccd8a3ad286f79da1ca294c

need=()
java=$(javac -version 2>&1 | grep -oE 'javac [0-9]+' | grep -oE '[0-9]+' | head -1 || true)
[ -n "$java" ] && [ "$java" -ge 17 ] || need+=(openjdk-21-jdk-headless)
for tool in aapt dalvik-exchange zipalign apksigner curl unzip; do
  command -v "$tool" > /dev/null || need+=("$tool")
done
if [ ${#need[@]} -gt 0 ]; then
  command -v apt-get > /dev/null || { echo "This system has no Ubuntu packages. See docker.md."; exit 1; }
  admin=(); [ "$(id -u)" = 0 ] || admin=(sudo)
  echo "Installing: ${need[*]}"
  "${admin[@]}" apt-get update -q
  "${admin[@]}" env DEBIAN_FRONTEND=noninteractive apt-get install -y -q --no-install-recommends ca-certificates "${need[@]}"
fi

mkdir -p "$home"; chmod 700 "$home"
if [ ! -s "$home/android.jar" ]; then
  echo "Downloading the Android library, about 130 MB"
  for site in "${sites[@]}"; do
    curl -fL --retry 2 -C - -o "$home/android.jar.part" "$site/$path" && break
    echo "$site did not work"
  done
  [ -s "$home/android.jar.part" ] || { echo "The library could not be downloaded. Run this again later."; exit 1; }
  if ! echo "$sum  $home/android.jar.part" | sha256sum -c --quiet; then
    rm -f "$home/android.jar.part"
    echo "The library is not the expected one, so it was removed."
    exit 1
  fi
  mv "$home/android.jar.part" "$home/android.jar"
fi
echo "All tools are there."
