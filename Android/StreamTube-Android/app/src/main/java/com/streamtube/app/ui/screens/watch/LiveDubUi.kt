package com.streamtube.app.ui.screens.watch

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamtube.app.player.DUB_LANGUAGES
import com.streamtube.app.player.DubVoice
import com.streamtube.app.player.LiveDub
import kotlinx.coroutines.launch

private val DubBlue = Color(0xFF3EA6FF)

/** The live translation panel, opened by the translate button on the video. */
@Composable
fun LiveDubSheet(dub: LiveDub, onDismiss: () -> Unit) {
    val s by dub.state.collectAsState()
    var settingsOpen by remember { mutableStateOf(!s.hasKey) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Translate, null, tint = DubBlue)
                Spacer(Modifier.width(10.dp))
                Text("Live-Übersetzung", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Outlined.Settings, "Einstellungen") }
            }
            // status
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(if (s.error) Color(0xFFFF5252) else if (s.active) Color(0xFF2BA640) else Color.Gray))
                        Spacer(Modifier.width(10.dp))
                        Text(s.status, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                    if (s.active && s.lastText.isNotBlank()) {
                        Spacer(Modifier.size(6.dp))
                        Text("„…${s.lastText.trim()}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.size(12.dp))
                    Button(
                        onClick = { dub.toggle() }, modifier = Modifier.fillMaxWidth(),
                        colors = if (s.active) ButtonDefaults.buttonColors(containerColor = Color(0xFFCC3333), contentColor = Color.White)
                        else ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    ) { Text(if (s.active) "Stoppen" else "Starten", fontWeight = FontWeight.Bold) }
                }
            }
            // language
            Picker(
                "Übersetzen in", DUB_LANGUAGES.firstOrNull { it.code == s.language }?.name ?: s.language,
                DUB_LANGUAGES.map { it.name },
            ) { dub.setLanguage(DUB_LANGUAGES[it].code) }
            Text(
                "Google berechnet über deinen Schlüssel jede gesendete Audiominute (etwa 0,04 \$ pro Minute). Modell: ${s.model}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // voice
            Column {
                Text("Stimme", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.size(6.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(4.dp)) {
                    DubVoice.entries.forEach { v ->
                        val on = v == s.voice
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                                .clickable { dub.setVoice(v) }.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(v.label, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) }
                    }
                }
                Spacer(Modifier.size(4.dp))
                Text(
                    if (s.voice == DubVoice.Speaker) "Die Übersetzung klingt wie die Person im Video." else "Eine Google-Stimme spricht für alle.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // volumes
            Column {
                Text("Originalton ${(s.originalVolume * 100).toInt()} %", style = MaterialTheme.typography.labelLarge)
                Slider(s.originalVolume, { dub.setOriginalVolume(it) }, valueRange = 0f..1f)
                Text("Übersetzung ${(s.dubVolume * 100).toInt()} %", style = MaterialTheme.typography.labelLarge)
                Slider(s.dubVolume, { dub.setDubVolume(it) }, valueRange = 0f..1f)
                Text(
                    "Originalton auf 0 % = du hörst nur die Übersetzung. Der Originalton gilt nur, solange die Übersetzung läuft.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
        }
    }
    if (settingsOpen) LiveDubSettingsDialog(dub, onDismiss = { settingsOpen = false })
}

/** API key and model, behind the gear. */
@Composable
private fun LiveDubSettingsDialog(dub: LiveDub, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by dub.state.collectAsState()
    var key by remember { mutableStateOf(dub.apiKey()) }
    var model by remember { mutableStateOf(s.model) }
    var show by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gemini-Einstellungen") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Schlüssel aus Google AI Studio (aistudio.google.com → Get API key). Die Live-Übersetzung braucht ein Konto mit Abrechnung.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    key, { key = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Gemini API-Key") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { show = !show }) { Text(if (show) "Verbergen" else "Anzeigen") }
                    OutlinedButton(onClick = {
                        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cb.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { key = it }
                    }) { Text("Einfügen") }
                }
                OutlinedTextField(
                    model, { model = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Modell") }, singleLine = true,
                    placeholder = { Text(LiveDub.DEFAULT_MODEL) },
                    supportingText = { Text("Standard: ${LiveDub.DEFAULT_MODEL}") },
                )
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true; result = "Prüfe …" to true
                    scope.launch {
                        val err = dub.test(key, model)
                        result = if (err == null) "Verbindung steht ✓" to true else err to false
                        busy = false
                    }
                }) { Text("Verbindung prüfen") }
                result?.let { (t, ok) -> Text(t, color = if (ok) Color(0xFF2BA640) else Color(0xFFFF5252), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { dub.saveSettings(key, model); onDismiss() }) { Text("Speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun Picker(label: String, value: String, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.size(6.dp))
        Box {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().clickable { open = true }) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(value, Modifier.weight(1f))
                    Icon(Icons.Filled.ArrowDropDown, null)
                }
            }
            DropdownMenu(open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
                options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onPick(i) }) }
            }
        }
    }
}
