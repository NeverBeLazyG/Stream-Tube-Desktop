package com.streamtube.app.data.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Reads one comment aloud through the OmniVoice server, with the same progressive stream as the
 * OmniVoice Reader app: the text is cut in blocks, the server sends each block in a ramp of small
 * WAV pieces, and every piece plays as soon as it comes. So the voice starts after the first piece.
 *
 * While it reads, it takes transient audio focus with "may duck": the video gets quieter, then
 * comes back to full volume.
 */
class CommentReader(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext

    /** [id] is the comment being read; [loading] is true until the first audio plays. */
    data class State(val id: String? = null, val loading: Boolean = false, val translating: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var job: Job? = null
    private var run = 0

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        .setOnAudioFocusChangeListener { }
        .build()

    /** Starts reading [text]; tapping the same comment again stops it. */
    fun toggle(id: String, text: String, translate: Boolean, onError: (String) -> Unit) {
        if (_state.value.id == id) { stop(); return }
        stop()
        val my = ++run
        _state.value = State(id, loading = true, translating = translate)
        job = scope.launch {
            val am = app.getSystemService(AudioManager::class.java)
            val engine = StreamEngine()
            var focused = false
            try {
                var t = CommentText.clean(text)
                if (t.isBlank()) throw IOException("Der Kommentar hat keinen Text zum Vorlesen.")
                if (translate) {
                    val conn = TtsAiStore.load(app).active ?: throw IOException("Keine KI-Verbindung. Bitte in Einstellungen → Vorlesen anlegen.")
                    t = TtsAi.translate(conn, t)
                    _state.update { if (run == my) it.copy(translating = false) else it }
                }
                val base = TtsStore.load(app)
                if (base.serverUrl.isBlank()) throw IOException("Kein OmniVoice-Server. Bitte in Einstellungen → Vorlesen eintragen.")
                val res = base.resolveFor(t)
                val cfg = base.copy(language = res.language, voice = res.voice)
                focused = am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                val started = launch {
                    while (!engine.hasAudio) delay(40)
                    _state.update { if (run == my) it.copy(loading = false) else it }
                }
                try {
                    engine.run(TextSplitter.split(t, cfg.blockSize), cfg)
                } finally {
                    started.cancel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Vorlesen: " + (e.message ?: e::class.java.simpleName))
            } finally {
                engine.release()
                if (focused) am.abandonAudioFocusRequest(focus)
                if (run == my) { _state.value = State(); job = null }
            }
        }
    }

    fun stop() {
        run++
        job?.cancel()
        job = null
        _state.value = State()
    }
}
