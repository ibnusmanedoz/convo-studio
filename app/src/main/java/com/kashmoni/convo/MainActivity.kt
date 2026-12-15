package com.kashmoni.convo

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Draw behind the status bar and the navigation bar; the UI keeps its content inside
        // the safe area (see ConvoUi.kt), so nothing hides under the bars.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            // Material You: on Android 12+ take the colours from the phone's wallpaper and
            // follow its light/dark mode. Older phones get the plain Material 3 palette.
            val scheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    ConvoScreen(viewModel())
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Defaults
// ---------------------------------------------------------------------------------------------

private const val DEFAULT_SCRIPT = """# title: Lovers - checking in after work
# voiceA: en-US-AvaMultilingualNeural
# voiceB: en-US-RogerNeural
# rateB: -2%
# gap: 0.35
# lead: 0.8
# tail: 1.2

A: Hey, you. Are you still at the office?
B: Just walked out. Why, are you missing me already?
A: Maybe a little. Today has been one of those days.
B: Oh no. Tell me what happened.
A (pause=0.8): Everything at once. But I don't want to talk about work. I just want to hear your voice.
B: Then close your eyes and pretend I'm right next to you.
A: Hmm, I wish. This bed feels way too big without you.
B: Give me an hour. I'm already on my way.
A: Have you eaten?
B: No. I was kind of hoping you'd ask me that.
A: I made jollof. There's a plate in the fridge with your name on it.
B: Now I'm really driving fast. You know I love your jollof.
A: I know. I know you very well.
B: That's why I'm keeping you.
A (pause=0.7): Hey... say that again.
B: I love you. And not just because of the rice.
A: Hahaha. I love you too. Now drive safely, please.
B: Always, baby. Wait up for me.
A: I'll be right here.
B: See you in a bit.
A: Drive safe. Bye.
B: Bye, love."""

private val FALLBACK_VOICES = listOf(
    "en-US-AvaMultilingualNeural", "en-US-AvaNeural",
    "en-US-AndrewMultilingualNeural", "en-US-AndrewNeural",
    "en-US-BrianMultilingualNeural", "en-US-BrianNeural",
    "en-US-RogerNeural", "en-US-SteffanNeural",
    "en-US-EmmaMultilingualNeural", "en-US-EmmaNeural",
    "en-US-JennyNeural", "en-US-GuyNeural",
    "en-GB-SoniaNeural", "en-GB-RyanNeural", "en-GB-LibbyNeural", "en-GB-ThomasNeural",
    "en-NG-EzinneNeural", "en-NG-AbeoNeural",
    "en-AU-NatashaNeural", "en-AU-WilliamNeural",
    "en-CA-ClaraNeural", "en-CA-LiamNeural",
    "en-IN-NeerjaNeural", "en-IN-PrabhatNeural",
    "en-KE-AsiliaNeural", "en-KE-ChilembaNeural",
    "en-ZA-LeahNeural", "en-ZA-LukeNeural",
)

// ---------------------------------------------------------------------------------------------
// View model: generation + playback
// ---------------------------------------------------------------------------------------------

class ConvoViewModel(app: Application) : AndroidViewModel(app) {

    var script by mutableStateOf(DEFAULT_SCRIPT)
    var voices by mutableStateOf(FALLBACK_VOICES)
    var busy by mutableStateOf(false)
    var progress by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var showAdvanced by mutableStateOf(false)

    // --- AI script writer (OpenRouter). One small paid call per tap; nothing runs in the background.
    private val aiPrefs = app.getSharedPreferences("kmv_ai", Context.MODE_PRIVATE)
    var showAi by mutableStateOf(aiPrefs.getString("key", "").isNullOrEmpty())
    var aiKey by mutableStateOf(aiPrefs.getString("key", "") ?: "")
    var aiModel by mutableStateOf(aiPrefs.getString("model", ScriptWriter.DEFAULT_MODEL) ?: ScriptWriter.DEFAULT_MODEL)
    var aiTopic by mutableStateOf("")
    var aiTone by mutableStateOf("natural, warm")
    var aiBusy by mutableStateOf(false)
    var aiInfo by mutableStateOf("")
    var aiError by mutableStateOf<String?>(null)
    var aiCap by mutableStateOf(aiPrefs.getFloat("cap", 0.05f))
    var aiHuman by mutableStateOf(aiPrefs.getBoolean("human", false))
    var aiSpent by mutableStateOf(aiPrefs.getFloat(spendKey(), 0f))
    var aiMinutes by mutableStateOf(aiPrefs.getInt("minutes", 30))
    @Volatile private var aiCancel = false
    var library by mutableStateOf<List<File>>(emptyList())

