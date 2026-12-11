package com.streamtube.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.streamtube.app.data.account.KeystoreSecureStore
import com.streamtube.app.data.account.MemorySecureStore
import com.streamtube.app.data.account.SecureStore
import com.streamtube.app.data.net.Http
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** A target language for the live translation (BCP-47 code as the Live API wants it). */
data class DubLanguage(val code: String, val name: String)

val DUB_LANGUAGES = listOf(
    DubLanguage("de", "Deutsch"), DubLanguage("en", "Englisch"), DubLanguage("tr", "Türkisch"),
    DubLanguage("es", "Spanisch"), DubLanguage("fr", "Französisch"), DubLanguage("it", "Italienisch"),
    DubLanguage("pt-BR", "Portugiesisch (Brasilien)"), DubLanguage("pt-PT", "Portugiesisch (Portugal)"),
    DubLanguage("nl", "Niederländisch"), DubLanguage("pl", "Polnisch"), DubLanguage("ru", "Russisch"),
    DubLanguage("uk", "Ukrainisch"), DubLanguage("cs", "Tschechisch"), DubLanguage("ro", "Rumänisch"),
    DubLanguage("hu", "Ungarisch"), DubLanguage("el", "Griechisch"), DubLanguage("sv", "Schwedisch"),
    DubLanguage("da", "Dänisch"), DubLanguage("no", "Norwegisch"), DubLanguage("fi", "Finnisch"),
    DubLanguage("ar", "Arabisch"), DubLanguage("he", "Hebräisch"), DubLanguage("fa", "Persisch"),
    DubLanguage("hi", "Hindi"), DubLanguage("id", "Indonesisch"), DubLanguage("vi", "Vietnamesisch"),
    DubLanguage("th", "Thai"), DubLanguage("ja", "Japanisch"), DubLanguage("ko", "Koreanisch"),
    DubLanguage("zh-Hans", "Chinesisch (vereinfacht)"), DubLanguage("zh-Hant", "Chinesisch (traditionell)"),
)

/** Who speaks the translation. Speaker: the model copies each speaker's voice. */
enum class DubVoice(val id: String, val label: String, val voiceName: String?) {
    Speaker("speaker", "Sprecher", null),
    Female("female", "Weiblich", "Kore"),
    Male("male", "Männlich", "Puck");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Speaker }
}

data class LiveDubState(
    val active: Boolean = false,
    /** Ready, connecting, translating, waiting, error. */
    val status: String = "Bereit",
    val error: Boolean = false,
    val language: String = "de",
    val voice: DubVoice = DubVoice.Speaker,
    /** Volume of the video's own sound while translating, 0..1. */
    val originalVolume: Float = 0.1f,
    /** Volume of the translation, 0..1. */
    val dubVolume: Float = 1f,
    val model: String = LiveDub.DEFAULT_MODEL,
    val hasKey: Boolean = false,
    /** The last translated sentence (output transcription). */
    val lastText: String = "",
)

/**
 * Live translation of the video's sound with the Gemini Live API (model gemini-4-live-translate).
 *
 * The player's decoded sound is tapped before the volume ([tee]), mixed to mono, resampled to
 * 16 kHz 16-bit PCM and sent in 100 ms chunks over a WebSocket. The translated speech comes back
 * as 24 kHz 16-bit PCM and plays on its own AudioTrack. The video's own sound is turned down.
 */
class LiveDub(context: Context, private val scope: CoroutineScope) {
    companion object {
        const val DEFAULT_MODEL = "gemini-4-live-translate"
        private const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val IN_RATE = 16_000
        private const val OUT_RATE = 24_000
        private const val CHUNK_BYTES = 3_200 // 100 ms at 16 kHz, 16-bit mono
    }

    private val prefs = context.getSharedPreferences("live_dub", Context.MODE_PRIVATE)
    private val keyStore: SecureStore = runCatching {
        java.security.KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
        KeystoreSecureStore(context, "dub_key.bin", "stream_tube_dub")
    }.getOrElse { MemorySecureStore() }

