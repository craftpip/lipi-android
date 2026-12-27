#!/usr/bin/env python3
"""Cuts a stop sound of two clicks into its first click (words pasted) and its second (Enter pressed).

  tools/split-stop-sound.py <x_stop.wav> [...]   writes x_insert.wav and x_enter.wav beside each

  tools/split-stop-sound.py --note <x_stop.wav> [...]   for a stop sound of one note (Marimba): writes only
                                                 x_insert.wav, the note a fifth higher; Enter plays x_stop.wav itself

PCM16 only. Each piece starts 2 ms before its click; the first fades out over 8 ms before the second begins. Needs numpy.
"""
import sys
import wave

import numpy as np


def onsets(level, rate):
    """Where the two clicks begin: the first loud moment, and the sharpest rise at least 40 ms later."""
    first = int(np.argmax(level > 0.2))
    step = rate // 1000
    peaks = np.array([level[i:i + step].max() for i in range(0, len(level) - step, step)])
    after = first // step + 40
    rise = peaks[after + 2:] - np.maximum(peaks[after + 1:-1], peaks[after:-2])
    second = (after + 2 + int(np.argmax(rise))) * step
    return first, second


def write(path, frames, like):
    with wave.open(path, "wb") as out:
        out.setparams((like.nchannels, 2, like.framerate, 0, "NONE", "not compressed"))
        out.writeframes(np.clip(np.round(frames), -32768, 32767).astype("<i2").tobytes())


def higher(data, by):
    """The same note played [by] times as fast, so higher and shorter."""
    at = np.arange(0, len(data) - 1, by)
    out = np.stack([np.interp(at, np.arange(len(data)), data[:, c]) for c in range(data.shape[1])], axis=1)
    return out


note = "--note" in sys.argv
for path in [a for a in sys.argv[1:] if a != "--note"]:
    with wave.open(path) as f:
        about = f.getparams()
        data = np.frombuffer(f.readframes(about.nframes), "<i2").reshape(-1, about.nchannels).astype(float)
    ms = about.framerate // 1000
    if note:
        one = higher(data, 1.5)
        one[-30 * ms:] *= np.linspace(1, 0, 30 * ms)[:, None]
        write(path.replace("_stop.wav", "_insert.wav"), one, about)
        print(f"{path}: {len(one) / ms:.0f} ms, peak {abs(one).max() / 32768:.2f}")
        continue
    first, second = onsets(np.abs(data).max(axis=1) / 32768, about.framerate)
    cut = second - 2 * ms
    one = data[max(0, first - 2 * ms):cut].copy()
    one[-8 * ms:] *= np.linspace(1, 0, 8 * ms)[:, None]
    two = data[cut:].copy()
    two[:ms] *= np.linspace(0, 1, ms)[:, None]
    write(path.replace("_stop.wav", "_insert.wav"), one, about)
    write(path.replace("_stop.wav", "_enter.wav"), two, about)
    print(f"{path}: clicks at {first / ms:.0f} and {second / ms:.0f} ms, pieces {len(one) / ms:.0f} and {len(two) / ms:.0f} ms, "
          f"peaks {abs(one).max() / 32768:.2f} and {abs(two).max() / 32768:.2f}")
