#!/usr/bin/env python3
"""Makes the voices in test/voices: c0 to c4 speak for Claude, u0 to u9 for the person.

Usage: make-test-voices.py MODEL VOICES OUT_FOLDER
  MODEL, VOICES  kokoro-v1.0.onnx and voices-v1.0.bin from
                 https://github.com/thewh1teagle/kokoro-onnx/releases/tag/model-files-v1.0
Needs the Python packages kokoro-onnx and soundfile.
"""
import sys
import soundfile
from kokoro_onnx import Kokoro

model, voices, folder = sys.argv[1:]
kokoro = Kokoro(model, voices)
CLAUDE = ["नमस्ते! सुबह के साढ़े सात बज गए हैं। चलो उठ जाओ, आज का दिन बहुत अच्छा है।",
          "पहले थोड़ा पानी पी लो, फिर खिड़की खोलकर ताज़ी हवा में दो मिनट खड़े हो जाओ।",
          "आज मौसम साफ़ रहेगा, दोपहर में थोड़ी गर्मी होगी और शाम को हल्की हवा चलेगी, तो छाता घर पर छोड़ सकते हो।"]
PERSON = ["रुको भाई, मेरी बात सुनो।", "अरे बस करो, कल सुबह पाँच बजे का अलार्म लगा दो।", "नहीं नहीं, आज छुट्टी है।",
          "हाँ बोलो भाई, मैं उठ गया हूँ।", "एक मिनट रुको, मुझे कुछ और पूछना है।"]


def make(name, text, voice, language="hi"):
    sound, rate = kokoro.create(text, voice=voice, lang=language)
    soundfile.write(f"{folder}/{name}.wav", sound, rate, subtype="PCM_16")
    print(name, round(len(sound) / rate, 1), "s", flush=True)


for i, text in enumerate(CLAUDE):
    make(f"c{i}", text, "hf_alpha")
make("c3", CLAUDE[1], "hm_omega")
make("c4", CLAUDE[2], "hm_omega")
for i, text in enumerate(PERSON):
    make(f"u{i}", text, "hm_psi")
make("u5", "Wait, stop. Set an alarm for five in the morning.", "am_michael", "en-us")
make("u6", PERSON[0], "hf_beta")
make("u7", PERSON[1], "hm_omega")
make("u8", "रुको।", "hm_psi")
make("u9", "हाँ।", "hm_psi")
