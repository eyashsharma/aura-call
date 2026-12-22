#!/usr/bin/env bash
# Looks for private things in what git would publish: keys, passwords, ring addresses, chat links and tokens.
# Run it before a commit or a push. Shows only file names, never what it found.
set -euo pipefail
cd "$(dirname "$0")/../../../.."
if git rev-parse --is-inside-work-tree > /dev/null 2>&1; then
  mapfile -d '' files < <(git ls-files -z --cached --others --exclude-standard)
else
  mapfile -d '' files < <(find . -type f -not -path './out/*' -not -path './.git/*' -print0)
fi
found=0
for file in "${files[@]}"; do
  [ -f "$file" ] || continue
  case "${file,,}" in
    *.keystore|*.jks|*.p12|*.pem|*.apk|*.aura|*/password|password|*.env|*credentials*.json) echo "Private file: $file"; found=1;;
  esac
  if grep -qaE 'aura-[0-9a-f]{40}|BEGIN [A-Z ]*PRIVATE KEY|sk-ant-[A-Za-z0-9_-]{16}|gh[pousr]_[A-Za-z0-9]{30}|session_[0-9A-Za-z]{20}' "$file"; then
    echo "Looks private inside: $file"; found=1
  fi
done
if [ $found = 0 ]; then echo "Nothing private found in ${#files[@]} files"; else exit 1; fi
