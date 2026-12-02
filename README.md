# Shape Puzzle (拼图启蒙)

A first puzzle for toddlers: 2-8 chunky shapes sit at the bottom of the
screen, matching holes wait on the board above. Drag a shape over its own
hole and it locks in with a "click", a chime and a little burst of
confetti. Drop it anywhere else and it simply floats back - never an error
sound, never a penalty, never a fail state.

Pure Kotlin, custom `View` rendering, zero third-party dependencies, no
network access.

There are eight shapes (circle, square, triangle, star, heart, flower, fish,
cat) that differ clearly in both silhouette and color, so matching never
depends on reading or fine motor control. Difficulty ramps slowly: the
first board has 2 pieces and every board after that adds one more until all
8 shapes are in play; then it falls back to 2 and climbs again - a gentle
sawtooth that never stops challenging without overwhelming. The holes are
shuffled into a different order than the tray on every board, so the answer
can never be guessed from position. When every hole is filled the whole
board erupts in applause and confetti, a star is awarded, and a fresh
board arrives.

## Screenshots

| First board (2 pieces) | Four-piece board | Hardest board (8 pieces) | Board complete |
|---|---|---|---|
| ![2 pieces](docs/screenshot_round.png) | ![2x2 grid](docs/screenshot_grid4.png) | ![8 pieces](docs/screenshot_grid8.png) | ![celebration](docs/screenshot_celebrate.png) |

## Features

- Pure Android framework APIs + Kotlin stdlib - no Jetpack, no libraries
- Custom `View` game loop driven by `Choreographer`, multi-touch drag
- Difficulty ramps 2 -> 8 pieces then falls back and climbs again; the
  hole order is shuffled against the tray every board (1 row up to 3
  pieces, 2 rows from 4 up to 8)
- Forgiving by design: snap radius is 1.45x the hole radius, pieces float
  home on a miss, idle pieces wiggle to invite a grab
- Lock-in tween with a slight overshoot, drop shadow, pop scale, ring and
  confetti on every successful snap
- Idle dots drift up the background; a pulsing hint line until the first
  drag of each round
- Idle voice nudge: if no shape has been touched for 5 seconds the game
  speaks the hint aloud ("把图形拖到一样的凹槽里" / "Drag each shape into the
  matching hole!") and repeats it every 5 seconds; touching a piece cuts
  the voice off immediately (res/raw = English, res/raw-zh = Chinese)
- On-screen text follows the system language, English by default
  (res/values = English, res/values-zh = Chinese)
- 10-minute sessions: when time is up the game stops on its own and a
  friendly bilingual (en/zh) voice reminder repeats until the parent steps
  in, so kids willingly put the phone down
- Sound effects:
  - `snap.wav` (the lock-in click) and `ding.wav` (the reward chime) are
    synthesized by `scripts/gen_sounds.py` (pure Python, stdlib only -
    regenerate any time)
  - `cheer.wav` (applause) is inherited from the Small Animals Bathing
    project (itself from Pop Bubbles) - see the credits table below
  - `timer_notice*.wav` (the time-up reminder) come from Small Animals
    Bathing's `scripts/gen_notices.py` (edge-tts)
- Immersive fullscreen, portrait-only, survives rotation / dark-mode /
  resize without resetting the board; back key swallowed, no exit button
- minSdk 21 / targetSdk 33

## Building

Open the project in Android Studio (Hedgehog or newer) and run, or build
from the command line with the included Gradle wrapper (JDK 17+):

```bash
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/PuzzleEnlightenment-debug.apk
```

Install on a device:

```bash
adb install -r app/build/outputs/apk/debug/PuzzleEnlightenment-debug.apk
```

No build environment? Grab the signed APK from the
[Releases](https://github.com/DearFamilyYuan/PuzzleEnlightenment/releases)
page and sideload it — no build environment needed.

### Release signing (optional)

Release builds are unsigned unless you provide a keystore. Copy the
template and fill in your own values - both files are git-ignored:

```bash
cp keystore.properties.example keystore.properties
```

## Project layout

```
app/src/main/java/com/alair/puzzleenlightenment/
  GameView.kt         # game loop, drag & snap logic, celebration, HUD
  ShapeRenderer.kt    # the eight shapes (solid piece + recessed hole)
  MainActivity.kt     # fullscreen host + time-up reminder loop
  SplashActivity.kt   # brief "Created By Alair" splash
app/src/main/res/raw/        # English-default sound effects (wav)
app/src/main/res/values/     # English-default strings
app/src/main/res/values-zh/  # Chinese strings (zh* locales)
scripts/gen_sounds.py        # regenerates snap/ding wav files (synth)
scripts/gen_prompts.py       # regenerates the idle hint voice (edge-tts)
scripts/gen_notices.py       # regenerates the time-up voice prompts
```

## Sound credits

| Sound | Origin | License |
|---|---|---|
| `snap.wav`, `ding.wav` | Synthesized by `scripts/gen_sounds.py` | script-generated |
| `cheer.wav` | Inherited from the Small Animals Bathing project (originally synthesized by Pop Bubbles' `gen_sounds.py`) | script-generated |
| `prompt.wav` (en + zh) | Generated by `scripts/gen_prompts.py` (edge-tts: `zh-CN-XiaoyiNeural` / `en-US-AnaNeural`) | script-generated voice clips |
| `timer_notice.wav`, `timer_notice_en.wav` | Generated by `scripts/gen_notices.py` (edge-tts: `zh-CN-XiaoyiNeural` / `en-US-AnaNeural`) | script-generated voice clips |

## License

MIT - see [LICENSE](LICENSE).
