# Kash Moni Voices (repo: convo-studio) (STATE)

Native Android app (Kotlin/Compose + pure-Java core) that turns a two-speaker script
into mastered conversation audio: either online Edge TTS voices or the phone's own
offline Android TextToSpeech voices. Edge stays the free default. Optional paid engines via
OpenRouter (key pasted in the AI script section): Qwen Audio 3.1 TTS Flash (v1.5.0) and Google
Gemini 3.8 Flash TTS (v1.6.0, 30 studio voices). No server of our own. Outputs mix.wav,
speaker-A.wav, speaker-B.wav (per-file Share/Save + Save all 3 to Download/KashMoniVoices).

## Repo / build
- Repo: ibnusmanedoz/convo-studio (public). Pushes: explicit token URL (no "origin" remote).
- CI: .github/workflows/build.yml -> :app:assembleRelease -> rolling release tag "latest"
  asset KashMoniVoices.apk (https://github.com/ibnusmanedoz/convo-studio/releases/latest/download/KashMoniVoices.apk)
- Core is pure Java (app/src/main/java/com/kashmoni/convo/): EdgeTts, EdgeToken (Sec-MS-GEC v2),
  Dsp, WavWriter, ConvoScript, ConvoEngine, Mp3Decoder (Android MediaExtractor/MediaCodec).
  QwenTts.java (app module, org.json): POST openrouter.ai/api/v1/audio/speech, model
  qwen/qwen-audio-3.1-tts-flash, voices stored as qwen:<Name>_v3.1, rate -> speed 0.5-2.
  GeminiTts.java: same endpoint, model google/gemini-3.8-flash-tts, 30 voices as gemini:<Name>
  (styles in STYLES/label), response_format pcm (24 kHz mono -> pcmToWav, WAV/MP3 pass-through),
  rate/pitch ignored. ConvoScript splits inline pause0.5 / pause=0.5 markers into extra Line
  pieces (never spoken, real silence).
- UI: MainActivity.kt (Compose: script box, voices, rate, gap, lead, tail, master, Generate,
  play/pause/seek, tap-a-line jump, Share, Save WAV to Downloads via MediaStore).
- Local JVM test tools (not shipped, gitignored): jvmtest/ (PipelineTest + FfmpegDecoder), jvmlib/.
- Local Gradle cannot run :app (no Android SDK in Termux); :app is verified only by CI.

## Version / status (2026-12-15)
- v1.7.0 (versionCode 9): ported from ~/make_convo script_format: negative pause = overlap
  (per-line "(pause=-0.3)" = next line starts 0.3 s before this one ends; clamped -1.0 s max, same
  speaker never overlaps itself; "Natural timing" switch in More settings -> # natural: on, off by
  default: gap jitter, 1-2 word reactions start over the other line's tail and play softer);
  AI prompt asks for quick reactions/interruptions (negative pause, max once per 8 lines);
  optional "Make it human" second LLM pass (AiBlock switch, prefs "human", 40 lines/call, same
  speaker/pause/facts kept, bad lines fall back to the first version, skipped when stopped).
  Tests: jvmtest/NaturalTest.java (32 checks) + ScriptWriterTest.java ALL PASS locally.
  Not ported on purpose: mp3 export, room tone, duet teleprompter.
- v1.2.1 (versionCode 4): + AI script writer (OpenRouter) wired into MainActivity/ConvoViewModel.
  ScriptWriter.java in app module (pure Java): POST https://openrouter.ai/api/v1/chat/completions,
  default model deepseek/deepseek-v4-flash, max_tokens 800, thinking off, usage.include, byte-stable
  prompt for caching, reply cleaned + validated, cost from usage.cost with fee-table fallback.
  jvmtest/ScriptWriterTest.java passes locally (ALL PASS) via build/srt + jvmlib okhttp/okio/kotlin.
  UI: AiCard (key stored in SharedPreferences kmv_ai, topic, tone, model, daily cap 0.05 -> today spend),
  LibraryRow (filesDir/scripts, load/delete). NOT yet verified on the phone.
- v1.2.0 (versionCode 3). CI run 9 green on commit 3709e0f. Asset KashMoniVoices.apk (~6.5 MB)
  downloaded to /sdcard/Download/KashMoniVoices.apk; installer opened from Termux.
- Output names (ConvoScript.outputNames, tested on JVM): KMV_<yyyy-MM-dd_HHmm>_<title-slug|conversation>_
  <1-MIX|2-SPEAKER-A|3-SPEAKER-B>_<voiceSlug[+voiceSlug]>.wav  e.g.
  KMV_2026-12-15_0030_lovers-checking-in-after-work_1-MIX_us-avamultilingual+us-roger.wav.
  Same names are used in cacheDir/out (old files deleted) and in Download/KashMoniVoices.
  (v1.2.1 added the AI writer; offline templates still not built.)
- App renamed to Kash Moni Voices (app_name, header, README). Engine selector: Edge · online /
  Phone · offline. AndroidTts.java wraps TextToSpeech (phone: voices, synthesizeToFile -> WAV).
- Local Gradle cannot run :app; only CI (compileReleaseJavaWithJavac + Kotlin + assembleRelease).

## Recent changes (newest first)
- 2026-12-15 v1.7.0 (versionCode 9): overlap pauses + Natural timing + "Make it human" pass
  (see Version / status). ConvoScript.parseSec accepts negative (clamp MIN_PAUSE -1.0); ConvoEngine
  pauseValue clamps any (pause=..) to [-1, 60] instead of throwing; Options.natural + "natural" cfg
  key; layout()/totalOf()/naturalNote() shared pure helpers; Dsp.levelLine; ScriptWriter.writeLong
  now takes a 9th arg humanize (MainActivity passes aiHuman); KEEP_META keeps "natural".
- 2026-12-15 v1.6.0 (versionCode 8) in CI: Gemini paid engine (GeminiTts.java; engine "gemini",
  savedGeminiVoiceA/B, useGeminiVoices/rememberGeminiVoices, cache dir clips-gemini, 2 jobs,
  shortVoice "Gemini · Name"; ConvoUi VoiceRow "gemini", EngineBlock 2x2 buttons, voiceMenuLabel
  strips engine prefixes; isEdgeVoice() prevents paid ids polluting savedEdge voices) and inline
  pauses (ConvoScript INLINE_PAUSE; leading [pause0.3] tag kept as pause; prose "Pause 30 seconds"
  ignored). JVM check in ~/kcheck (PauseTest) passed: splits, gaps, 30 voices, WAV wrap.
- 2026-12-15 v1.5.0 (versionCode 7): paid Qwen engine alongside Edge/Phone.
  QwenTts.java added; MainActivity engine "qwen" state (savedEdgeVoiceA/B restore, useQwenVoices),
  chooseEngine handles qwen, generate branches to QwenTts.synthesize, shortVoice strips qwen:,
  loadFromLibrary detects engine from voice prefix. ConvoUi: VoiceRow lists QwenTts.VOICES when
  engine==qwen, EngineBlock has a Qwen button, label 13sp. README/STATE updated.
  STILL OPEN: ConvoEngine.synthCached cache key not namespaced by engine; decide key field reuse
  (currently uses the AI section OpenRouter key); confirm voice list/cost.
- 2026-12-15 v1.4.0 (versionCode 6), CI run 49426395089 green on 19e449e: UI fixes requested by the user
  ("UI enters into the navbar/notifications panel", wants Material You). MainActivity: enableEdgeToEdge(),
  scheme = dynamicDark/LightColorScheme on API 31+ (else M3 baseline), chosen by isSystemInDarkTheme();
  Surface(background -> surface). ConvoUi root BoxWithConstraints gets .systemBarsPadding().imePadding()
  so nothing is under the status bar, gesture pill or keyboard. Cards: shapes.large, surfaceContainerLow
  (AI card) / surfaceContainerHigh (result), dividers outlineVariant. Length chips now 5/15/30/60 min.
  themes.xml: light parent android:Theme.Material.Light.NoActionBar; values-night dark parent
  android:Theme.Material.NoActionBar (was one fixed dark theme). APK: /sdcard/Download/KashMoniVoices-1.4.0.apk.
- 2026-12-15 v1.3.0 (versionCode 5) in CI: long scripts (up to ~1 h). ScriptWriter multi-part
  writeLong (1000 tok/part, 46 lines/part, 4 min/part clamp 1..12, per-part prompts, Result.cancelled);
  Dsp.Masterer + WavWriter.Stream; ConvoEngine.generateToFiles streams chunk by chunk
  (Result.streamed/cancelled, Cancelled exception). AI UI: Length chips 5/15/30/45 min, shows parts
  and worst-case $ for the job, Stop; daily cap counts all parts. Generate has progress + Stop.
  UI moved to ConvoUi.kt, two-pane (BoxWithConstraints >= 760dp) or one column, simpler styling.
  CI run 12 green on 9454701 (first run failed: fmtTime brace cut by the UI split). APK is
  /sdcard/Download/KashMoniVoices-1.3.0.apk. NOT yet tested on the phone (30-min render pending).
- 2026-12-15 v1.2.1 live: run 10 failed (duplicate @Composable / EngineButton lost its annotation),
  fixed in 5c28915, run 11 success. Probe of the endpoint with a bad key -> 401, JSON error
  shape confirmed. Still to test: real key call, card layout on a small screen, library load/delete.
- 2026-12-15 v1.2.1: AI script writer card (OpenRouter/DeepSeek), saved-script library; prices in
  ScriptWriter.price() refreshed against or_models.json (v4-flash 0.09/0.18, -0731 0.06/0.18,
  v4.1-flash 0.10/0.48, v4.1-flash-1017 0.03/0.26, v4.1-flash-1214 0.10/0.40, v4-pro 0.75/1.56).
- 2026-12-15 3709e0f: distinct self-describing output file names (v1.2.0); README naming section.
- 2026-12-15 b498be3: AndroidTts compile fixes (Set<Voice> getVoices, setSpeechRate/setPitch instead
  of nonexistent KEY_PARAM_RATE/PITCH).
- 2026-12-15 bcc6fb3: chooseEngine (was setEngine, JVM clash with engine property); 9ecbac5 restored
  @Composable on VoiceDropdown; f66bcb0/4189290 fixed duplicate @Composable on EngineButton.
- 2026-12-14: offline phone engine, 3-file output (mix/A/B), Save all 3, rename v1.1.0.
- 2026-12-14 da8ed0e: hoist LocalContext in ResultCard; 7af13f6 duplicate color resource; e9a6eda scaffold.

## Known problems
- v1.6.0 (Gemini) and v1.7.0 (overlap/natural/human pass) NOT yet tested on the phone; the
  "Make it human" pass and the new AI prompt rules are untested against the real OpenRouter API.
- Not yet verified end-to-end on the phone: need to tap Install, then test Edge and Phone engines,
  the 3-file list, Save all 3, Share.
- Pitch param is ignored by the phone Android engine (only rate is applied).
- AI key lives in plain SharedPreferences (kmv_ai) — private to the app, but not encrypted.
- No offline templates yet (planned in the hybrid idea); only AI writer + saved-script library.
- ScriptWriter is untested against the real OpenRouter endpoint (no key on the dev side).

## Next steps
- Check v1.4.0 on the phone in light and dark mode (and with keyboard open): header below status bar,
  buttons above nav bar, colours follow the wallpaper.
- Install APK, run a short 2-speaker script, check timing/mastering and that Save WAV and Share work.
- Ideas: WAV export size is large (uncompressed 48 kHz) — could add MP3/AAC export; voice list is
  a short curated set; no script file import yet.
- Reference implementation kept untouched in ~/KashMoniProjects/convo-tts (convogen.py).
