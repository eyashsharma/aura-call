#!/usr/bin/env bash
# Shows what this computer has for building Aura Call, and the next step. Changes nothing.
home="${AURA_CALL_HOME:-$HOME/.aura-call}"
root="$(cd "$(dirname "$0")/../../../.." && pwd)"
missing=0
line() { printf '%-22s %s\n' "$1" "$2"; }

system=$(uname -s); [ -r /etc/os-release ] && system="$(. /etc/os-release; echo "$PRETTY_NAME")"
line "System" "$system, $(uname -m)"
line "Free space" "$(df -h "$HOME" | awk 'NR==2 {print $4}')"
command -v apt-get > /dev/null || line "Ubuntu packages" "not available here, see docker.md"

java=$(javac -version 2>&1 | grep -oE 'javac [0-9]+' | grep -oE '[0-9]+' | head -1)
if [ -n "$java" ] && [ "$java" -ge 17 ]; then line "Java kit" "ok, version $java"; else line "Java kit" "missing or older than 17"; missing=1; fi
for tool in aapt dalvik-exchange zipalign apksigner; do
  if command -v "$tool" > /dev/null; then line "$tool" "ok"; else line "$tool" "missing"; missing=1; fi
done
if [ -s "$home/android.jar" ]; then line "Android library" "ok"; else line "Android library" "missing"; missing=1; fi

key=0
if [ -s "$home/signing.keystore" ] && [ -s "$home/password" ]; then line "Signing key" "ok, in $home"; key=1
elif [ -e "$home/signing.keystore" ] || [ -e "$home/password" ]; then line "Signing key" "only one of its two files is there, look for the copy"
else line "Signing key" "none yet"; fi

built=0
if [ -s "$root/out/aura-call.apk" ]; then
  built=1
  newer=$(find "$root/app" "$root/build.sh" -newer "$root/out/aura-call.apk" -type f | head -1)
  if [ -n "$newer" ]; then line "Last build" "older than the source"; built=0; else line "Last build" "ok, out/aura-call.apk"; fi
else line "Last build" "none yet"; fi

if command -v adb > /dev/null; then
  phones=$(adb devices 2> /dev/null | awk 'NR>1 && NF {print $2}' | sort | uniq -c | awk '{print $1" "$2}' | paste -sd, -)
  line "Phone by cable" "${phones:-none connected}"
else line "Phone by cable" "adb is not installed, which is only needed for a cable"; fi

echo
if [ $missing = 1 ]; then echo "Next: step 2, tools"
elif [ $key = 0 ]; then echo "Next: step 3, signing key"
elif [ $built = 0 ]; then echo "Next: step 4, build"
else echo "Next: step 5, onto the phone"; fi