    // "edge" = free online voices, "qwen" / "gemini" = paid OpenRouter voices (same key as the AI writer),
    // "phone" = phone TTS (offline, no internet, no API)
    var engine by mutableStateOf("edge")
    var phoneVoices by mutableStateOf<List<String>>(emptyList())
    private var androidTts: AndroidTts? = null
    private var savedEdgeVoiceA = "en-US-AvaMultilingualNeural"
    private var savedEdgeVoiceB = "en-US-RogerNeural"
    private var savedQwenVoiceA = QwenTts.VOICES[0]
    private var savedQwenVoiceB = QwenTts.VOICES[2]
    private var savedGeminiVoiceA = GeminiTts.VOICES[0]
    private var savedGeminiVoiceB = GeminiTts.VOICES[2]

    var mixFile by mutableStateOf<File?>(null)
    /** Mix + separated speaker tracks, shown in the app and saved together. */
    var outputs by mutableStateOf<List<OutFile>>(emptyList())
    var cues by mutableStateOf<List<ConvoEngine.Cue>>(emptyList())
    var report by mutableStateOf("")
    var durationSec by mutableStateOf(0f)

    var playing by mutableStateOf(false)
    var positionSec by mutableStateOf(0f)

    private var player: MediaPlayer? = null
    private var preparedFile: File? = null
    private var ticker: Job? = null

    init {
        loadVoices()
        refreshLibrary()
    }

