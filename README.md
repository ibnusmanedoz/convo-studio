# Convo Studio

Android app that turns a two-speaker script into a finished, mastered conversation recording,
using free Microsoft Edge neural voices (no account, no API key, no server).

## How it works
- You write a script, one line per speaker, e.g.

  ```
  AVA: Hey, did you get my message?
  ROGER: Just now. What's up?
  ```
- The app asks the Edge TTS websocket for each line as MP3 (24 kHz, 96 kbps mono), decodes it
  with Android's own MediaCodec, trims the silence, and lays the lines on a 48 kHz timeline with
  your gaps, lead-in and tail.
- A "master" stage (warm / broadcast / neutral / off) shapes tone and loudness, then the result
  is written as a 16-bit stereo WAV you can play, seek, share, or save to Downloads.

## Build
The APK is built by GitHub Actions on every push to `main`:

  https://github.com/ibnusmanedoz/convo-studio/releases/latest/download/ConvoStudio.apk

Locally (needs JDK 17 + Android SDK):

```
./gradlew :app:assembleRelease
```

Gradle wrapper, AGP 8.11.1, Kotlin 2.0.20, Compose BOM 2024.09.02, minSdk 26.

## Layout
- `app/src/main/java/com/kashmoni/convo/` — core, pure Java: `EdgeTts`, `EdgeToken`,
  `ConvoScript`, `ConvoEngine`, `Dsp`, `WavWriter`; Android-only `Mp3Decoder`; Compose UI in
  `MainActivity.kt`.
- `jvmtest/` — desktop test harness (uses ffmpeg to decode) used during development. Not shipped.

## Use on the phone
1. Install `ConvoStudio.apk` from Downloads.
2. Pick the two voices, paste or type the script, set gap / lead / tail / master if you want.
3. Tap **Generate**, then **Play**, **Share** or **Save WAV**.
