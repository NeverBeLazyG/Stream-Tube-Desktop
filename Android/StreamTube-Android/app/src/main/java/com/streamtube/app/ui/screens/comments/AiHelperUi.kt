package com.streamtube.app.ui.screens.comments

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.streamtube.app.data.ai.AI_SERVICES
import com.streamtube.app.data.ai.AiCommand
import com.streamtube.app.data.ai.AiConfig
import com.streamtube.app.data.ai.AiServiceConfig
import com.streamtube.app.data.ai.AiTarget
import com.streamtube.app.data.ai.AiText
import com.streamtube.app.data.ai.DEFAULT_AI_COMMANDS
import com.streamtube.app.data.ai.aiService
import com.streamtube.app.ui.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AiGold = Color(0xFFE8B000)

/** The list of commands, opened by the AI button. */
@Composable
fun AiCommandSheet(commands: List<AiCommand>, onPick: (AiCommand) -> Unit, onSettings: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = AiGold, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("AI Helper", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Einstellungen") }
            }
            HorizontalDivider()
            if (commands.isEmpty()) {
                Text("Keine Befehle. Lege sie in den Einstellungen an.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                itemsIndexed(commands, key = { _, c -> c.id }) { _, c ->
                    Column(Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        val hint = buildList {
                            if (AiText.needsTranscript(c.prompt)) add("Transkript")
                            if (AiText.textRequired(c.prompt)) add("Text")
                            if (AiTarget.of(c.ziel) == AiTarget.Show) add("nur anzeigen")
                        }.joinToString(" · ")
                        if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** A result that is only shown ("Nur anzeigen"), or that has no field to go to. */
@Composable
fun AiResultDialog(title: String, text: String, onInsert: (() -> Unit)?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(text) }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { copy(ctx, text) }) { Text("Kopieren") }
                if (onInsert != null) TextButton(onClick = onInsert) { Text("Einfügen") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

private fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI Helper", text))
}

private fun paste(ctx: Context): String =
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()

/** A value with a drop-down list. */
@Composable
private fun Picker(label: String, value: String, options: List<String>, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(4.dp))
        Box {
            Surface(
                shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().clickable { open = true },
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(value, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Filled.ArrowDropDown, null)
                }
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, o ->
                    DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onPick(i) })
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = AiGold, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The settings, opened by the gear button: service, model, key, creativity and the commands. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsDialog(onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val ai = c.ai
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by ai.config.collectAsState()

    // a working copy; nothing changes before "Speichern"
    var dienst by remember { mutableStateOf(saved.dienst) }
    val services = remember { mutableStateMapOf<String, AiServiceConfig>().apply { putAll(saved.services) } }
    val keys = remember { mutableStateMapOf<String, String>().apply { putAll(ai.apiKeys()) } }
    var temperatur by remember { mutableStateOf(saved.temperatur.toFloat()) }
    val befehle = remember { mutableStateListOf<AiCommand>().apply { addAll(saved.befehle) } }
    var selected by remember { mutableStateOf(0) }
    var showKey by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // text, ok
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsOpen by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<List<AiCommand>?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    val service = aiService(dienst)
    val own = services[dienst] ?: AiServiceConfig()
    fun current() = AiConfig(dienst, services.toMap(), (Math.round(temperatur * 10) / 10.0), befehle.toList())

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = runCatching {
                val iso = java.time.Instant.now().toString()
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(AiText.exportJson(current(), iso).toByteArray()) } }
                "${befehle.size} Befehle gesichert." to true
            }.getOrElse { "Sichern ging nicht: ${it.message}" to false }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } }
                AiText.importJson(text)
            }.onSuccess { pendingImport = it }.onFailure { status = (it.message ?: "Datei nicht lesbar.") to false }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AutoAwesome, null, tint = AiGold)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("AI Helper", style = MaterialTheme.typography.titleLarge)
                        Text("Kommentare mit KI schreiben", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Schließen") }
                }
                HorizontalDivider()
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // ------------------------------------------------ service
                    SectionTitle("DIENST")
                    Picker("Dienst", service.name, AI_SERVICES.map { it.name }, { i -> dienst = AI_SERVICES[i].id; models = emptyList(); status = null })
                    Hint(service.hint)
                    OutlinedTextField(
                        own.base, { services[dienst] = own.copy(base = it.trim()) }, Modifier.fillMaxWidth(),
                        label = { Text("Adresse") }, placeholder = { Text(service.base) }, singleLine = true,
                        supportingText = { Text("Leer lassen = Standardadresse des Dienstes.") },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            OutlinedTextField(
                                own.model, { services[dienst] = own.copy(model = it.trim()) }, Modifier.fillMaxWidth(),
                                label = { Text("Modell") }, placeholder = { Text(service.model) }, singleLine = true,
                            )
                            DropdownMenu(modelsOpen, onDismissRequest = { modelsOpen = false }, modifier = Modifier.heightIn(max = 400.dp)) {
                                models.forEach { m -> DropdownMenuItem(text = { Text(m) }, onClick = { services[dienst] = own.copy(model = m); modelsOpen = false }) }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(enabled = !busy, onClick = {
                            busy = true; status = null
                            scope.launch {
                                runCatching { ai.models(current(), keys.toMap()) }
                                    .onSuccess { models = it; modelsOpen = it.isNotEmpty(); if (it.isEmpty()) status = "Der Dienst meldet keine Modelle." to false }
                                    .onFailure { status = (it.message ?: "Fehler") to false }
                                busy = false
                            }
                        }) { Text("Modelle laden") }
                    }
                    OutlinedTextField(
                        keys[dienst].orEmpty(), { keys[dienst] = AiText.cleanKey(it) }, Modifier.fillMaxWidth(),
                        label = { Text("API-Key") }, singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Verbergen" else "Anzeigen") }
                        OutlinedButton(onClick = {
                            val k = AiText.cleanKey(paste(ctx))
                            if (k.isEmpty()) status = "Die Zwischenablage ist leer." to false else keys[dienst] = k
                        }) { Text("Aus Zwischenablage") }
                    }
                    Text("Kreativität ${"%.1f".format(temperatur)}", style = MaterialTheme.typography.labelLarge)
                    Slider(temperatur, { temperatur = Math.round(it * 10) / 10f }, valueRange = 0f..1f, steps = 9)
                    Hint("Niedrig = eng am Text. Für Korrekturen 0.2 bis 0.4.")
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true; status = "Prüfe …" to true
                        scope.launch {
                            val t0 = System.currentTimeMillis()
                            val cfg = current()
                            status = runCatching { ai.ask(cfg, keys.toMap(), "Antworte nur mit OK.", "Test") }
                                .map { "Verbindung steht ✓ (${ai.resolve(cfg, keys.toMap()).model}, ${System.currentTimeMillis() - t0} ms): ${it.take(40)}" to true }
                                .getOrElse { (it.message ?: "Fehler") to false }
                            busy = false
                        }
                    }) { Text("Verbindung prüfen") }

                    HorizontalDivider(Modifier.padding(vertical = 4.dp))

                    // ------------------------------------------------ commands
                    SectionTitle("BEFEHLE")
                    Hint("Jeder Befehl steht in der Liste hinter dem AI-Knopf. Platzhalter:\n" +
                        "\${output} = der Text im Kommentarfeld. Ist das Feld leer, der Kommentar, auf den du antwortest.\n" +
                        "\${transcript} = der gesprochene Text des Videos (Untertitel).")
                    if (befehle.isNotEmpty()) {
                        selected = selected.coerceIn(0, befehle.lastIndex)
                        val b = befehle[selected]
                        Picker("Ausgewählter Befehl", b.name.ifBlank { "(ohne Namen)" }, befehle.map { it.name.ifBlank { "(ohne Namen)" } }, { selected = it })
                        OutlinedTextField(b.name, { befehle[selected] = b.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                        OutlinedTextField(
                            b.prompt, { befehle[selected] = b.copy(prompt = it) }, Modifier.fillMaxWidth().heightIn(min = 160.dp),
                            label = { Text("Anweisung") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Picker("Ergebnis", AiTarget.of(b.ziel).label, AiTarget.entries.map { it.label }, { befehle[selected] = b.copy(ziel = AiTarget.entries[it].id) })
                    } else {
                        Hint("Keine Befehle.")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = selected > 0, onClick = {
                            val x = befehle.removeAt(selected); befehle.add(selected - 1, x); selected--
                        }) { Text("▲") }
                        OutlinedButton(enabled = selected < befehle.lastIndex, onClick = {
                            val x = befehle.removeAt(selected); befehle.add(selected + 1, x); selected++
                        }) { Text("▼") }
                        Button(onClick = {
                            befehle.add(AiCommand(AiText.newId(), "Neuer Befehl", "\${output}")); selected = befehle.lastIndex
                        }) { Text("Neu") }
                        OutlinedButton(enabled = befehle.isNotEmpty(), onClick = {
                            val b = befehle[selected]; befehle.add(selected + 1, b.copy(id = AiText.newId(), name = b.name + " (Kopie)")); selected++
                        }) { Text("Kopieren") }
                        OutlinedButton(enabled = befehle.isNotEmpty(), onClick = {
                            befehle.removeAt(selected); selected = (selected - 1).coerceAtLeast(0)
                        }) { Text("Löschen") }
                        OutlinedButton(onClick = { confirmReset = true }) { Text("Standardbefehle") }
                        OutlinedButton(onClick = {
                            exportLauncher.launch("ai-helper-befehle-${java.time.LocalDate.now()}.json")
                        }) { Text("Befehle sichern (JSON)") }
                        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Aus JSON-Datei laden") }
                    }
                    Hint("In der JSON-Datei steht kein Schlüssel, nur die Befehle. Das Format ist das gleiche wie in der Browser-Erweiterung.")
                }
                HorizontalDivider()
                status?.let { (t, ok) ->
                    Text(
                        t, Modifier.fillMaxWidth().background(if (ok) Color(0x2232C850) else Color(0x22FF4040)).padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val bad = befehle.indexOfFirst { it.name.isBlank() || it.prompt.isBlank() }
                        if (bad >= 0) { selected = bad; status = "Jeder Befehl braucht einen Namen und eine Anweisung." to false; return@Button }
                        ai.save(current(), keys.toMap())
                        status = "Gespeichert ✓" to true
                        onDismiss()
                    }) { Text("Speichern") }
                    TextButton(onClick = onDismiss) { Text("Abbrechen") }
                }
            }
        }
    }

    pendingImport?.let { list ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Befehle laden?") },
            text = { Text("${list.size} Befehle aus der Datei ersetzen deine ${befehle.size} Befehle. Danach „Speichern“ drücken.") },
            confirmButton = {
                TextButton(onClick = {
                    befehle.clear(); befehle.addAll(list); selected = 0; pendingImport = null
                    status = "${list.size} Befehle geladen. Jetzt „Speichern“ drücken." to true
                }) { Text("Laden") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Abbrechen") } },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Standardbefehle zurückholen?") },
            text = { Text("Fehlende Standardbefehle kommen dazu. Deine eigenen Befehle bleiben.") },
            confirmButton = {
                TextButton(onClick = {
                    val have = befehle.map { it.id }.toSet()
                    befehle.addAll(DEFAULT_AI_COMMANDS.filter { it.id !in have })
                    confirmReset = false
                }) { Text("Zurückholen") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Abbrechen") } },
        )
    }
}
