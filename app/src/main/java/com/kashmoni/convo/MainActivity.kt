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
import androidx.compose.material3.darkColorScheme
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
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = ConvoColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ConvoScreen(viewModel())
                }
            }
        }
    }
}

private val ConvoColors = darkColorScheme(
    primary = Color(0xFFFFB74D),
    onPrimary = Color(0xFF1F1400),
    secondary = Color(0xFF80CBC4),
    background = Color(0xFF0E141B),
    surface = Color(0xFF131C25),
    surfaceVariant = Color(0xFF1C2833),
    onBackground = Color(0xFFE8EEF4),
    onSurface = Color(0xFFE8EEF4),
    onSurfaceVariant = Color(0xFF9FB0BF),
    error = Color(0xFFFF8A80),
)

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

    // "edge" = online natural voices, "phone" = phone TTS (offline, no internet, no API)
    var engine by mutableStateOf("edge")
    var phoneVoices by mutableStateOf<List<String>>(emptyList())
    private var androidTts: AndroidTts? = null
    private var savedEdgeVoiceA = "en-US-AvaMultilingualNeural"
    private var savedEdgeVoiceB = "en-US-RogerNeural"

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

    private fun usePhoneVoices() {
        val list = phoneVoices
        if (list.isEmpty()) return
        val curA = cfg(script, "voiceA")
        if (curA.startsWith(AndroidTts.PREFIX)) return
        val curB = cfg(script, "voiceB")
        if (curA.isNotEmpty()) savedEdgeVoiceA = curA
        if (curB.isNotEmpty()) savedEdgeVoiceB = curB
        script = withMeta(script, "voiceA", list[0])
        script = withMeta(script, "voiceB", list[minOf(1, list.lastIndex)])
    }

    fun generate() {
        if (busy) return
        error = null
        busy = true
        progress = "Reading script…"
        stopPlayback(reset = true)
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val opt = ConvoEngine.Options()
                    opt.jobs = 4
                    val usePhone = engine == "phone"
                    opt.cacheDir = File(app.cacheDir, if (usePhone) "clips-phone" else "clips-edge").apply { mkdirs() }
                    // Phone TTS returns WAV; Edge returns MP3. One decoder handles both.
                    val dec = ConvoEngine.Decoder { bytes ->
                        if (AndroidTts.isWav(bytes)) AndroidTts.decodeWav(bytes, ConvoEngine.SR)
                        else ConvoEngine.decoderDefault(bytes)
                    }
                    val prog = ConvoEngine.Progress { msg -> progress = msg }
                    if (usePhone) {
                        val tts = androidTts ?: throw IllegalStateException("Pick a phone voice first")
                        ConvoEngine.generate(script, opt, dec, prog,
                            ConvoEngine.Synth { text, voice, rate, pitch -> tts.synthesize(text, voice, rate, pitch) })
                    } else {
                        ConvoEngine.generate(script, opt, dec, prog)
                    }
                }
                // Distinct, self-describing names: KMV_<date>_<time>_<title>_<n>-<ROLE>_<voices>.wav
                val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
                val voiceA = cfg(script, "voiceA")
                val voiceB = cfg(script, "voiceB")
                val names = ConvoScript.outputNames(metaValue(script, "title") ?: "", voiceA, voiceB, stamp)
                val outDir = File(app.cacheDir, "out")
                val mixF = File(outDir, names[0])
                val aF = File(outDir, names[1])
                val bF = File(outDir, names[2])
                withContext(Dispatchers.IO) {
                    outDir.mkdirs()
                    outDir.listFiles()?.forEach { if (it != mixF && it != aF && it != bF) it.delete() }
                    WavWriter.writeMono(mixF, res.mix, res.sr)
                    WavWriter.writeMono(aF, res.stemA, res.sr)
                    WavWriter.writeMono(bF, res.stemB, res.sr)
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
                durationSec = res.mix.size / res.sr.toFloat()
                positionSec = 0f
                progress = "Ready"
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

private fun cfg(script: String, key: String): String =
    metaValue(script, key) ?: ConvoScript.DEFAULTS[key] ?: ""

private fun shortVoice(id: String): String =
    if (id.startsWith(AndroidTts.PREFIX)) "Phone · " + id.removePrefix(AndroidTts.PREFIX)
    else id.removePrefix("en-").removeSuffix("Neural")

/** One finished audio file the user can see, share or save. */
data class OutFile(val label: String, val role: String, val file: File)

private fun fmtTime(sec: Float): String {
    val s = if (sec < 0f) 0 else Math.round(sec)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

// ---------------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------------

@Composable
fun ConvoScreen(vm: ConvoViewModel) {
    val ctx = LocalContext.current
    val scroll = rememberScrollState()

    // API 26-28 need the storage permission to write into Downloads
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Kash Moni Voices", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(
            "Write a two-speaker script, tap Generate, and get the mix plus a separate track for each speaker.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            EngineButton("Edge · online", vm.engine == "edge", Modifier.weight(1f)) { vm.chooseEngine("edge") }
            EngineButton("Phone · offline", vm.engine == "phone", Modifier.weight(1f)) { vm.chooseEngine("phone") }
        }
        Text(
            if (vm.engine == "phone")
                "Phone voices run fully offline (no internet, no API) using your phone's Text-to-speech voices. Lower quality than Edge. If none show up, install offline English voice data in Android Settings > Text-to-speech."
            else
                "Edge voices need an internet connection while generating. No account or API key.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = vm.script,
            onValueChange = { vm.script = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
            label = { Text("Script") }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            VoiceDropdown(
                label = "Voice A",
                value = cfg(vm.script, "voiceA"),
                voices = if (vm.engine == "phone") vm.phoneVoices else vm.voices,
                modifier = Modifier.weight(1f)
            ) { vm.script = withMeta(vm.script, "voiceA", it) }
            VoiceDropdown(
                label = "Voice B",
                value = cfg(vm.script, "voiceB"),
                voices = if (vm.engine == "phone") vm.phoneVoices else vm.voices,
                modifier = Modifier.weight(1f)
            ) { vm.script = withMeta(vm.script, "voiceB", it) }
        }

        TextButton(onClick = { vm.showAdvanced = !vm.showAdvanced }) {
            Text(if (vm.showAdvanced) "Hide settings ▴" else "Settings: rate, gap, lead, tail, master ▾")
        }
        if (vm.showAdvanced) AdvancedSettings(vm)

        Button(
            onClick = { vm.generate() },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            if (vm.busy) {
                CircularProgressIndicator(modifier = Modifier.height(20.dp).padding(end = 10.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            }
            Text(if (vm.busy) "Generating…" else "Generate", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        if (vm.busy && vm.progress.isNotEmpty()) {
            Text(vm.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }

        vm.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        if (vm.mixFile != null && !vm.busy) {
            ResultCard(vm, onToast = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() })
        }

        Text(
            "Lines start with A: or B:. # voiceA / voiceB / rateA / rateB / gap / lead / tail / master set the defaults; " +
                "per line you can add (pause=0.8, rate=+5%, pitch=-2Hz, voice=...).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EngineButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier.height(40.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(label, fontSize = 13.sp, maxLines = 1)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.height(40.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(label, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun VoiceDropdown(label: String, value: String, voices: List<String>, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
            Column {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(shortVoice(value), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (v in voices) {
                DropdownMenuItem(
                    text = { Text(v, fontSize = 13.sp, fontWeight = if (v == value) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { onSelect(v); open = false }
                )
            }
        }
    }
}

@Composable
private fun AdvancedSettings(vm: ConvoViewModel) {
    val masters = listOf("warm", "phone", "none")
    var masterOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetaField("Rate A", vm, "rateA", Modifier.weight(1f))
            MetaField("Rate B", vm, "rateB", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetaField("Gap (s)", vm, "gap", Modifier.weight(1f))
            MetaField("Lead (s)", vm, "lead", Modifier.weight(1f))
            MetaField("Tail (s)", vm, "tail", Modifier.weight(1f))
        }
        Box {
            OutlinedButton(onClick = { masterOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Master: ${cfg(vm.script, "master")}", fontSize = 13.sp)
            }
            DropdownMenu(expanded = masterOpen, onDismissRequest = { masterOpen = false }) {
                for (m in masters) {
                    DropdownMenuItem(text = { Text(m, fontSize = 13.sp) }, onClick = {
                        vm.script = withMeta(vm.script, "master", m)
                        masterOpen = false
                    })
                }
            }
        }
    }
}

@Composable
private fun MetaField(label: String, vm: ConvoViewModel, key: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = cfg(vm.script, key),
        onValueChange = { vm.script = withMeta(vm.script, key, it.trim()) },
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
        modifier = modifier
    )
}

@Composable
private fun ResultCard(vm: ConvoViewModel, onToast: (String) -> Unit) {
    val ctx = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your conversation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { vm.togglePlay() }) {
                    Text(if (vm.playing) "❚❚ Pause" else "▶  Play")
                }
                Text(
                    "${fmtTime(vm.positionSec)} / ${fmtTime(vm.durationSec)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val dur = if (vm.durationSec > 0f) vm.durationSec else 1f
            Slider(
                value = vm.positionSec.coerceIn(0f, dur),
                onValueChange = { vm.seek(it) },
                valueRange = 0f..dur,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val mix = vm.mixFile
                OutlinedButton(
                    onClick = { if (mix != null) vm.share(ctx, mix) },
                    modifier = Modifier.weight(1f)
                ) { Text("Share mix") }
                OutlinedButton(onClick = { vm.saveAllToDownloads { msg -> onToast(msg) } }, modifier = Modifier.weight(1f)) { Text("Save all 3") }
            }

            Text("Files", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            for (o in vm.outputs) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(o.label, fontSize = 13.sp)
                        Text(
                            String.format(Locale.US, "%s · %.1f MB", o.file.name, o.file.length() / 1048576.0),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { vm.share(ctx, o.file) }) { Text("Share") }
                }
            }
            Text(
                "Save all 3 copies these exact names into Download/KashMoniVoices, so the mix and both speaker tracks stay together and easy to tell apart.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(vm.report, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            Text("Tap a line to jump there", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            for (c in vm.cues) {
                val active = vm.positionSec >= c.start && vm.positionSec < c.end
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.seek(c.start) }
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        String.format(Locale.US, "%5.1f", c.start),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${c.spk}: ${c.text}",
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
