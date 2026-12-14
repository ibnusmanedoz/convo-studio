# Kash Moni Voices

Android app that turns a two-speaker script into a finished, mastered conversation recording,
using free Microsoft Edge neural voices (online, no account, no API key, no server) or your
phone's own Text-to-speech voices (fully offline, no internet, no API).

Repo name is still `convo-studio` and the package is still `com.kashmoni.convo` so the app
installs straight over the old Convo Studio build.

## How it works
- You write a script, one line per speaker, e.g.

  ```
  AVA: Hey, did you get my message?
  ROGER: Just now. What's up?
  ```
- The app asks the Edge TTS websocket for each line as MP3 (24 kHz, 96 kbps mono), decodes it
  with Android's own MediaCodec, trims the silence, and lays the lines on a 48 kHz timeline with
  your gaps, lead-in and tail.
- A "master" stage (warm / phone / none) shapes tone and loudness. The result is written as three
  WAV files: the **mix** (both voices) and two **separated tracks**, one per speaker (Speaker A,
  Speaker B, each padded with silence where the other speaker talks) - handy for video editors or
  for feeding a single voice into another call.
- Output files are listed in the app: Share any one of them, or tap **Save all 3** to copy all
  three into `Download/KashMoniVoices`.
- File names are distinct and describe themselves, so a mix and its two speaker tracks always stay
  together and are easy to tell apart later (they sort by date, then by role):

  ```
  KMV_2026-12-15_0030_lovers-checking-in-after-work_1-MIX_us-ava+us-roger.wav
  KMV_2026-12-15_0030_lovers-checking-in-after-work_2-SPEAKER-A_us-ava.wav
  KMV_2026-12-15_0030_lovers-checking-in-after-work_3-SPEAKER-B_us-roger.wav
  ```

  `KMV_` = Kash Moni Voices, then the date and time of the take, the script's `# title:` slug
  (`conversation` if there is no title), the track number and role (1-MIX / 2-SPEAKER-A /
  3-SPEAKER-B) and the voice names. Phone voices show as `phone-en-us-x-sfg-local`.

## Build
The APK is built by GitHub Actions on every push to `main`:

  https://github.com/ibnusmanedoz/convo-studio/releases/latest/download/KashMoniVoices.apk

Locally (needs JDK 17 + Android SDK):

```
./gradlew :app:assembleRelease
```

Gradle wrapper, AGP 8.11.1, Kotlin 2.0.20, Compose BOM 2024.09.02, minSdk 26.

## Voice engines
- **Edge · online** – natural neural voices (Ava, Roger, Brian, ...). Needs internet while generating.
- **Phone · offline** – uses Android's built-in `TextToSpeech` voices. Works with no internet and
  no API. Lower quality; needs offline English voice data installed (Android Settings >
  Text-to-speech). If the phone has none, the app says what to install.

## Layout
- `app/src/main/java/com/kashmoni/convo/` — core, pure Java: `EdgeTts`, `EdgeToken`,
  `ConvoScript`, `ConvoEngine`, `Dsp`, `WavWriter`; Android-only `Mp3Decoder`, `AndroidTts`
  (offline phone voices); Compose UI in `MainActivity.kt`.
- `jvmtest/` — desktop test harness (uses ffmpeg to decode) used during development. Not shipped.

## Use on the phone
1. Install `KashMoniVoices.apk` from Downloads.
2. Choose **Edge · online** or **Phone · offline**, pick the two voices, paste or type the script,
   set gap / lead / tail / master if you want.
3. Tap **Generate**. You get the mix and both speaker tracks — Play, Share any file, or **Save all 3**.
