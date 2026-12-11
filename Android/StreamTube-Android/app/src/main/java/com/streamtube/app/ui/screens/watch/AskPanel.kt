package com.streamtube.app.ui.screens.watch

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.streamtube.app.data.model.VideoDetails
import com.streamtube.app.data.tts.TtsAiStore
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.theme.StreamTubeTheme

private val GeminiBrush = Brush.linearGradient(listOf(Color(0xFF4285F4), Color(0xFF9B72CB), Color(0xFFD96570)))

/** The two fixed chips, as in the YouTube app: short text in the chat, longer text for the AI. */
private val FIXED = listOf(
    "Fasse das Video zusammen" to "Fasse das Video zusammen.",
    "Ähnliche Inhalte" to "Empfiehl mir ähnliche Inhalte zu diesem Video.",
)

/** "Fragen": chat about the open video with the AI of Settings → Vorlesen (OmniVoice). */
@Composable
fun AskPanel(d: VideoDetails, onClose: () -> Unit) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val context = LocalContext.current
    val ask = c.ask
    LaunchedEffect(d.id) { ask.open(d) }
    val st by ask.state.collectAsState()
    val reading by c.reader.state.collectAsState()
    DisposableEffect(Unit) { onDispose { c.reader.stop() } }
    val hasKey = remember { TtsAiStore.load(context).active?.apiKey?.isNotBlank() == true }
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(st.messages.size, st.busy) {
        val n = list.layoutInfo.totalItemsCount
        if (n > 0 && st.messages.isNotEmpty()) list.animateScrollToItem(n - 1)
    }
    fun send(q: String, shown: String = q) {
        if (q.isBlank() || st.busy) return
        ask.ask(q.trim(), shown.trim())
        input = ""
    }

    PanelScaffold("Frage zu diesem Video stellen", onClose = onClose) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!hasKey) item {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(StreamTubeTheme.extra.chip).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Keine KI-Verbindung", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Trage einen Gemini-API-Key ein: Einstellungen → Vorlesen (OmniVoice) → KI-Verbindungen. Das dort aktive Modell beantwortet die Fragen.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { onClose(); actions.openSettings("tts") }) { Text("Einstellungen öffnen") }
                    }
                }
                if (st.messages.isEmpty()) {
                    val chips = FIXED + st.suggestions.map { it to it }
                    itemsIndexed(chips, key = { i, it -> "chip$i${it.first}" }) { _, (label, prompt) -> SuggestionChip(label) { send(prompt, label) } }
                    if (st.loadingSuggestions) item { SuggestionLoading() }
                } else {
                    itemsIndexed(st.messages, key = { i, _ -> "m$i" }) { i, m ->
                        if (m.role == "user") UserBubble(m.shown)
                        else {
                            val id = "ask-${d.id}-$i"
                            AnswerBlock(
                                m.text, m.error, reading = reading.id == id, loading = reading.id == id && reading.loading,
                                onCopy = {
                                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Antwort", m.text))
                                    actions.toast("Kopiert")
                                },
                                onSpeak = { c.reader.toggle(id, m.text, translate = false) { actions.toast(it) } },
                            )
                        }
                    }
                    if (st.busy) item(key = "busy") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Denkt nach …", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!st.busy) {
                        val more = (FIXED + st.suggestions.map { it to it }).filter { (l, _) -> st.messages.none { it.role == "user" && it.shown == l } }
                        itemsIndexed(more, key = { i, it -> "more$i${it.first}" }) { _, (label, prompt) -> SuggestionChip(label, small = true) { send(prompt, label) } }
                        item(key = "new") {
                            TextButton(onClick = { ask.clear(); c.reader.stop() }) {
                                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Neuer Chat")
                            }
                        }
                    }
                }
            }
            Text(
                "Da KI Fehler machen kann, solltest du die Antworten überprüfen." + (st.source?.let { " Grundlage: $it." } ?: ""),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(StreamTubeTheme.extra.chip).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    if (input.isEmpty()) Text("Stelle eine Frage …", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    BasicTextField(
                        input, { input = it }, maxLines = 5,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send(input) }),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp),
                    )
                }
                if (st.busy) IconButton(onClick = { ask.stop() }) { Icon(Icons.Filled.Stop, "Stopp") }
                else IconButton(onClick = { send(input) }, enabled = input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Senden") }
            }
        }
    }
}

@Composable
private fun SuggestionChip(label: String, small: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.then(if (small) Modifier else Modifier.fillMaxWidth()).clip(RoundedCornerShape(16.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = if (small) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp), tint = Color(0xFF9B72CB))
        Spacer(Modifier.width(12.dp))
        Text(label, style = if (small) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SuggestionLoading() {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text("Suche passende Fragen …", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UserBubble(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                .background(StreamTubeTheme.extra.chip).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun AnswerBlock(text: String, error: Boolean, reading: Boolean, loading: Boolean, onCopy: () -> Unit, onSpeak: () -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(top = 2.dp).size(26.dp).clip(CircleShape).background(GeminiBrush), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(15.dp), tint = Color.White)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (!error) Row {
                IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.ContentCopy, "Kopieren", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = onSpeak, modifier = Modifier.size(36.dp)) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        reading -> Icon(Icons.Filled.Stop, "Vorlesen stoppen", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        else -> Icon(Icons.AutoMirrored.Outlined.VolumeUp, "Vorlesen", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
