#!/usr/bin/env bash
# Builds the voice program, app/engine/voice/voice.
#
# Usage: build-voice.sh SHERPA_FOLDER OUT_FILE [COMPILER]
#   SHERPA_FOLDER  unpacked sherpa-onnx-v1.13.8-linux-x64-shared.tar.bz2 from
#                  https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8, for its
#                  header. The archive for arm64, which the app downloads, has none.
#   COMPILER       aarch64-linux-gnu-gcc from Ubuntu 24.04, or gcc for a test on this computer
set -euo pipefail
"${3:-aarch64-linux-gnu-gcc}" -O2 -Wall -Wno-unused-result -s -I"$1/include" \
  -o "$2" "$(dirname "$0")/voice.c" -ldl