    private val _state = MutableStateFlow(
        LiveDubState(
            language = prefs.getString("lang", "de") ?: "de",
            voice = DubVoice.of(prefs.getString("voice", null)),
            originalVolume = prefs.getFloat("orig", 0.1f),
            dubVolume = prefs.getFloat("dub", 1f),
            model = prefs.getString("model", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL,
            hasKey = !keyStore.read().isNullOrBlank(),
        ),
    )
    val state: StateFlow<LiveDubState> = _state.asStateFlow()

    private var player: ExoPlayer? = null

    // ------------------------------------------------------------------ settings

    fun apiKey(): String = keyStore.read().orEmpty()

    fun saveSettings(key: String, model: String) {
        val k = cleanKey(key)
        keyStore.write(k.ifEmpty { null })
        val m = model.trim().ifEmpty { DEFAULT_MODEL }
        prefs.edit().putString("model", m).apply()
        _state.update { it.copy(hasKey = k.isNotEmpty(), model = m) }
        restartSession()
    }

    fun setLanguage(code: String) {
        prefs.edit().putString("lang", code).apply()
        _state.update { it.copy(language = code) }
        restartSession()
    }

    fun setVoice(v: DubVoice) {
        prefs.edit().putString("voice", v.id).apply()
        _state.update { it.copy(voice = v) }
        restartSession()
    }

    fun setOriginalVolume(v: Float) {
        prefs.edit().putFloat("orig", v).apply()
        _state.update { it.copy(originalVolume = v) }
        if (_state.value.active) player?.volume = v
    }

    fun setDubVolume(v: Float) {
        prefs.edit().putFloat("dub", v).apply()
        _state.update { it.copy(dubVolume = v) }
        track?.setVolume(v)
    }

    // ------------------------------------------------------------------ on / off

    fun attach(p: ExoPlayer) {
        player = p
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val t = track ?: return
                runCatching { if (isPlaying) t.play() else t.pause() }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) dropPending()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                dropPending()
                restartSession()
            }
        })
    }

    fun start() {
        val s = _state.value
        if (s.active) return
        if (apiKey().isBlank()) {
            _state.update { it.copy(status = "Kein API-Key. Tippe auf das Zahnrad und trage deinen Gemini-Schlüssel ein.", error = true) }
            return
        }
        failures = 0
        _state.update { it.copy(active = true, status = "Verbinde …", error = false, lastText = "") }
        player?.volume = s.originalVolume
        openTrack()
        startSender()
    }

    fun stop(message: String = "Bereit", error: Boolean = false) {
        if (!_state.value.active && !error) return
        _state.update { it.copy(active = false, status = message, error = error) }
        player?.volume = 1f
        closeSession()
        senderJob?.cancel(); senderJob = null
        chunks.tryReceiveAll()
        closeTrack()
    }

    fun toggle() = if (_state.value.active) stop() else start()

    // ------------------------------------------------------------------ tapping the player's sound

    private val chunks = Channel<ByteArray>(capacity = 300, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile private var inRate = 0
    @Volatile private var inChannels = 0
    @Volatile private var inEncoding = C.ENCODING_INVALID
    private var resamplePos = 0.0
    private val pending = java.io.ByteArrayOutputStream()

    /** Goes into the player's audio sink; sees the decoded sound before the volume. */
    val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            inRate = sampleRateHz; inChannels = channelCount; inEncoding = encoding
            resamplePos = 0.0
            synchronized(pending) { pending.reset() }
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (!_state.value.active) return
            val rate = inRate; val ch = inChannels
            if (rate <= 0 || ch <= 0) return
            val b = buffer.order(ByteOrder.LITTLE_ENDIAN)
            val mono: FloatArray = when (inEncoding) {
                C.ENCODING_PCM_16BIT -> {
                    val frames = b.remaining() / (2 * ch)
                    FloatArray(frames) { f ->
                        var sum = 0f
                        for (c in 0 until ch) sum += b.getShort(b.position() + (f * ch + c) * 2) / 32768f
                        sum / ch
                    }
                }
                C.ENCODING_PCM_FLOAT -> {
                    val frames = b.remaining() / (4 * ch)
                    FloatArray(frames) { f ->
                        var sum = 0f
                        for (c in 0 until ch) sum += b.getFloat(b.position() + (f * ch + c) * 4)
                        sum / ch
                    }
                }
                else -> return
            }
            if (mono.isEmpty()) return
            // linear resampling to 16 kHz
            val step = rate.toDouble() / IN_RATE
            val out = java.io.ByteArrayOutputStream(((mono.size / step) * 2).toInt() + 4)
            var pos = resamplePos
            while (pos < mono.size - 1) {
                val i = pos.toInt(); val frac = (pos - i).toFloat()
                val v = mono[i] + (mono[i + 1] - mono[i]) * frac
                val s = (v.coerceIn(-1f, 1f) * 32767f).roundToInt()
                out.write(s and 0xFF); out.write((s shr 8) and 0xFF)
                pos += step
            }
            resamplePos = pos - (mono.size - 1)
            synchronized(pending) {
                pending.write(out.toByteArray())
                if (pending.size() >= CHUNK_BYTES) {
                    val all = pending.toByteArray(); pending.reset()
                    var off = 0
                    while (all.size - off >= CHUNK_BYTES) { chunks.trySend(all.copyOfRange(off, off + CHUNK_BYTES)); off += CHUNK_BYTES }
                    if (off < all.size) pending.write(all, off, all.size - off)
                }
            }
        }
    })

    // ------------------------------------------------------------------ the session

    private val json = Json { ignoreUnknownKeys = true }
    private val wsClient by lazy { Http.client.newBuilder().cache(null).readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build() }
    @Volatile private var socket: WebSocket? = null
    @Volatile private var live = false
    private var senderJob: kotlinx.coroutines.Job? = null
    @Volatile private var failures = 0
    @Volatile private var lastError: String? = null

    private fun startSender() {
        senderJob?.cancel()
        senderJob = scope.launch(Dispatchers.IO) {
            for (chunk in chunks) {
                if (!_state.value.active) continue
                val ws = socket?.takeIf { live } ?: connect() ?: continue
                val msg = buildJsonObject {
                    put("realtimeInput", buildJsonObject {
                        put("audio", buildJsonObject {
                            put("data", Base64.encodeToString(chunk, Base64.NO_WRAP))
                            put("mimeType", "audio/pcm;rate=$IN_RATE")
                        })
                    })
                }
                ws.send(msg.toString())
            }
        }
    }

    private fun setupMessage(s: LiveDubState) = buildJsonObject {
        put("setup", buildJsonObject {
            put("model", "models/${s.model}")
            put("outputAudioTranscription", buildJsonObject { })
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                s.voice.voiceName?.let { v ->
                    put("speechConfig", buildJsonObject {
                        put("voiceConfig", buildJsonObject { put("prebuiltVoiceConfig", buildJsonObject { put("voiceName", v) }) })
                    })
                }
                put("translationConfig", buildJsonObject {
                    put("targetLanguageCode", s.language)
                    put("echoTargetLanguage", false)
                })
            })
        })
    }

    /** Opens a session and waits for setupComplete. Null when it fails. */
    private suspend fun connect(): WebSocket? {
        closeSession()
        val s = _state.value
        val key = apiKey()
        if (key.isBlank()) { withContext(Dispatchers.Main) { stop("Kein API-Key.", true) }; return null }
        _state.update { it.copy(status = "Verbinde …", error = false) }
        val done = CompletableDeferred<Boolean>()
        val req = Request.Builder().url("$ENDPOINT?key=${java.net.URLEncoder.encode(key, "UTF-8")}").build()
        val ws = wsClient.newWebSocket(req, Listener(done))
        socket = ws
        ws.send(setupMessage(s).toString())
        val ok = withTimeoutOrNull(15_000) { done.await() } ?: false
        if (!ok) {
            ws.cancel()
            if (socket === ws) socket = null
            failures++
            if (failures >= 2) {
                withContext(Dispatchers.Main) { stop("Fehler: ${lastError ?: "Keine Verbindung zu Gemini."}", true) }
            }
            return null
        }
        failures = 0
        live = true
        _state.update { it.copy(status = "Übersetzt nach ${DUB_LANGUAGES.firstOrNull { l -> l.code == s.language }?.name ?: s.language}", error = false) }
        return ws
    }

    private fun closeSession() {
        socket?.close(1000, null)
        socket = null
        live = false
    }

    /** Language, voice or key changed: the next chunk opens a new session with the new setup. */
    private fun restartSession() {
        if (_state.value.active) closeSession()
    }

    private inner class Listener(private val done: CompletableDeferred<Boolean>) : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            ended(webSocket, code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val body = runCatching { response?.body?.string() }.getOrNull()
            ended(webSocket, response?.code ?: -1, body?.take(200) ?: t.message ?: "Verbindung abgebrochen")
        }

        private fun ended(webSocket: WebSocket, code: Int, reason: String) {
            if (!done.isCompleted) {
                lastError = when (code) {
                    1007 -> "Ungültige Einstellung (Sprache oder Stimme). $reason"
                    1008 -> "Zugang abgelehnt. Prüfe den API-Key. $reason"
                    1011 -> "Gemini-Fehler oder Kontingent erschöpft. $reason"
                    else -> "($code) $reason"
                }.trim()
                done.complete(false)
            }
            if (socket === webSocket) { socket = null; live = false }
            // inactivity (paused video), goAway or a 60 minute limit: the next chunk reconnects
        }

        private fun handle(webSocket: WebSocket, text: String) {
            val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            if (o.containsKey("setupComplete")) { done.complete(true); return }
            if (o.containsKey("goAway")) {
                // the server closes soon; drop this socket, the next chunk opens a new one
                if (socket === webSocket) { socket = null; live = false }
                scope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(5_000); webSocket.close(1000, null) }
            }
            val content = o["serverContent"] as? JsonObject ?: return
            val parts = ((content["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            for (p in parts) {
                val inline = (p as? JsonObject)?.get("inlineData") as? JsonObject ?: continue
                val data = (inline["data"] as? JsonPrimitive)?.contentOrNull ?: continue
                val pcm = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull() ?: continue
                if (_state.value.active) audioQueue.offer(pcm)
            }
            ((content["outputTranscription"] as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.let { t ->
                _state.update { s -> s.copy(lastText = (s.lastText + t).takeLast(240)) }
            }
        }
    }

    // ------------------------------------------------------------------ playing the translation

    private val audioQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var track: AudioTrack? = null
    private var writer: Thread? = null

    private fun openTrack() {
        closeTrack()
        val min = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(OUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min * 4, OUT_RATE)) // about half a second
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.setVolume(_state.value.dubVolume)
        if (player?.isPlaying != false) t.play()
        track = t
        audioQueue.clear()
        writer = Thread({
            try {
                while (!Thread.currentThread().isInterrupted) {
                    val pcm = audioQueue.take()
                    val tr = track ?: break
                    var off = 0
                    while (off < pcm.size && !Thread.currentThread().isInterrupted) {
                        val n = tr.write(pcm, off, pcm.size - off)
                        if (n <= 0) { Thread.sleep(20); if (track !== tr) break } else off += n
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: IllegalStateException) {
            }
        }, "live-dub-out").apply { isDaemon = true; start() }
    }

    private fun closeTrack() {
        writer?.interrupt(); writer = null
        val t = track; track = null
        audioQueue.clear()
        runCatching { t?.pause(); t?.flush(); t?.release() }
    }

    /** A seek or a new video: speech for the old position is not wanted any more. */
    private fun dropPending() {
        audioQueue.clear()
        val t = track ?: return
        runCatching {
            val playing = t.playState == AudioTrack.PLAYSTATE_PLAYING
            t.pause(); t.flush(); if (playing) t.play()
        }
    }

    // ------------------------------------------------------------------ test from the settings

    /** Opens a session with [key] and [model] and closes it again. Null when it works, else the error. */
    suspend fun test(key: String, model: String): String? = withContext(Dispatchers.IO) {
        val k = cleanKey(key)
        if (k.isEmpty()) return@withContext "Kein API-Key eingetragen."
        val done = CompletableDeferred<Boolean>()
        val saved = lastError
        lastError = null
        val s = _state.value.copy(model = model.trim().ifEmpty { DEFAULT_MODEL })
        val ws = wsClient.newWebSocket(Request.Builder().url("$ENDPOINT?key=${java.net.URLEncoder.encode(k, "UTF-8")}").build(), Listener(done))
        ws.send(setupMessage(s).toString())
        val ok = withTimeoutOrNull(15_000) { done.await() } ?: false
        ws.close(1000, null)
        val err = if (ok) null else (lastError ?: "Keine Antwort von Gemini.")
        lastError = saved
        err
    }

    private fun cleanKey(raw: String) = raw
        .replace(Regex("[​-‍﻿­]"), "")
        .replace(Regex("\\s+"), "")
        .replace(Regex("^[\"'`‘’“”]+"), "")
        .replace(Regex("[\"'`‘’“”]+$"), "")
}

private fun <E> Channel<E>.tryReceiveAll() { while (tryReceive().isSuccess) Unit }