    private fun loadVoices() {
        viewModelScope.launch {
            try {
                val live = withContext(Dispatchers.IO) {
                    val arr = JSONArray(EdgeTts.voicesJson())
                    val out = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val short = o.optString("ShortName")
                        if (short.startsWith("en-") && short.endsWith("Neural")) out.add(short)
                    }
                    out
                }
                if (live.size > 10) {
                    // put the curated ones first so Ava / Roger / Brian are easy to reach
                    val curated = FALLBACK_VOICES.filter { it in live }
                    val rest = live.filter { it !in curated }
                    voices = curated + rest
                }
            } catch (_: Throwable) { /* offline: keep the fallback list */ }
        }
    }

    /** Switches between the online Edge voices and the phone's own offline voices. */
    fun chooseEngine(e: String) {
        if (engine == e || busy) return
        error = null
        if (e == "edge") {
            engine = "edge"
            script = withMeta(withMeta(script, "voiceA", savedEdgeVoiceA), "voiceB", savedEdgeVoiceB)
            return
        }
        if (e == "qwen") {
            engine = "qwen"
            useQwenVoices()
            if (aiKey.trim().isEmpty())
                error = "Paid voices use your OpenRouter key — paste it in the AI script section below."
            return
        }
        if (e == "gemini") {
            engine = "gemini"
            useGeminiVoices()
            if (aiKey.trim().isEmpty())
                error = "Paid voices use your OpenRouter key — paste it in the AI script section below."
            return
        }
        engine = "phone"
        if (phoneVoices.isNotEmpty()) { usePhoneVoices(); return }
        busy = true
        progress = "Loading phone voices…"
        viewModelScope.launch {
            try {
                val tts = withContext(Dispatchers.IO) {
                    try { androidTts?.close() } catch (_: Throwable) { }
                    AndroidTts(getApplication()).also { androidTts = it }
                }
                phoneVoices = tts.voiceIds()
                usePhoneVoices()
                progress = ""
            } catch (t: Throwable) {
                engine = "edge"
                script = withMeta(withMeta(script, "voiceA", savedEdgeVoiceA), "voiceB", savedEdgeVoiceB)
                error = "Offline voices not available: ${t.message ?: t.toString()}"
                progress = ""
            } finally {
                busy = false
            }
        }
    }

    /** Paid engine: swap to the Qwen English voices, remembering the Edge pair for later. */
    private fun useQwenVoices() {
        val curA = cfg(script, "voiceA")
        val curB = cfg(script, "voiceB")
        if (QwenTts.isQwenVoice(curA) && QwenTts.isQwenVoice(curB)) return
        if (isEdgeVoice(curA)) savedEdgeVoiceA = curA
        if (isEdgeVoice(curB)) savedEdgeVoiceB = curB
        script = withMeta(withMeta(script, "voiceA", savedQwenVoiceA), "voiceB", savedQwenVoiceB)
    }

    private fun rememberQwenVoices() {
        val curA = cfg(script, "voiceA")
        val curB = cfg(script, "voiceB")
        if (QwenTts.isQwenVoice(curA)) savedQwenVoiceA = curA
        if (QwenTts.isQwenVoice(curB)) savedQwenVoiceB = curB
    }

    /** True only for an online Edge voice name (not a phone/Qwen/Gemini id). */
    private fun isEdgeVoice(v: String): Boolean =
        v.isNotEmpty() && !v.startsWith(AndroidTts.PREFIX) &&
            !QwenTts.isQwenVoice(v) && !GeminiTts.isGeminiVoice(v)

    /** Paid engine: swap to the Gemini voices, remembering the Edge pair for later. */
    private fun useGeminiVoices() {
        val curA = cfg(script, "voiceA")
        val curB = cfg(script, "voiceB")
        if (GeminiTts.isGeminiVoice(curA) && GeminiTts.isGeminiVoice(curB)) return
        if (isEdgeVoice(curA)) savedEdgeVoiceA = curA
        if (isEdgeVoice(curB)) savedEdgeVoiceB = curB
        script = withMeta(withMeta(script, "voiceA", savedGeminiVoiceA), "voiceB", savedGeminiVoiceB)
    }

    private fun rememberGeminiVoices() {
        val curA = cfg(script, "voiceA")
        val curB = cfg(script, "voiceB")
        if (GeminiTts.isGeminiVoice(curA)) savedGeminiVoiceA = curA
        if (GeminiTts.isGeminiVoice(curB)) savedGeminiVoiceB = curB
    }

    private fun usePhoneVoices() {
        val list = phoneVoices
        if (list.isEmpty()) return
        val curA = cfg(script, "voiceA")
        if (curA.startsWith(AndroidTts.PREFIX)) return
        val curB = cfg(script, "voiceB")
        if (isEdgeVoice(curA)) savedEdgeVoiceA = curA
        if (isEdgeVoice(curB)) savedEdgeVoiceB = curB
        script = withMeta(script, "voiceA", list[0])
        script = withMeta(script, "voiceB", list[minOf(1, list.lastIndex)])
    }

    // -------------------------------------------------------------- AI script writer

    private fun spendKey(): String = "spent_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Worst-case price of one tap: today's real prompt size is not known before the call. */
    fun aiCeiling(): Double = ScriptWriter.estimateCost(aiModel, 320, ScriptWriter.MAX_TOKENS)

    /** Number of small API calls a full script needs for the chosen length. */
    fun aiParts(): Int = ScriptWriter.partsForMinutes(aiMinutes)

    fun aiSetMinutes(m: Int) {
        aiMinutes = m
        aiPrefs.edit().putInt("minutes", m).apply()
        aiError = null
    }

    /** Worst-case price of the whole script: every part, plus the "Make it human" chunks when that is on. */
    fun aiJobCeiling(): Double {
        val c = aiCeiling()
        if (c < 0) return -1.0
        var job = c * aiParts()
        if (aiHuman) {
            val chunks = (aiParts() * ScriptWriter.LINES_PER_PART + ScriptWriter.HUMAN_LINES - 1) / ScriptWriter.HUMAN_LINES
            val h = ScriptWriter.estimateCost(aiModel, 760, 820)
            job += (if (h >= 0) h else c) * chunks
        }
        return job
    }

    fun cancelAi() { if (aiBusy) { aiCancel = true; aiInfo = "Stopping after this part…" } }

    fun aiRememberKey() {
        aiPrefs.edit().putString("key", aiKey.trim()).apply()
        aiError = null
    }

    fun aiForgetKey() {
        aiKey = ""
        aiPrefs.edit().remove("key").apply()
        aiError = null
        aiInfo = ""
    }

    fun aiSetHuman(v: Boolean) {
        aiHuman = v
        aiPrefs.edit().putBoolean("human", v).apply()
        aiError = null
    }

    fun aiSetCap(v: Float) {
        aiCap = v
        aiPrefs.edit().putFloat("cap", v).apply()
        aiError = null
    }

    private val KEEP_META = listOf("voiceA", "voiceB", "rateA", "rateB", "pitchA", "pitchB", "gap", "lead", "tail", "master", "natural")

    /** New dialogue, but the user's voices and audio settings survive. */
    private fun keepAudioMeta(old: String, fresh: String): String {
        val keep = KEEP_META.mapNotNull { k -> metaValue(old, k)?.let { "# $k: $it" } }
        if (keep.isEmpty()) return fresh
        val lines = fresh.lines().toMutableList()
        val at = if (lines.firstOrNull()?.startsWith("#") == true) 1 else 0
        lines.addAll(at, keep)
        return lines.joinToString("\n")
    }

    private fun libraryDir(): File = File(getApplication<Application>().filesDir, "scripts").apply { mkdirs() }

    fun refreshLibrary() {
        library = libraryDir().listFiles()?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.name } ?: emptyList()
    }

    fun libraryTitle(f: File): String =
        metaValue(f.readText(), "title") ?: f.name.removeSuffix(".txt")

    fun loadFromLibrary(f: File) {
        try {
            script = f.readText()
            syncEngineToScript()
            error = null
        } catch (_: Throwable) { error = "Could not open that saved script" }
    }

    /** A saved script remembers its voices: follow them so the right engine is selected. */
    private fun syncEngineToScript() {
        val a = cfg(script, "voiceA")
        val b = cfg(script, "voiceB")
        when {
            GeminiTts.isGeminiVoice(a) || GeminiTts.isGeminiVoice(b) -> {
                if (GeminiTts.isGeminiVoice(a)) savedGeminiVoiceA = a
                if (GeminiTts.isGeminiVoice(b)) savedGeminiVoiceB = b
                if (!busy) engine = "gemini"
            }
            QwenTts.isQwenVoice(a) || QwenTts.isQwenVoice(b) -> {
                if (QwenTts.isQwenVoice(a)) savedQwenVoiceA = a
                if (QwenTts.isQwenVoice(b)) savedQwenVoiceB = b
                if (!busy) engine = "qwen"
            }
            a.startsWith(AndroidTts.PREFIX) || b.startsWith(AndroidTts.PREFIX) -> {
                if (phoneVoices.isNotEmpty() && !busy) engine = "phone"
            }
            a.isNotEmpty() && b.isNotEmpty() && !busy -> {
                savedEdgeVoiceA = a
                savedEdgeVoiceB = b
                engine = "edge"
            }
        }
    }

    fun deleteLibrary() {
        libraryDir().listFiles()?.forEach { it.delete() }
        refreshLibrary()
    }

    /**
     * One OpenRouter call -> script in the editor. Guards: key present, topic present, daily cap,
     * single flight (aiBusy), no retries. Cost comes back from OpenRouter (usage.cost) and is
     * added to today's total, which is stored on the phone.
     */
    fun writeWithAi() {
        if (aiBusy) return
        val key = aiKey.trim()
        val topic = aiTopic.trim()
        if (key.isEmpty()) { aiError = "Paste your OpenRouter key first."; return }
        if (topic.isEmpty()) { aiError = "Type a topic, e.g. two friends stuck in traffic."; return }
        val day = spendKey()
        val spentNow = aiPrefs.getFloat(day, 0f)
        val parts = aiParts()
        val job = aiJobCeiling()
        if (spentNow >= aiCap) {
            aiError = "Daily AI budget reached ($" + String.format(Locale.US, "%.2f", aiCap) + "). Raise the cap or wait until tomorrow."
            return
        }
        if (job >= 0 && spentNow + job > aiCap) {
            aiError = "A " + aiMinutes + "-min script needs " + parts + " parts and can cost up to $" +
                String.format(Locale.US, "%.4f", job) + ". That passes today's cap of $" +
                String.format(Locale.US, "%.2f", aiCap) + " (spent $" + String.format(Locale.US, "%.4f", spentNow) +
                "). Raise the cap, shorten the script or use a cheaper model."
            return
        }
        aiError = null
        aiCancel = false
        aiInfo = if (parts > 1) "Writing part 1 of $parts…" else "Writing…"
        aiBusy = true
        val model = aiModel.trim()
        aiPrefs.edit().putString("model", model).apply()
        viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    ScriptWriter.writeLong(key, model, topic, aiTone, null, parts,
                        ScriptWriter.PartProgress { msg, _, _ -> aiInfo = msg },
                        java.util.function.BooleanSupplier { aiCancel }, aiHuman)
                }
                // when stopped early, keep the parts already written in the editor
                script = keepAudioMeta(script, r.script)
                val done = maxOf(1, r.partsDone)
                val charge = if (r.costUsd >= 0) r.costUsd else {
                    // unknown model: charge the ceiling per part, plus the human-pass chunks when one ran
                    val c = aiCeiling()
                    val h = ScriptWriter.estimateCost(model, 760, 820).let { if (it >= 0) it else c }
                    if (c >= 0) c * done + h * r.humanPasses else 0.001
                }
                val totalCharged = spentNow + charge.toFloat()
                aiPrefs.edit().putFloat(day, totalCharged).apply()
                aiSpent = totalCharged
                // keep every written script on the phone -> regenerate any time with the offline engine, free
                val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
                val title = metaValue(script, "title") ?: "conversation"
                try { File(libraryDir(), "KMV_" + stamp + "_" + ConvoScript.slug(title, 28) + ".txt").writeText(script) } catch (_: Throwable) {}
                refreshLibrary()
                val lines = script.lines().count { it.startsWith("A:") || it.startsWith("B:") }
                aiInfo = buildString {
                    if (r.cancelled) append("Stopped early · ")
                    append(lines).append(" lines · ").append(r.partsDone).append(" of ").append(parts).append(" parts")
                    append(" · in ").append(r.promptTokens)
                    if (r.cachedTokens > 0) append(" (").append(r.cachedTokens).append(" cached)")
                    append(" / out ").append(r.completionTokens)
                    if (r.humanPasses > 0) append(" · human pass ×").append(r.humanPasses)
                    if (r.costUsd >= 0) append(" · cost $").append(String.format(Locale.US, "%.5f", r.costUsd))
                    append(" · today $").append(String.format(Locale.US, "%.5f", totalCharged))
                }
            } catch (e: ScriptWriter.ApiException) {
                aiInfo = ""
                aiError = when (e.http) {
                    401 -> "OpenRouter rejected the key (401). Check it in your OpenRouter settings."
                    402 -> "OpenRouter says the account is out of credits (402)."
                    429 -> "Rate limited or out of quota (429). Try again in a minute."
                    else -> e.message ?: ("Request failed (HTTP " + e.http + ")")
                }
            } catch (e: Exception) {
                aiInfo = ""
                aiError = "Could not reach OpenRouter: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                aiBusy = false
            }
        }
    }

    @Volatile private var cancelRequested = false

    /** Stop a running render: synthesis stops at the next line, mastering at the next chunk. */
    fun cancelGenerate() {
        if (busy) { cancelRequested = true; progress = "Stopping…" }
    }

    fun generate() {
        if (busy) return
        error = null
        cancelRequested = false
        busy = true
        progress = "Reading script…"
        stopPlayback(reset = true)
        val app = getApplication<Application>()
        val scriptNow = script
        if (engine == "qwen") rememberQwenVoices()
        if (engine == "gemini") rememberGeminiVoices()
        if (engine == "qwen" || engine == "gemini") aiRememberKey()
        viewModelScope.launch {
            try {
                // names are known before rendering, so the engine can stream straight into the WAV files
                val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
                val voiceA = cfg(scriptNow, "voiceA")
                val voiceB = cfg(scriptNow, "voiceB")
                val names = ConvoScript.outputNames(metaValue(scriptNow, "title") ?: "", voiceA, voiceB, stamp)
                val outDir = File(app.cacheDir, "out")
                val mixF = File(outDir, names[0])
                val aF = File(outDir, names[1])
                val bF = File(outDir, names[2])
                val usePhone = engine == "phone"
                val useQwen = engine == "qwen"
                val useGemini = engine == "gemini"
                val keyNow = aiKey.trim()
                val res = withContext(Dispatchers.IO) {
                    outDir.mkdirs()
                    outDir.listFiles()?.forEach { if (it != mixF && it != aF && it != bF) it.delete() }
                    val opt = ConvoEngine.Options()
                    opt.jobs = if (useQwen || useGemini) 2 else 4
                    opt.cancel = java.util.function.BooleanSupplier { cancelRequested }
                    opt.cacheDir = File(app.cacheDir, when {
                        usePhone -> "clips-phone"
                        useQwen -> "clips-qwen"
                        useGemini -> "clips-gemini"
                        else -> "clips-edge"
                    }).apply { mkdirs() }
                    // Phone and Gemini TTS return WAV; Edge and Qwen return MP3. One decoder handles both.
                    val dec = ConvoEngine.Decoder { bytes ->
                        if (AndroidTts.isWav(bytes)) AndroidTts.decodeWav(bytes, ConvoEngine.SR)
                        else ConvoEngine.decoderDefault(bytes)
                    }
                    val prog = ConvoEngine.Progress { msg -> progress = msg }
                    if (usePhone) {
                        val tts = androidTts ?: throw IllegalStateException("Pick a phone voice first")
                        ConvoEngine.generateToFiles(scriptNow, opt, dec, prog,
                            ConvoEngine.Synth { text, voice, rate, pitch -> tts.synthesize(text, voice, rate, pitch) },
                            mixF, aF, bF)
                    } else if (useQwen) {
                        ConvoEngine.generateToFiles(scriptNow, opt, dec, prog,
                            ConvoEngine.Synth { text, voice, rate, pitch -> QwenTts.synthesize(text, voice, rate, pitch, keyNow, 90) },
                            mixF, aF, bF)
                    } else if (useGemini) {
                        ConvoEngine.generateToFiles(scriptNow, opt, dec, prog,
                            ConvoEngine.Synth { text, voice, rate, pitch -> GeminiTts.synthesize(text, voice, rate, pitch, keyNow, 90) },
                            mixF, aF, bF)
                    } else {
                        ConvoEngine.generateToFiles(scriptNow, opt, dec, prog, mixF, aF, bF)
                    }
                }
                mixFile = mixF
                val nA = shortVoice(voiceA)
                val nB = shortVoice(voiceB)
                outputs = listOf(
                    OutFile("1 · Mix — both voices ($nA + $nB)", "MIX", mixF),
                    OutFile("2 · Speaker A only — $nA", "SPEAKER-A", aF),
                    OutFile("3 · Speaker B only — $nB", "SPEAKER-B", bF)
                )
                cues = res.cues
                report = res.report
                durationSec = res.total
                positionSec = 0f
                progress = "Ready"
            } catch (c: ConvoEngine.Cancelled) {
                progress = ""
                error = null
            } catch (t: Throwable) {
                val msg = t.message ?: t.toString()
                error = if (t is OutOfMemoryError) "Not enough memory for a script this long." else msg.replace("\n", " ")
                progress = ""
            } finally {
                busy = false
            }
        }
    }

    private fun ensurePrepared(): MediaPlayer? {
        val f = mixFile ?: return null
        val p = player ?: MediaPlayer().also { mp ->
            player = mp
            mp.setOnCompletionListener {
                playing = false
                positionSec = durationSec
                ticker?.cancel()
            }
        }
        if (preparedFile != f) {
            p.reset()
            p.setDataSource(f.absolutePath)
            p.prepare()
            preparedFile = f
        }
        return p
    }

    fun togglePlay() {
        try {
            val p = ensurePrepared() ?: return
            if (p.isPlaying) {
                p.pause()
                playing = false
                ticker?.cancel()
            } else {
                if (durationSec > 0f && p.currentPosition >= (durationSec * 1000).toInt() - 50) p.seekTo(0)
                p.start()
                playing = true
                ticker?.cancel()
                ticker = viewModelScope.launch {
                    while (isActive) {
                        val mp = player ?: break
                        try {
                            if (mp.isPlaying) positionSec = mp.currentPosition / 1000f
                        } catch (_: Throwable) { }
                        delay(100)
                    }
                }
            }
        } catch (t: Throwable) {
            error = "Playback failed: ${t.message}"
        }
    }

    fun seek(sec: Float) {
        val target = sec.coerceIn(0f, if (durationSec > 0f) durationSec else 0f)
        try {
            val p = ensurePrepared() ?: return
            p.seekTo((target * 1000).toInt())
            positionSec = target
        } catch (_: Throwable) { /* not ready yet */ }
    }

    private fun stopPlayback(reset: Boolean) {
        ticker?.cancel()
        playing = false
        positionSec = 0f
        if (reset) {
            try { player?.reset() } catch (_: Throwable) { }
            preparedFile = null
        }
    }

    fun share(ctx: Context, f: File) {
        try {
            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "audio/x-wav"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Kash Moni Voices — ${f.name}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(i, "Share ${f.name}"))
        } catch (t: Throwable) {
            error = "Share failed: ${t.message}"
        }
    }

    /** Copies the mix and both separated speaker tracks into Download/KashMoniVoices. */
    fun saveAllToDownloads(onDone: (String) -> Unit) {
        val list = outputs
        if (list.isEmpty()) return
        viewModelScope.launch {
            val msg = try {
                val where = withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    if (Build.VERSION.SDK_INT >= 29) {
                        val resolver = app.contentResolver
                        for (o in list) {
                            val name = o.file.name
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                                put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KashMoniVoices")
                            }
                            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                                ?: throw IllegalStateException("Downloads insert failed")
                            resolver.openOutputStream(uri)?.use { os ->
                                o.file.inputStream().use { it.copyTo(os) }
                            } ?: throw IllegalStateException("cannot open the Downloads file")
                        }
                        "Download/KashMoniVoices"
                    } else {
                        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "KashMoniVoices")
                        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("cannot create ${dir.absolutePath}")
                        for (o in list) {
                            val outFile = File(dir, o.file.name)
                            o.file.inputStream().use { input -> outFile.outputStream().use { input.copyTo(it) } }
                        }
                        dir.absolutePath
                    }
                }
                "Saved ${list.size} files to $where"
            } catch (t: Throwable) {
                "Save failed: ${t.message}"
            }
            onDone(msg)
        }
    }

    override fun onCleared() {
        ticker?.cancel()
        try { player?.release() } catch (_: Throwable) { }
        player = null
        try { androidTts?.close() } catch (_: Throwable) { }
        androidTts = null
        super.onCleared()
    }
}

