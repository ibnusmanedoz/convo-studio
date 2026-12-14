# Convo Studio (STATE)

Native Android app (Kotlin/Compose + pure-Java core) that turns a two-speaker script
into mastered conversation audio using the free Microsoft Edge TTS websocket voices.
No paid API, no server, no API key.

## Repo / build
- Repo: ibnusmanedoz/convo-studio (public). Pushes: explicit token URL (no "origin" remote).
- CI: .github/workflows/build.yml -> :app:assembleRelease -> rolling release tag "latest"
  asset ConvoStudio.apk (https://github.com/ibnusmanedoz/convo-studio/releases/latest/download/ConvoStudio.apk)
- Core is pure Java (app/src/main/java/com/kashmoni/convo/): EdgeTts, EdgeToken (Sec-MS-GEC v2),
  Dsp, WavWriter, ConvoScript, ConvoEngine, Mp3Decoder (Android MediaExtractor/MediaCodec).
- UI: MainActivity.kt (Compose: script box, voices, rate, gap, lead, tail, master, Generate,
  play/pause/seek, tap-a-line jump, Share, Save WAV to Downloads via MediaStore).
- Local JVM test tools (not shipped, gitignored): jvmtest/ (PipelineTest + FfmpegDecoder), jvmlib/.
- Local Gradle cannot run :app (no Android SDK in Termux); :app is verified only by CI.

## Version / status (2026-12-14)
- First working APK: CI run 49410468283 green on commit da8ed0e; release "latest"
  ConvoStudio.apk 6.5 MB; copied to phone /sdcard/Download/ConvoStudio.apk and installer opened.
- JVM end-to-end test passed earlier: 22 lines, 67.0 s, voices en-US-AvaMultilingualNeural /
  en-US-RogerNeural, gap 0.35, lead 0.8, tail 1.2, master warm; RMS 0.0710, peak 0.8477.

## Recent changes (newest first)
- 2026-12-14 da8ed0e: hoist LocalContext in ResultCard (composable call inside onClick compile error).
- 2026-12-14 7af13f6: remove duplicate ic_launcher_background color resource.
- 2026-12-14 e9a6eda: initial scaffold + workflow.

## Known problems
- Not yet tested on the phone with a real generation (install was just triggered).

## Next steps
- Install APK, run a short 2-speaker script, check timing/mastering and that Save WAV and Share work.
- Ideas: WAV export size is large (uncompressed 48 kHz) — could add MP3/AAC export; voice list is
  a short curated set; no script file import yet.
- Reference implementation kept untouched in ~/KashMoniProjects/convo-tts (convogen.py).
