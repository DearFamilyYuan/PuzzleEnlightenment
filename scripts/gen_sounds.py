#!/usr/bin/env python3
"""Generate the synthesized sound effects for Shape Puzzle (拼图启蒙).

Outputs into app/src/main/res/raw/ (pure Python stdlib, reproducible):
  snap.wav  - the wooden "click" a piece makes when it locks into its hole
  ding.wav  - bright two-note chime played right after a successful snap

cheer.wav (the applause at the end of a round) and the timer_notice*.wav
voice prompts are copied from the Small Animals Bathing project - see the
Sound credits table in README.md.
"""
import math
import os
import struct
import wave

SR = 44100
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "raw")


def write_wav(name, samples):
    with wave.open(os.path.join(OUT, name), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(
            b"".join(
                struct.pack("<h", max(-32767, min(32767, int(s * 32767))))
                for s in samples
            )
        )


def snap(dur=0.18):
    """Wooden click: a short filtered noise transient (the impact) plus a
    fast-decaying mid-range body tone - reads as a piece locking in place."""
    n = int(SR * dur)
    rnd = 0x0C11CA7E  # fixed seed: identical output on every run

    def nxt():
        nonlocal rnd
        rnd = (rnd * 1103515245 + 12345) & 0x7FFFFFFF
        return rnd / 0x3FFFFFFF - 1.0

    out = []
    hp = 0.0     # high-passed noise (the "tick")
    prev = 0.0
    for i in range(n):
        t = i / SR
        w = nxt()
        hp = 0.72 * (hp + w - prev)   # crude high-pass: keeps the attack bright
        prev = w
        body = (
            math.sin(2 * math.pi * 1150 * t) * 0.7
            + math.sin(2 * math.pi * 1780 * t) * 0.3
        )
        env = math.exp(-t * 46)
        tick = hp * math.exp(-t * 150)
        out.append(0.85 * env * body + 0.45 * tick)
    peak = max(abs(s) for s in out) or 1.0
    return [s / peak * 0.9 for s in out]


def ding(dur=0.9):
    """Two-note chime (C6 -> E6): the little reward after every snap."""
    out = [0.0] * int(SR * dur)

    def strike(start, freq, amp):
        s0 = int(start * SR)
        for i in range(s0, len(out)):
            t = (i - s0) / SR
            env = math.exp(-t * 6.0)
            v = (
                math.sin(2 * math.pi * freq * t)
                + 0.40 * math.sin(2 * math.pi * freq * 2.76 * t)
                + 0.20 * math.sin(2 * math.pi * freq * 5.4 * t)
            )
            out[i] += amp * env * v

    strike(0.0, 1046.5, 0.42)   # C6
    strike(0.14, 1318.5, 0.44)  # E6
    peak = max(abs(s) for s in out) or 1.0
    return [s / peak * 0.85 for s in out]


os.makedirs(OUT, exist_ok=True)
write_wav("snap.wav", snap())
write_wav("ding.wav", ding())
print("wrote: snap.wav ding.wav")
