"""Fit recorded rail impacts and synthesize Trainmod's wheel sounds."""

import argparse
import json
from pathlib import Path
import subprocess
import tempfile
import wave

import numpy as np

RATE = 48000
ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets/trainmod/sounds"
PROFILE = Path(__file__).with_name("running_impact_profiles.json")
BANDS = [70, 150, 300, 600, 1100, 2000, 3600, 6500, 10000]
FRAME_SECONDS = 0.005
REFERENCE_HITS = {
    "wheel_frog": [8.150, 22.800, 29.350, 56.160, 62.500, 73.410, 89.055, 106.475],
    "wheel_switch": [28.320, 32.150, 46.355, 54.540, 75.025, 81.925, 97.245, 100.640],
}


def noise_band(rng, frames, low, high):
    frequencies = np.fft.rfftfreq(frames, 1 / RATE)
    envelope = np.exp(-0.5 * ((frequencies - (low + high) / 2) / ((high - low) / 3)) ** 2)
    envelope[0] = 0
    noise = np.fft.irfft(np.fft.rfft(rng.standard_normal(frames)) * envelope, n=frames)
    return noise / np.std(noise)


def rolling(rng, squeal):
    seconds = np.arange(RATE * 2) / RATE
    if squeal:
        # Irregular flange rub with short, bright streaks instead of sustained oscillator notes.
        scrape = 0.70 * noise_band(rng, len(seconds), 430, 1850)
        edge = 0.24 * noise_band(rng, len(seconds), 1600, 3600)
        ring = 0.35 * noise_band(rng, len(seconds), 1030, 1370)
        chatter = np.clip(0.70 + 0.22 * noise_band(rng, len(seconds), 1, 15), 0.28, 1)
        grip = np.clip(0.28 + 0.28 * noise_band(rng, len(seconds), 2, 9), 0, 1)
        signal = (scrape + edge + ring * grip) * chatter
    else:
        signal = noise_band(rng, len(seconds), 65, 285) + 0.24 * noise_band(rng, len(seconds), 300, 660)
        signal *= 0.88 + 0.10 * np.sin(2 * np.pi * 4.5 * seconds)
    return signal * 0.55 / np.max(np.abs(signal))


def fit_impacts(reference):
    from scipy.signal import butter, sosfiltfilt

    reference_rate = RATE // 2
    samples = np.frombuffer(subprocess.check_output([
        "ffmpeg", "-v", "error", "-i", str(reference), "-ar", str(reference_rate),
        "-ac", "1", "-f", "f32le", "-",
    ]), dtype="<f4")
    frame = round(reference_rate * FRAME_SECONDS)
    profiles = {"reference": reference.name, "bands_hz": BANDS, "frame_seconds": FRAME_SECONDS, "categories": {}}
    for name, times in REFERENCE_HITS.items():
        examples = []
        for at in times:
            start = round((at - 0.18) * reference_rate)
            clip = samples[start:start + 60 * frame]
            if start < 0 or len(clip) != 60 * frame:
                raise ValueError(f"The reference is missing the impact window at {at:.3f} seconds")
            energy = []
            for low, high in zip(BANDS, BANDS[1:]):
                filtered = sosfiltfilt(butter(3, [low, high], fs=reference_rate, btype="bandpass", output="sos"), clip)
                rms_squared = np.mean(filtered.reshape(-1, frame) ** 2, axis=1)
                background = np.median(rms_squared[3:28])
                energy.append(np.maximum(rms_squared[33:57] - background, 0))
            envelope = np.sqrt(energy).T
            peak = np.max(np.linalg.norm(envelope, axis=1))
            if peak < 1e-5:
                raise ValueError(f"No measurable transient at {at:.3f} seconds")
            envelope /= peak
            examples.append(np.round(envelope, 4).tolist())
        profiles["categories"][name] = {"times_seconds": times, "rms_envelopes": examples}
    PROFILE.write_text(json.dumps(profiles, separators=(",", ":")) + "\n")


def render_impacts(rng, profile):
    bands = profile["bands_hz"]
    for name, category in profile["categories"].items():
        envelopes = np.asarray(category["rms_envelopes"])
        median = np.median(envelopes, axis=0)
        time = np.arange(len(median)) * profile["frame_seconds"]
        seconds = np.arange(round(RATE * (time[-1] + 0.012))) / RATE
        for variant, pair in enumerate(np.array_split(envelopes, 4), start=1):
            envelope = 0.55 * median + 0.45 * pair.mean(axis=0)
            signal = np.zeros(len(seconds))
            for column, (low, high) in enumerate(zip(bands, bands[1:])):
                noise = noise_band(rng, len(seconds), low, high)
                signal += noise * np.interp(seconds, time, envelope[:, column], left=0, right=0)
            # Taper away the recording's rolling bed and keep the isolated knock dry.
            signal *= np.minimum(1, seconds / 0.001) * np.clip((0.107 - seconds) / 0.04, 0, 1)
            yield f"{name}_{variant}", signal * 0.72 / np.max(np.abs(signal))


def station_chime():
    mix = np.zeros(round(RATE * 1.02))
    for start, frequency in [(0, 587.33), (0.23, 783.99), (0.47, 659.25)]:
        time = np.arange(round(RATE * 0.51)) / RATE
        shape = np.minimum(1, time / 0.016) * np.exp(-6.5 * time) * np.clip((0.51 - time) / 0.10, 0, 1)
        phase = 2 * np.pi * frequency * time
        tone = shape * (0.70 * np.sin(phase) + 0.18 * np.sin(2 * phase) + 0.055 * np.sin(3 * phase))
        onset = round(start * RATE)
        mix[onset:onset + len(tone)] += tone
    return mix * 0.64 / np.max(np.abs(mix))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reference", type=Path, help="Refit the impact profiles from the Inside Old Train recording")
    args = parser.parse_args()
    if args.reference:
        fit_impacts(args.reference)

    rng = np.random.default_rng(855)
    sounds = {"wheel_rumble": rolling(rng, False), "flange_squeal": rolling(rng, True), "station_chime": station_chime()}
    sounds.update(render_impacts(rng, json.loads(PROFILE.read_text())))
    with tempfile.TemporaryDirectory() as temporary:
        wav = Path(temporary) / "running.wav"
        for name, signal in sounds.items():
            with wave.open(str(wav), "wb") as output:
                output.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
                output.writeframes(np.round(signal * 32767).astype("<i2").tobytes())
            subprocess.run([
                "ffmpeg", "-v", "error", "-y", "-i", str(wav), "-c:a", "libvorbis",
                "-q:a", "5", "-fflags", "+bitexact", str(ASSETS / f"{name}.ogg"),
            ], check=True)


if __name__ == "__main__":
    main()
