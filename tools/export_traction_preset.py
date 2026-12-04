"""Export audioproc's Japanese motor curves for Trainmod's real-time synthesizer."""

import gzip
import json
from pathlib import Path
import struct


def write_curve(output, curve, scale=1):
    output.write(struct.pack(">H", len(curve)))
    for point in curve:
        output.write(struct.pack(">ff", point["x"], point["y"] * scale))


def main():
    root = Path(__file__).resolve().parents[1]
    preset_path = root.parent / "audioproc/presets/japanese_traction_motor.v1.json"
    preset = json.loads(preset_path.read_text())
    layers = preset["layers"]
    for layer in layers:
        if (layer["type"] != "oscillator" or layer["waveform"] != "sine"
                or layer.get("curve_domain", "speed") != "speed"
                or layer.get("amplitude_modulation") or layer.get("frequency_modulation")):
            raise ValueError("Expected speed-controlled sine oscillators without separate modulation")

    asset = root / "src/main/resources/assets/trainmod/sounds/japanese_traction_motor.bin.gz"
    with asset.open("wb") as file, gzip.GzipFile(filename="", fileobj=file, mode="wb", mtime=0) as output:
        # Format version, output gain, layer count, then each oscillator's phase and three curves.
        # The shipped fit's harmonics sum to at most 0.374, leaving headroom for a linear 2.4x gain.
        output.write(struct.pack(">IfH", 1, preset["output_gain"] * 2.4, len(layers)))
        for layer in layers:
            output.write(struct.pack(">f", layer["phase_radians"]))
            write_curve(output, layer["frequency_hz_curve"], 2 ** (layer["detune_cents"] / 1200))
            write_curve(output, layer["amplitude_curve"], layer["gain"])
            write_curve(output, layer["phase_offset_curve"] or [{"x": 0, "y": 0}])


if __name__ == "__main__":
    main()