// ---------------------------------------------------------------------------------------------
// Script directives helpers
// ---------------------------------------------------------------------------------------------

private val DIRECTIVE_RE = Regex("^\\s*#\\s*([A-Za-z][A-Za-z0-9_]*)\\s*:\\s*(.+?)\\s*$")

/** Value of a "# key: value" directive in the script, or null. */
fun metaValue(script: String, key: String): String? {
    for (line in script.lines()) {
        val m = DIRECTIVE_RE.find(line) ?: continue
        if (m.groupValues[1].replace("_", "").equals(key, ignoreCase = true)) return m.groupValues[2]
    }
    return null
}

/** Set (or add) a directive line, keeping the rest of the script untouched. */
fun withMeta(script: String, key: String, value: String): String {
    val lines = script.lines().toMutableList()
    for (i in lines.indices) {
        val m = DIRECTIVE_RE.find(lines[i]) ?: continue
        if (m.groupValues[1].replace("_", "").equals(key, ignoreCase = true)) {
            lines[i] = "# $key: $value"
            return lines.joinToString("\n")
        }
    }
    lines.add(0, "# $key: $value")
    return lines.joinToString("\n")
}

fun cfg(script: String, key: String): String =
    metaValue(script, key) ?: ConvoScript.DEFAULTS[key] ?: ""

fun shortVoice(id: String): String =
    if (id.startsWith(AndroidTts.PREFIX)) "Phone · " + id.removePrefix(AndroidTts.PREFIX)
    else if (QwenTts.isQwenVoice(id)) "Qwen · " + id.removePrefix(QwenTts.PREFIX).removeSuffix("_v3.1")
    else if (GeminiTts.isGeminiVoice(id)) "Gemini · " + GeminiTts.apiVoice(id)
    else id.removePrefix("en-").removeSuffix("Neural")

/** One finished audio file the user can see, share or save. */
data class OutFile(val label: String, val role: String, val file: File)

fun fmtTime(sec: Float): String {
    val s = if (sec < 0f) 0 else Math.round(sec)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}
