package com.kashmoni.convo

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

// ---------------------------------------------------------------------------------------------
// Screen: one simple column on a phone, two panes on a tablet or in landscape
// ---------------------------------------------------------------------------------------------

@Composable
fun ConvoScreen(vm: ConvoViewModel) {
    val ctx = LocalContext.current

    // API 26-28 need the storage permission to write into Downloads
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val toast: (String) -> Unit = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }

    // The activity draws edge-to-edge, so keep all content inside the safe area: below the
    // status bar, above the navigation bar / gesture pill, and above the keyboard.
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        val wide = maxWidth >= 760.dp
        if (wide) {
            Row(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Header()
                    ScriptBlock(vm, minHeight = 380.dp)
                    VoiceRow(vm)
                    SettingsBlock(vm)
                    Hint()
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    EngineBlock(vm)
                    AiBlock(vm)
                    GenerateBlock(vm)
                    if (vm.mixFile != null && !vm.busy) ResultBlock(vm, toast)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Header()
                ScriptBlock(vm, minHeight = 180.dp)
                VoiceRow(vm)
                EngineBlock(vm)
                AiBlock(vm)
                SettingsBlock(vm)
                GenerateBlock(vm)
                if (vm.mixFile != null && !vm.busy) ResultBlock(vm, toast)
                Hint()
            }
        }
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            "Kash Moni Voices",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
        )
        Text(
            "A/B conversations to audio",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun Hint() {
    Text(
        "One line per turn, starting with A: or B:. Settings are # lines at the top " +
            "(# voiceA: …). Per line you can add (pause=0.8, rate=+5%). Pause anywhere inside a " +
            "line by writing pause0.5, pause=0.5 or pause: 0.5 — e.g. \"Wait... pause0.6 Let me check.\" " +
            "A negative pause starts the next line before this one ends: A (pause=-0.2): I told you. then B: Wait, what?",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// ---------------------------------------------------------------------------------------------
// Script + voices
// ---------------------------------------------------------------------------------------------

/** Rough spoken length: people speak about 150 words a minute. */
private fun scriptStats(vm: ConvoViewModel): String {
    var lines = 0
    var words = 0
    for (l in vm.script.lines()) {
        val t = l.trim()
        if (t.startsWith("A:") || t.startsWith("B:")) {
            lines++
            val body = t.substringAfter(':').substringBefore("(")
            words += body.split(' ', '\t', '\n', ',', '.', ';', '!', '?').count { it.isNotEmpty() }
        }
    }
    val sec = words / 2.5f
    return "$lines lines · $words words · ≈ ${fmtTime(sec)}"
}

@Composable
private fun ScriptBlock(vm: ConvoViewModel, minHeight: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = vm.script,
            onValueChange = { vm.script = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = minHeight),
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            label = { Text("Script") }
        )
        Text(
            scriptStats(vm),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun VoiceRow(vm: ConvoViewModel) {
    val list = when (vm.engine) {
        "phone" -> vm.phoneVoices
        "qwen" -> QwenTts.VOICES.toList()
        "gemini" -> GeminiTts.VOICES.toList()
        else -> vm.voices
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        VoiceDropdown("Speaker A", cfg(vm.script, "voiceA"), list, Modifier.weight(1f)) {
            vm.script = withMeta(vm.script, "voiceA", it)
        }
        VoiceDropdown("Speaker B", cfg(vm.script, "voiceB"), list, Modifier.weight(1f)) {
            vm.script = withMeta(vm.script, "voiceB", it)
        }
    }
}

@Composable
private fun VoiceDropdown(label: String, value: String, voices: List<String>, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(shortVoice(value), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (v in voices) {
                DropdownMenuItem(
                    text = { Text(voiceMenuLabel(v), fontSize = 14.sp, fontWeight = if (v == value) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { onSelect(v); open = false }
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Engine picker
// ---------------------------------------------------------------------------------------------

/** Clean name for a voice in the picker list (no engine prefix, Gemini shows its style). */
private fun voiceMenuLabel(v: String): String = when {
    GeminiTts.isGeminiVoice(v) -> GeminiTts.label(v)
    QwenTts.isQwenVoice(v) -> v.removePrefix(QwenTts.PREFIX).removeSuffix("_v3.1")
    v.startsWith(AndroidTts.PREFIX) -> v.removePrefix(AndroidTts.PREFIX)
    else -> v
}

@Composable
private fun EngineBlock(vm: ConvoViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            EngineButton("Edge · free", vm.engine == "edge", Modifier.weight(1f)) { vm.chooseEngine("edge") }
            EngineButton("Qwen · paid", vm.engine == "qwen", Modifier.weight(1f)) { vm.chooseEngine("qwen") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            EngineButton("Gemini · paid", vm.engine == "gemini", Modifier.weight(1f)) { vm.chooseEngine("gemini") }
            EngineButton("Phone · local", vm.engine == "phone", Modifier.weight(1f)) { vm.chooseEngine("phone") }
        }
        Text(
            when (vm.engine) {
                "phone" ->
                    "Uses your phone's own Text-to-speech voices. Works with no internet; quality is lower than Edge. If the list is empty, install offline English voice data in Android Settings > Text-to-speech."
                "gemini" ->
                    "Gemini 3.8 Flash TTS via OpenRouter — 30 studio voices, each with its own style (shown after the name). Paid: about 1.5 cents per 1000 characters (roughly $0.80 per finished hour) from your OpenRouter balance. Slower than Qwen (one line at a time) and no speed or pitch control, but the pauses still work."
                "qwen" ->
                    "Qwen Audio 3.1 TTS Flash via OpenRouter — natural voices with style control. Paid: about $0.17 per finished hour (roughly 1/10 of a cent per 1000 characters), billed from your OpenRouter balance. Uses the same key as the AI script writer below; Edge stays free."
                else ->
                    "Edge voices need internet while generating. No account or key. Free."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EngineButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier.height(44.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.height(44.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(label, fontSize = 13.sp, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// AI script writer
// ---------------------------------------------------------------------------------------------

@Composable
private fun AiBlock(vm: ConvoViewModel) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Write a script with AI", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    val job = vm.aiJobCeiling()
                    val parts = vm.aiParts()
                    Text(
                        (if (vm.aiMinutes >= 60) "≈ 1 hour" else "≈ ${vm.aiMinutes} min") +
                            " · $parts part" + (if (parts > 1) "s" else "") +
                            (if (job >= 0) " · up to " + String.format(Locale.US, "$%.4f", job) else " · model priced per use") +
                            " · today " + String.format(Locale.US, "$%.4f", vm.aiSpent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { vm.showAi = !vm.showAi }) { Text(if (vm.showAi) "Hide ▴" else "Open ▾") }
            }

            if (vm.showAi) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = vm.aiKey,
                        onValueChange = { vm.aiKey = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("OpenRouter key (stays on this phone)") }
                    )
                    if (vm.aiKey.isNotEmpty()) TextButton(onClick = { vm.aiRememberKey() }) { Text("Save") }
                    if (vm.aiKey.isNotEmpty()) TextButton(onClick = { vm.aiForgetKey() }) { Text("Forget") }
                }

                OutlinedTextField(
                    value = vm.aiTopic,
                    onValueChange = { vm.aiTopic = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    label = { Text("Topic") },
                    placeholder = { Text("two friends stuck in traffic, one is late for a wedding") }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = vm.aiTone,
                        onValueChange = { vm.aiTone = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Tone") }
                    )
                    CapPicker(vm, Modifier.weight(1f))
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Make it human", style = MaterialTheme.typography.labelLarge)
                        Text("Second pass: rewrites the lines to sound spoken, same facts. Costs a bit more.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = vm.aiHuman, onCheckedChange = { vm.aiSetHuman(it) }, enabled = !vm.aiBusy)
                }

                LengthRow(vm)

                OutlinedTextField(
                    value = vm.aiModel,
                    onValueChange = { vm.aiModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Model id (OpenRouter)") }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { vm.writeWithAi() },
                        enabled = !vm.aiBusy && !vm.busy,
                        modifier = Modifier.weight(1f).height(46.dp)
                    ) {
                        if (vm.aiBusy) CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Text(if (vm.aiBusy) "Writing…" else "Write script", fontWeight = FontWeight.SemiBold)
                    }
                    if (vm.aiBusy) {
                        OutlinedButton(onClick = { vm.cancelAi() }, modifier = Modifier.height(46.dp)) { Text("Stop") }
                    }
                }
                vm.aiInfo.takeIf { it.isNotEmpty() && it != "Writing…" }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
                vm.aiError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (vm.library.isNotEmpty()) LibraryRow(vm)
                Text(
                    "Written scripts are saved on the phone, so you can re-generate them any time with the offline engine for free.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LengthRow(vm: ConvoViewModel) {
    val options = listOf(5, 15, 30, 60)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Length", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            for (m in options) {
                val sel = vm.aiMinutes == m
                val mod = Modifier.weight(1f).height(38.dp)
                val pad = PaddingValues(horizontal = 4.dp)
                if (sel) {
                    Button(onClick = { vm.aiSetMinutes(m) }, modifier = mod, contentPadding = pad) { Text("$m min", fontSize = 13.sp, maxLines = 1) }
                } else {
                    OutlinedButton(onClick = { vm.aiSetMinutes(m) }, modifier = mod, contentPadding = pad) { Text("$m min", fontSize = 13.sp, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun CapPicker(vm: ConvoViewModel, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Text("Daily cap $" + String.format(Locale.US, "%.2f", vm.aiCap), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(0.02f, 0.05f, 0.10f, 0.50f, 2.00f).forEach { v ->
                DropdownMenuItem(text = { Text("$" + String.format(Locale.US, "%.2f", v)) }, onClick = {
                    vm.aiSetCap(v); open = false
                })
            }
        }
    }
}

@Composable
private fun LibraryRow(vm: ConvoViewModel) {
    var open by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { open = true },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text("Saved scripts (${vm.library.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                vm.library.take(20).forEach { f ->
                    DropdownMenuItem(
                        text = { Text(vm.libraryTitle(f), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = { vm.loadFromLibrary(f); open = false }
                    )
                }
            }
        }
        TextButton(onClick = { vm.deleteLibrary() }) { Text("Delete", fontSize = 13.sp) }
    }
}

// ---------------------------------------------------------------------------------------------
// Settings (collapsed by default)
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsBlock(vm: ConvoViewModel) {
    Column {
        TextButton(onClick = { vm.showAdvanced = !vm.showAdvanced }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)) {
            Text(if (vm.showAdvanced) "Fewer settings ▴" else "More settings: rate, pauses, mastering ▾")
        }
        if (vm.showAdvanced) AdvancedSettings(vm)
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val nat = cfg(vm.script, "natural").equals("on", ignoreCase = true)
            Column(Modifier.weight(1f)) {
                Text("Natural timing", style = MaterialTheme.typography.labelLarge)
                Text("Varies each pause by rule and lets one-word reactions start before the other line ends.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = nat, onCheckedChange = { on ->
                vm.script = withMeta(vm.script, "natural", if (on) "on" else "off")
            }, enabled = !vm.busy)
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

// ---------------------------------------------------------------------------------------------
// Generate + result
// ---------------------------------------------------------------------------------------------

@Composable
private fun GenerateBlock(vm: ConvoViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { vm.generate() },
                enabled = !vm.busy,
                modifier = Modifier.weight(1f).height(52.dp)
            ) {
                if (vm.busy) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 10.dp).size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                }
                Text(if (vm.busy) "Generating…" else "Generate audio", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            if (vm.busy) {
                OutlinedButton(onClick = { vm.cancelGenerate() }, modifier = Modifier.height(52.dp)) { Text("Stop") }
            }
        }
        if (vm.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (vm.busy && vm.progress.isNotEmpty()) {
            Text(vm.progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        vm.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ResultBlock(vm: ConvoViewModel, onToast: (String) -> Unit) {
    val ctx = LocalContext.current
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Your conversation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { vm.togglePlay() }, modifier = Modifier.height(44.dp)) {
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

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                val mix = vm.mixFile
                OutlinedButton(
                    onClick = { if (mix != null) vm.share(ctx, mix) },
                    modifier = Modifier.weight(1f)
                ) { Text("Share mix", maxLines = 1) }
                OutlinedButton(onClick = { vm.saveAllToDownloads { msg -> onToast(msg) } }, modifier = Modifier.weight(1f)) {
                    Text("Save all 3", maxLines = 1)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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
                "Save all 3 keeps the mix and both speaker tracks together in Download/KashMoniVoices.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(vm.report, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
