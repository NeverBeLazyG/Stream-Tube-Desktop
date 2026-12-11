package com.streamtube.app.data.ai

import android.content.Context
import com.streamtube.app.data.model.VideoDetails
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.tts.TtsAi
import com.streamtube.app.data.tts.TtsAiStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * "Fragen": a chat about the open video, like the Ask button of the YouTube app.
 * The AI gets the title, the description, the transcript (original captions) and the related titles.
 * It uses the active AI connection of Settings → Vorlesen (OmniVoice).
 */
class VideoAsk(context: Context, private val ai: AiHelper, private val scope: CoroutineScope) {
    private val app = context.applicationContext

    data class Msg(val role: String, val text: String, val shown: String = text, val error: Boolean = false)

    data class State(
        val videoId: String? = null,
        val messages: List<Msg> = emptyList(),
        val suggestions: List<String> = emptyList(),
        val busy: Boolean = false,
        val loadingSuggestions: Boolean = false,
        /** "Transkript" or "Beschreibung": what the answers are based on. */
        val source: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var system: String? = null
    private var details: VideoDetails? = null
    private var job: Job? = null
    private var prep: Job? = null

    /** Opens the chat for [d]. The same video keeps its chat. */
    fun open(d: VideoDetails) {
        if (_state.value.videoId == d.id && (system != null || prep?.isActive == true)) return
        job?.cancel(); prep?.cancel()
        details = d
        system = null
        _state.value = State(videoId = d.id, loadingSuggestions = true)
        prep = scope.launch {
            try {
                val sys = buildSystem(d)
                if (_state.value.videoId != d.id) return@launch
                system = sys
                val conn = TtsAiStore.load(app).active
                if (conn == null || conn.apiKey.isBlank()) { _state.update { it.copy(loadingSuggestions = false) }; return@launch }
                val raw = TtsAi.chat(
                    conn, sys,
                    listOf("user" to "Schlage genau 3 kurze Fragen (höchstens 8 Wörter) vor, die ein Zuschauer zu genau diesem Video stellen könnte. " +
                        "Schreibe sie in der Sprache des Videos. Antworte NUR mit einem JSON-Array aus 3 Strings, ohne weiteren Text."),
                    temperature = 0.7,
                )
                val qs = Regex("\"((?:[^\"\\\\]|\\\\.)+)\"").findAll(raw.substringAfter('[', raw).substringBeforeLast(']'))
                    .map { it.groupValues[1].replace("\\\"", "\"").trim() }.filter { it.isNotBlank() }.take(3).toList()
                _state.update { if (it.videoId == d.id) it.copy(suggestions = qs, loadingSuggestions = false) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { if (it.videoId == d.id) it.copy(loadingSuggestions = false) else it }
            }
        }
    }

    /** Asks [question]; [shown] is the short text in the chat (for the fixed chips). */
    fun ask(question: String, shown: String = question) {
        val d = details ?: return
        if (question.isBlank() || _state.value.busy) return
        val history = _state.value.messages.filter { !it.error }
        _state.update { it.copy(messages = it.messages + Msg("user", question, shown), busy = true) }
        job = scope.launch {
            try {
                val conn = TtsAiStore.load(app).active ?: throw IOException("Keine KI-Verbindung. Bitte in Einstellungen → Vorlesen (OmniVoice) anlegen.")
                val sys = system ?: buildSystem(d).also { system = it }
                val turns = history.map { it.role to it.text } + ("user" to question)
                val out = TtsAi.cleanForTts(TtsAi.chat(conn, sys, turns)).ifBlank { throw IOException("Die KI hat keine Antwort geliefert.") }
                _state.update { if (it.videoId == d.id) it.copy(messages = it.messages + Msg("model", out), busy = false) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { if (it.videoId == d.id) it.copy(messages = it.messages + Msg("model", e.message ?: "Fehler", error = true), busy = false) else it }
            }
        }
    }

    fun stop() { job?.cancel(); _state.update { it.copy(busy = false) } }

    fun clear() { job?.cancel(); _state.update { it.copy(messages = emptyList(), busy = false) } }

    private suspend fun buildSystem(d: VideoDetails): String {
        val transcript = runCatching { ai.transcript(d.id) }.getOrNull()?.first?.takeIf { it.isNotBlank() }
        _state.update { if (it.videoId == d.id) it.copy(source = if (transcript != null) "Transkript" else "Beschreibung") else it }
        val related = d.related.filterIsInstance<VideoItem>().take(20).joinToString("\n") { "- ${it.title} (${it.channelName})" }
        return buildString {
            appendLine("Du bist ein Assistent in einer YouTube-App. Der Nutzer schaut gerade dieses Video und stellt Fragen dazu.")
            appendLine("Regeln:")
            appendLine("- Antworte in der Sprache der Frage, kurz und klar.")
            appendLine("- Stütze dich auf das Transkript und die Beschreibung. Steht etwas nicht im Video, sag das; allgemeines Wissen kennzeichnest du als solches.")
            appendLine("- Reiner Text ohne Markdown (keine **, keine #). Für Listen nutze Zeilen mit \"• \".")
            appendLine("- Bei einer Zusammenfassung: ein Satz zum Thema, dann die wichtigsten Punkte als Liste.")
            appendLine("- Bei ähnlichen Inhalten: wähle die passendsten aus der Liste der ähnlichen Videos (Titel genau nennen) und nenne Themen zum Weitersuchen.")
            appendLine()
            appendLine("Titel: ${d.title}")
            appendLine("Kanal: ${d.channelName}")
            d.uploadedText?.let { appendLine("Hochgeladen: $it") }
            if (d.durationSec > 0) appendLine("Länge: ${d.durationSec / 60} min ${d.durationSec % 60} s")
            if (d.chapters.isNotEmpty()) appendLine("Kapitel: " + d.chapters.joinToString("; ") { "${it.startSec / 60}:${"%02d".format(it.startSec % 60)} ${it.title}" })
            appendLine()
            appendLine("Beschreibung:")
            appendLine(d.description.replace(Regex("<[^>]+>"), " ").take(5000))
            appendLine()
            if (transcript != null) { appendLine("Transkript:"); appendLine(transcript.take(180_000)) }
            else appendLine("(Für dieses Video gibt es kein Transkript. Nutze Titel, Beschreibung und Kapitel.)")
            if (related.isNotBlank()) { appendLine(); appendLine("Ähnliche Videos:"); appendLine(related) }
        }
    }
}
