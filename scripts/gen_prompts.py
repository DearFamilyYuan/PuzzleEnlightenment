#!/usr/bin/env python3
"""Generate the idle hint voice prompt with edge-tts.

Spoken when the child stops dragging shapes for 5 seconds:

  app/src/main/res/raw/prompt.wav     -> English (default)
  app/src/main/res/raw-zh/prompt.wav  -> Chinese (zh*)

GameView loads R.raw.prompt, so the locale resource rule selects the
language automatically (English for every non-Chinese system).

Voices:
  zh  zh-CN-XiaoyiNeural  - cartoon girl voice
  en  en-US-AnaNeural     - child voice (falls back to JennyNeural)

Requires: pip package edge-tts (network to Microsoft speech services)
and ffmpeg on PATH. Re-runnable; outputs are overwritten.
"""
import os
import re
import subprocess
import sys
import tempfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
RAW = os.path.join(ROOT, "app", "src", "main", "res", "raw")        # English
RAW_ZH = os.path.join(ROOT, "app", "src", "main", "res", "raw-zh")  # Chinese

ZH_TEXT = "把图形拖到一样的凹槽里"
EN_TEXT = "Drag each shape into the matching hole!"

TARGET_PEAK_DB = -1.5
SILENCE_DB = "-45dB"
MIN_DUR, MAX_DUR = 1.0, 6.0
RATE = "-8%"


def run(cmd):
    p = subprocess.run(cmd, capture_output=True, text=True)
    if p.returncode != 0:
        sys.exit(f"FAILED: {' '.join(cmd)}\n{p.stderr[-2000:]}")
    return p


def probe(path):
    p = subprocess.run(["ffmpeg", "-y", "-i", path, "-f", "null", "-"],
                       capture_output=True, text=True)
    m = re.search(r"Duration: (\d+):(\d+):(\d+\.\d+)", p.stderr)
    dur = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3))
    mv = re.search(r"max_volume: (-?\d+\.\d+) dB", p.stderr)
    peak = float(mv.group(1)) if mv else 0.0
    return dur, peak


def synth(text, voice, out_mp3):
    run([sys.executable, "-m", "edge_tts",
         f"--voice={voice}", f"--rate={RATE}",
         f"--text={text}", f"--write-media={out_mp3}"])


def process(mp3, out_wav):
    """Normalize like every other bundled clip: mono 44.1 kHz, silence
    trim, peak -1.5 dBFS, 15 ms fades."""
    mono = out_wav + ".mono.wav"
    trim = out_wav + ".trim.wav"
    run(["ffmpeg", "-y", "-i", mp3, "-ar", "44100", "-ac", "1", mono])
    af = (f"silenceremove=start_periods=1:start_duration=0:start_threshold={SILENCE_DB},"
          "areverse,"
          f"silenceremove=start_periods=1:start_duration=0:start_threshold={SILENCE_DB},"
          "areverse")
    run(["ffmpeg", "-y", "-i", mono, "-af", af, trim])
    dur, peak = probe(trim)
    if dur < MIN_DUR:
        trim = mono
        dur, peak = probe(trim)
    if dur > MAX_DUR:
        capped = out_wav + ".cap.wav"
        run(["ffmpeg", "-y", "-i", trim, "-t", str(MAX_DUR), capped])
        trim = capped
        dur, peak = probe(trim)
    gain = TARGET_PEAK_DB - peak
    fade_st = max(0.0, dur - 0.015)
    af2 = f"volume={gain:.2f}dB,afade=t=in:d=0.015,afade=t=out:st={fade_st:.3f}:d=0.015"
    run(["ffmpeg", "-y", "-i", trim, "-af", af2, "-ar", "44100", "-ac", "1", out_wav])
    for tmp in (mono, trim, out_wav + ".cap.wav"):
        if os.path.exists(tmp):
            os.remove(tmp)
    dur2, _ = probe(out_wav)
    ok = MIN_DUR <= dur2 <= MAX_DUR + 0.05
    print(f"  {os.path.relpath(out_wav, ROOT)} dur={dur2:.2f}s gain={gain:+.1f}dB "
          f"{'OK' if ok else 'FAIL'}")
    return ok


def pick_en_voice():
    """Prefer the child voice; fall back to JennyNeural."""
    for voice in ("en-US-AnaNeural", "en-US-JennyNeural"):
        with tempfile.NamedTemporaryFile(suffix=".mp3") as tmp:
            try:
                synth("test", voice, tmp.name)
                return voice
            except SystemExit:
                continue
    sys.exit("no usable English edge-tts voice")


def main():
    os.makedirs(RAW, exist_ok=True)
    os.makedirs(RAW_ZH, exist_ok=True)
    en_voice = pick_en_voice()
    print(f"en voice: {en_voice}; zh voice: zh-CN-XiaoyiNeural")
    ok = True
    with tempfile.TemporaryDirectory() as td:
        print("[zh prompt]")
        mp3 = os.path.join(td, "zh.mp3")
        synth(ZH_TEXT, "zh-CN-XiaoyiNeural", mp3)
        ok = process(mp3, os.path.join(RAW_ZH, "prompt.wav")) and ok
        print("[en prompt]")
        mp3 = os.path.join(td, "en.mp3")
        synth(EN_TEXT, en_voice, mp3)
        ok = process(mp3, os.path.join(RAW, "prompt.wav")) and ok
    print("validation:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
