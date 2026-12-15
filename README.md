# Kash Moni Voices

Android app that turns a two-speaker script into a finished, mastered conversation recording,
using free Microsoft Edge neural voices (online, no account or key), optional paid Qwen Audio
3.1 TTS Flash or Google Gemini 3.8 Flash TTS voices through your OpenRouter key (same key as
the AI script writer), or your phone's own Text-to-speech voices (fully offline, no internet,
no API).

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

## Write a script with AI (optional, paid, pennies)
The script box is not filled in for you by default, but the app can ask an AI model to write one.
Tap **Write a script with AI** -> **Open** and paste an OpenRouter key (stored only on this phone;
**Forget** removes it). Type a topic, an optional tone, and tap **Write script**.

What the call costs and why it is cheap:
- Model defaults to `deepseek/deepseek-v4-flash` on OpenRouter (any OpenRouter model id can be
  typed in). One call per tap, no retries, no background calls, nothing is sent until you tap.
- Output is capped at 800 tokens and model "thinking" is switched off, so a script cannot run up
  a long bill. Worst case is about **$0.0002 per tap**; a typical script is roughly $0.0001.
- The instruction block (system prompt) is fixed, byte-identical and written as one paragraph with
  no blank lines, and the topic / tone are sent only in the user message. Providers can therefore
  serve it from their prompt cache (cached input is ~20x cheaper on DeepSeek), and the cached
  prefix is not invalidated when your topic changes.
- The response is cleaned and validated (fences and prose removed, `Speaker A:` folded to `A:`,
  per-line `(pause=0.6)` style params kept) before it replaces the script box; your voices and
  audio settings (`voiceA`, `rateA`, `gap`, `master`, ...) are kept.
- After every call the app shows lines, tokens in/out (cached count) and the real cost reported by
  OpenRouter, plus a **daily cap** (default $0.05, pick $0.02 - $2.00) stored in the app; while
  today's total is at or over the cap, the button refuses to send.
- Every written script is saved on the phone (`Saved scripts (N)` row): tap one to load it again
  and generate it with the offline phone engine for free, any number of times. `Delete` clears
  the list. Scripts are plain `# title:` + `A:` / `B:` text files in the app's private folder.

The **Phone** and **Edge** engines keep working without any key; the AI writer and the paid
**Qwen** and **Gemini** voices are the only things that spend OpenRouter credit.

## Pauses inside a line
Write `pause0.5` anywhere in a line (or `pause=0.5`, `pause: 0.5`, `[pause0.5]`) and that spot
becomes real silence of that many seconds - the marker itself is never spoken. Example:

  ```
  A: Wait... pause0.6 Let me check.
  ```

  gives two clips ("Wait..." then, 0.6 s later, "Let me check."), and the gap after "Wait..." is
  exactly 0.6 s (it replaces the default gap for that spot). A marker on its own (`A: pause0.8`)
  is a pause after the previous line. Pauses are just extra pieces of the timeline, so they work
  with every engine (Edge, Qwen, Gemini, Phone). The classic per-line form `(pause=0.8)` still
  sets the gap after the whole line. Plain prose like "Pause 30 seconds to think." is left alone -
  a number only counts when it touches `pause` or follows `=` or `:`.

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
- **Qwen · paid** – Alibaba's Qwen Audio 3.1 TTS Flash through OpenRouter (`/api/v1/audio/speech`),
  15 English voices (`qwen:Emily_v3.1` … `qwen:Donna_v3.1`, stored in the script with the `qwen:`
  prefix so they never clash with Edge or phone ids). Needs the OpenRouter key pasted in the AI
  script section; billed per input character from your OpenRouter balance — roughly $0.17 per
  finished hour, about 1/10 of a cent per 1000 characters (checked 2026-12-15). The rate control
  maps to the API's 0.5-2.0 `speed`; pitch is ignored (the API has none). Edge stays the free default.
- **Gemini · paid** – Google Gemini 3.8 Flash TTS (`google/gemini-3.8-flash-tts`) through the same
  OpenRouter endpoint, with 30 preset studio voices (`gemini:Zephyr` … `gemini:Sulafat`, each with
  its own style shown in the picker, e.g. "Zephyr · Bright"). Returns 24 kHz WAV/PCM which the app
  resamples to 48 kHz. Needs the OpenRouter key; billed per token from your balance — about 1.5
  cents per 1000 characters, roughly $0.80 per finished hour (estimate from the listed
  $9/M audio-token price, checked 2026-12-15). Rate and pitch are ignored (the API has none).
- **Phone · local** – uses Android's built-in `TextToSpeech` voices. Works with no internet and
  no API. Lower quality; needs offline English voice data installed (Android Settings >
  Text-to-speech). If the phone has none, the app says what to install.

## Layout
- `app/src/main/java/com/kashmoni/convo/` — core, pure Java: `EdgeTts`, `EdgeToken`,
  `ConvoScript`, `ConvoEngine`, `Dsp`, `WavWriter`, `QwenTts`, `GeminiTts`; Android-only `Mp3Decoder`,
  `AndroidTts` (offline phone voices); Compose UI in `ConvoUi.kt` (state/logic in `MainActivity.kt`).
- `jvmtest/` — desktop test harness (uses ffmpeg to decode) used during development. Not shipped.

## Use on the phone
1. Install `KashMoniVoices.apk` from Downloads.
2. Choose **Edge · free**, **Qwen · paid**, **Gemini · paid** or **Phone · local**, pick the two voices, paste or type the script,
   set gap / lead / tail / master if you want.
3. Tap **Generate**. You get the mix and both speaker tracks — Play, Share any file, or **Save all 3**.
