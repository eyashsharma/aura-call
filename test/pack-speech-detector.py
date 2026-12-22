#!/usr/bin/env python3
"""Packs the weights of the Silero speech detector into app/engine/ears/speech.bin.

Usage: pack-speech-detector.py silero_vad_16k.safetensors OUT_FILE
  The input is in the Python package silero-vad, in silero_vad/data.

Each array is stored as a scale (float) and 16-bit numbers, in the order in which
SpeechDetector reads them. The two bias arrays of the LSTM are added together.
"""
import array, json, struct, sys

source = open(sys.argv[1], "rb").read()
size = struct.unpack("<Q", source[:8])[0]
header, data = json.loads(source[8:8 + size]), source[8 + size:]


def get(name):
    start, end = header[name]["data_offsets"]
    values = array.array("f")
    values.frombytes(data[start:end])
    return values


def pack(values):
    scale = (max(abs(x) for x in values) or 1) / 32767
    return struct.pack("<f", scale) + struct.pack("<%dh" % len(values), *[round(x / scale) for x in values])


out = pack(get("stft_conv.weight"))
for i in "1234":
    out += pack(get(f"conv{i}.weight")) + pack(get(f"conv{i}.bias"))
out += pack(get("lstm_cell.weight_ih")) + pack(get("lstm_cell.weight_hh"))
out += pack([x + y for x, y in zip(get("lstm_cell.bias_ih"), get("lstm_cell.bias_hh"))])
out += pack(get("final_conv.weight")) + pack(get("final_conv.bias"))
open(sys.argv[2], "wb").write(out)
print(len(out), "bytes")
