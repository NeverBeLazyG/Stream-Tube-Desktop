package com.streamtube.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamtube.app.data.tts.AiConnection
import com.streamtube.app.data.tts.AiSettings
import com.streamtube.app.data.tts.OmniApi
import com.streamtube.app.data.tts.TTS_LANGUAGES
import com.streamtube.app.data.tts.TtsAi
import com.streamtube.app.data.tts.TtsAiStore
import com.streamtube.app.data.tts.TtsConfig
import com.streamtube.app.data.tts.TtsStore
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val OkGreen = Color(0xFF34D399)
private val BadRed = Color(0xFFF87171)

/** Settings → Read aloud: the OmniVoice server, voices, AI connections and stream values (as in OmniVoice Reader). */
@Composable
fun TtsSettingsPanel() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(TtsStore.load(ctx)) }
    fun update(c: TtsConfig) { cfg = c; TtsStore.save(ctx, c) }

    var voices by remember { mutableStateOf<List<String>>(emptyList()) }
    var serverOk by remember { mutableStateOf<Boolean?>(null) }
    var loading by remember { mutableStateOf(false) }
    fun loadVoices() {
        scope.launch {
            loading = true
            serverOk = null
            try { voices = OmniApi.voices(cfg.serverUrl); serverOk = true } catch (_: Exception) { serverOk = false } finally { loading = false }
        }
    }
    LaunchedEffect(cfg.serverUrl) { delay(500); loadVoices() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Der Lautsprecher-Knopf unter einem Kommentar liest ihn vor. Noch einmal tippen = Stopp. Lange drücken = erst mit der KI auf Deutsch übersetzen.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = cfg.serverUrl,
            onValueChange = { update(cfg.copy(serverUrl = it.trim())) },
            label = { Text("OmniVoice-Server") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            supportingText = {
                Text(
                    when (serverOk) { true -> "Verbunden · ${voices.size} Stimmen"; false -> "Nicht erreichbar"; null -> "Prüfe …" },
                    color = when (serverOk) { true -> OkGreen; false -> BadRed; null -> MaterialTheme.colorScheme.onSurfaceVariant },
                )
            },
            trailingIcon = {
                IconButton(onClick = { loadVoices() }) {
                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.Refresh, "Testen")
                }
            },
        )

        Section("Sprache und Stimmen")
        Picker("Sprache", cfg.language, TTS_LANGUAGES.map { it.first }, { v -> TTS_LANGUAGES.firstOrNull { it.first == v }?.second ?: v }) { update(cfg.copy(language = it)) }
        val voiceOptions = { cur: String -> if (voices.isEmpty()) listOf(cur) else voices }
        Picker("Deutsch (und Standard)", cfg.voice, voiceOptions(cfg.voice), { it }) { update(cfg.copy(voice = it)) }
        Picker("Türkisch", cfg.voiceTr, voiceOptions(cfg.voiceTr), { it }) { update(cfg.copy(voiceTr = it)) }
        Picker("Englisch", cfg.voiceEn, voiceOptions(cfg.voiceEn), { it }) { update(cfg.copy(voiceEn = it)) }
        LabeledSlider("Tempo", String.format(Locale.GERMANY, "%.2f×", cfg.speed), cfg.speed, 0.5f..1.5f, 19) {
            update(cfg.copy(speed = (it * 20).roundToInt() / 20f))
        }
        OutlinedTextField(
            value = cfg.instruct,
            onValueChange = { update(cfg.copy(instruct = it)) },
            label = { Text("Instruct (optional)") },
            placeholder = { Text("z. B. whispering, very emotional") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Section("KI-Verbindungen (Übersetzen)")
        AiConnections()

        Section("Generierung")
        LabeledSlider("Schritte (num_step)", "${cfg.numStep}", cfg.numStep.toFloat(), 8f..64f, 13) {
            update(cfg.copy(numStep = (it / 4).roundToInt() * 4))
        }
        LabeledSlider("Guidance", String.format(Locale.GERMANY, "%.1f", cfg.guidance), cfg.guidance, 1f..4f, 29) {
            update(cfg.copy(guidance = (it * 10).roundToInt() / 10f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Entrauschen (denoise)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = cfg.denoise, onCheckedChange = { update(cfg.copy(denoise = it)) })
        }

        Section("Streaming")
        Text(
            "Blockgröße: so viel Text geht pro Anfrage an den Server. Chunk-Größe: Ziel der Rampe im Server (25 % → 50 % → 75 % → 100 %).",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LabeledSlider("Blockgröße", "${cfg.blockSize} Zeichen", cfg.blockSize.toFloat(), 500f..5000f, 44) {
            val b = (it / 100).roundToInt() * 100
            update(cfg.copy(blockSize = b, chunkSize = minOf(cfg.chunkSize, b)))
        }
        LabeledSlider("Chunk-Größe", "${cfg.chunkSize} Zeichen", cfg.chunkSize.toFloat(), 100f..1500f, 27) {
            update(cfg.copy(chunkSize = minOf((it / 50).roundToInt() * 50, cfg.blockSize)))
        }
        TextButton(onClick = {
            val d = TtsConfig()
            update(cfg.copy(numStep = d.numStep, guidance = d.guidance, denoise = d.denoise, blockSize = d.blockSize, chunkSize = d.chunkSize))
        }) { Text("Standardwerte") }
    }
}

/** AI connections as in OmniVoice Reader: several entries, one is active. */
@Composable
private fun AiConnections() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ai by remember { mutableStateOf(TtsAiStore.load(ctx)) }
    var testMsg by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun save(n: AiSettings) { ai = n; TtsAiStore.save(ctx, n) }
    fun upd(c: AiConnection) = save(ai.copy(connections = ai.connections.map { if (it.id == c.id) c else it }))

    ai.connections.forEach { c ->
        val isActive = c.id == (ai.active?.id ?: "")
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .border(if (isActive) 1.5.dp else 1.dp, if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = isActive, onClick = { save(ai.copy(activeId = c.id)) })
                Text("Aktiv", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(value = c.name, onValueChange = { upd(c.copy(name = it)) }, singleLine = true, modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    val rest = ai.connections.filter { it.id != c.id }
                    save(AiSettings(if (isActive) rest.firstOrNull()?.id.orEmpty() else ai.activeId, rest))
                }) { Icon(Icons.Outlined.Delete, "Löschen", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Picker(
                "Typ", c.type, listOf(AiConnection.TYPE_GEMINI, AiConnection.TYPE_OPENAI),
                { if (it == AiConnection.TYPE_GEMINI) "Google Gemini (direkt)" else "OpenAI-kompatibel (z. B. OpenRouter)" },
            ) {
                upd(if (it == AiConnection.TYPE_OPENAI) c.copy(type = it, baseUrl = c.baseUrl.ifBlank { "https://openrouter.ai/api/v1" }) else c.copy(type = it))
            }
            OutlinedTextField(value = c.model, onValueChange = { upd(c.copy(model = it.trim())) }, label = { Text("Modell") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (c.type == AiConnection.TYPE_OPENAI) {
                OutlinedTextField(value = c.baseUrl, onValueChange = { upd(c.copy(baseUrl = it.trim())) }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            var show by remember(c.id) { mutableStateOf(false) }
            OutlinedTextField(
                value = c.apiKey, onValueChange = { upd(c.copy(apiKey = it.trim())) }, label = { Text("API Key") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "Zeigen") } },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    testMsg = c.id to "Teste …"
                    scope.launch {
                        testMsg = c.id to try { "✓ Antwort: " + TtsAi.test(c) } catch (e: Exception) { "✗ " + (e.message ?: "Fehler") }
                    }
                }) { Text("Testen") }
                testMsg?.takeIf { it.first == c.id }?.let {
                    Text(
                        it.second, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = if (it.second.startsWith("✓")) OkGreen else if (it.second.startsWith("✗")) BadRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    TextButton(onClick = {
        val n = AiConnection(name = "Neue Verbindung")
        save(ai.copy(connections = ai.connections + n, activeId = ai.activeId.ifBlank { n.id }))
    }) {
        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Verbindung hinzufügen")
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Picker(label: String, value: String, options: List<String>, display: (String) -> String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = display(value), onValueChange = {}, readOnly = true, label = { Text(label) }, singleLine = true,
            trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, null) },
            modifier = Modifier.fillMaxWidth(),
        )
        // A clear layer over the field opens the list (a read-only field eats the taps).
        Box(Modifier.matchParentSize().padding(top = 8.dp).clip(RoundedCornerShape(4.dp)).clickable { open = true })
        DropdownMenu(open, { open = false }) {
            options.forEach { o -> DropdownMenuItem({ Text(display(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}
