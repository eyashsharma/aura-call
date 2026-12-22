#!/usr/bin/env bash
# Downloads what the tests need from Maven Central, about 390 MB.
#
# Usage: get-libraries.sh FOLDER
#   FOLDER/libs gets Robolectric, JUnit and what they need, FOLDER/sdk the Android 16 framework.
set -euo pipefail
sums="$(cd "$(dirname "$0")" && pwd)/libraries.sha256"
mkdir -p "$1/libs" "$1/sdk"
# Maven Central, and Google's copy of it for when that is busy.
sites=(https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2)
get() { # FOLDER GROUP NAME VERSION
  local file="$1/$3-$4.jar" site
  [ -s "$file" ] && return
  for site in "${sites[@]}" "${sites[@]}"; do
    if curl -fsSL -o "$file.part" "$site/${2//./\/}/$3/$4/$3-$4.jar"; then mv "$file.part" "$file"; return; fi
  done
  echo "Could not download $3-$4.jar. Run this again later."; exit 1
}
while read -r group name version; do [ -z "$group" ] || get "$1/libs" "$group" "$name" "$version"; done <<'L'
org.robolectric annotations 4.18.1
org.robolectric junit 4.18.1
org.robolectric nativeruntime 4.18.1
org.robolectric nativeruntime-dist-compat 1.0.20
org.robolectric pluginapi 4.18.1
org.robolectric plugins-maven-dependency-resolver 4.18.1
org.robolectric resources 4.18.1
org.robolectric robolectric 4.18.1
org.robolectric sandbox 4.18.1
org.robolectric shadowapi 4.18.1
org.robolectric shadows-framework 4.18.1
org.robolectric utils 4.18.1
org.robolectric utils-reflector 4.18.1
org.ow2.asm asm 9.11.1
org.ow2.asm asm-commons 9.11.1
org.ow2.asm asm-tree 9.11.1
com.google.auto.value auto-value-annotations 1.11.1
com.google.errorprone error_prone_annotations 2.50.0
com.google.guava failureaccess 1.0.3
com.google.guava guava 33.7.2-jre
com.google.guava listenablefuture 9999.0-empty-to-avoid-conflict-with-guava
com.google.j2objc j2objc-annotations 3.1
com.google.testparameterinjector test-parameter-injector 1.25
com.ibm.icu icu4j 79.1
com.almworks.sqlite4java sqlite4java 1.0.392
javax.annotation javax.annotation-api 1.3.2
javax.inject javax.inject 1
junit junit 4.13.2
org.bouncycastle bcprov-jdk18on 1.86
org.conscrypt conscrypt-openjdk-uber 2.8.0
org.hamcrest hamcrest-core 1.3
org.jspecify jspecify 1.0.1
org.yaml snakeyaml 2.7
L
get "$1/sdk" org.robolectric android-all 16-robolectric-13921718-2
(cd "$1" && sha256sum -c --quiet "$sums") || { echo "Some files are not the expected ones."; exit 1; }
echo "All libraries are in $1"
