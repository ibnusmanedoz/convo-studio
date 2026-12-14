# Kash Moni Voices (repo: convo-studio) (STATE)

Native Android app (Kotlin/Compose + pure-Java core) that turns a two-speaker script
into mastered conversation audio: either online Edge TTS voices or the phone's own
offline Android TextToSpeech voices. No paid API, no server, no API key. Outputs mix.wav,
speaker-A.wav, speaker-B.wav (per-file Share/Save + Save all 3 to Download/KashMoniVoices).

## Repo / build
- Repo: ibnusmanedoz/convo-studio (public). Pushes: explicit token URL (no "origin" remote).
- CI: .github/workflows/build.yml -> :app:assembleRelease -> rolling release tag "latest"
  asset KashMoniVoices.apk (https://github.com/ibnusmanedoz/convo-studio/releases/latest/download/KashMoniVoices.apk)
- Core is pure Java (app/src/main/java/com/kashmoni/convo/): EdgeTts, EdgeToken (Sec-MS-GEC v2),
  Dsp, WavWriter, ConvoScript, ConvoEngine, Mp3Decoder (Android MediaExtractor/MediaCodec).
- UI: MainActivity.kt (Compose: script box, voices, rate, gap, lead, tail, master, Generate,
  play/pause/seek, tap-a-line jump, Share, Save WAV to Downloads via MediaStore).
- Local JVM test tools (not shipped, gitignored): jvmtest/ (PipelineTest + FfmpegDecoder), jvmlib/.
- Local Gradle cannot run :app (no Android SDK in Termux); :app is verified only by CI.

## Version / status (2026-12-15)
- v1.2.0 (versionCode 3). CI run 9 green on commit 3709e0f. Asset KashMoniVoices.apk (~6.5 MB)
  downloaded to /sdcard/Download/KashMoniVoices.apk; installer opened from Termux.
- Output names (ConvoScript.outputNames, tested on JVM): KMV_<yyyy-MM-dd_HHmm>_<title-slug|conversation>_
  <1-MIX|2-SPEAKER-A|3-SPEAKER-B>_<voiceSlug[+voiceSlug]>.wav  e.g.
  KMV_2026-12-15_0030_lovers-checking-in-after-work_1-MIX_us-avamultilingual+us-roger.wav.
  Same names are used in cacheDir/out (old files deleted) and in Download/KashMoniVoices.
  There is NO in-app script generator: only the Script editor pre-filled with DEFAULT_SCRIPT.
- App renamed to Kash Moni Voices (app_name, header, README). Engine selector: Edge · online /
  Phone · offline. AndroidTts.java wraps TextToSpeech (phone: voices, synthesizeToFile -> WAV).
- Local Gradle cannot run :app; only CI (compileReleaseJavaWithJavac + Kotlin + assembleRelease).

## Recent changes (newest first)
- 2026-12-15 3709e0f: distinct self-describing output file names (v1.2.0); README naming section.
- 2026-12-15 b498be3: AndroidTts compile fixes (Set<Voice> getVoices, setSpeechRate/setPitch instead
  of nonexistent KEY_PARAM_RATE/PITCH).
- 2026-12-15 bcc6fb3: chooseEngine (was setEngine, JVM clash with engine property); 9ecbac5 restored
  @Composable on VoiceDropdown; f66bcb0/4189290 fixed duplicate @Composable on EngineButton.
- 2026-12-14: offline phone engine, 3-file output (mix/A/B), Save all 3, rename v1.1.0.
- 2026-12-14 da8ed0e: hoist LocalContext in ResultCard; 7af13f6 duplicate color resource; e9a6eda scaffold.

## Known problems
- Not yet verified end-to-end on the phone: need to tap Install, then test Edge and Phone engines,
  the 3-file list, Save all 3, Share.
- Pitch param is ignored by the phone Android engine (only rate is applied).
- Theme name is still Theme.ConvoStudio (cosmetic).
- User expects "in-app script generation" — not built yet; ask what they want (offline template
  generator from a topic vs. AI/API-written script).

## Next steps
- Install APK, run a short 2-speaker script, check timing/mastering and that Save WAV and Share work.
- Ideas: WAV export size is large (uncompressed 48 kHz) — could add MP3/AAC export; voice list is
  a short curated set; no script file import yet.
- Reference implementation kept untouched in ~/KashMoniProjects/convo-tts (convogen.py).
