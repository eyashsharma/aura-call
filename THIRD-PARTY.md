# Parts by others

Aura Call is under the GNU General Public License, version 3 (`LICENSE`). These parts have their own terms.

## In this repository and in the app

| Part | Where | License |
| --- | --- | --- |
| [proot](https://github.com/termux/proot), Termux fork, commit 313522956f1b | `app/assets/bin/arm64/proot` and `loader`, source in `native/sources`, one change in `native/build-proot.sh` | GNU GPL, version 2 or later: `native/COPYING.proot` |
| [talloc](https://talloc.samba.org) 2.4.2 | inside `proot`, source in `native/sources` | GNU LGPL, version 3 or later: `native/COPYING.talloc` |
| [musl](https://musl.libc.org) 1.2.4 | inside `proot` | MIT, see below |
| libgcc | inside `proot` | GNU GPL, version 3, with the GCC Runtime Library Exception |
| [Silero VAD](https://github.com/snakers4/silero-vad), the weights | `app/engine/ears/speech.bin`, made by `test/pack-speech-detector.py` | MIT: `app/engine/ears/speech-license.txt` |
| [Doto](https://github.com/oliverlalan/Doto), the dotted font | `app/engine/ui/doto.ttf` | SIL Open Font License 1.1: `app/engine/ui/doto-license.txt` |
| The telephone in the app icon and the status icon, from Google's [Material Icons](https://github.com/google/material-design-icons), scaled | `app/res/drawable` | Apache License 2.0 |
| Test voices, spoken by Kokoro | `test/voices`, made by `test/make-test-voices.py` | The model is under the Apache License 2.0 |

`app/engine/voice/voice` is built from `native/voice.c`, which is part of Aura Call. It uses the header of sherpa-onnx (Apache License 2.0).

`native/build-proot.sh` builds proot again from the sources here. The loader comes out the same to the byte, and proot differs only in the names of build folders that it holds.

## Downloaded by each phone from its makers, not part of this repository

| Part | License |
| --- | --- |
| [Claude Code](https://code.claude.com), from Anthropic's npm package | Anthropic's own terms, not open source |
| [Ubuntu Base](https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/) | Many licenses, listed in the system under `/usr/share/doc` |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), only with the voice Omega | Apache License 2.0. Its library contains espeak-ng, GNU GPL, version 3 |
| [Kokoro](https://huggingface.co/hexgrad/Kokoro-82M), only with the voice Omega | Apache License 2.0 |

## Used to build and test

JDK, aapt, dalvik-exchange, zipalign, apksigner, the Android library of Robolectric, Robolectric, JUnit and Cloudflare's Wrangler for the relay are not in this repository. Each comes under its own license from Ubuntu, Maven Central or npm.

## musl

Copyright © 2005-2020 Rich Felker, et al.

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
