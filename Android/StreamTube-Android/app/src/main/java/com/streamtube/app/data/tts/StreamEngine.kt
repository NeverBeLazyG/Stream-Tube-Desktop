package com.streamtube.app.data.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Rohe PCM-Daten (16 Bit) aus einem WAV-Stueck. */
class Pcm(val data: ByteArray, val offset: Int, val length: Int, val rate: Int, val channels: Int) {
    val frames: Long get() = (length / (2 * channels)).toLong()
}

object Wav {
    private fun le16(b: ByteArray, p: Int) = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, p: Int) = le16(b, p) or (le16(b, p + 2) shl 16)

    fun parse(b: ByteArray): Pcm {
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(b, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) throw IOException("Kein WAV-Audio")
        var p = 12
        var rate = 24000
        var channels = 1
        var bits = 16
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII)
            val size = le32(b, p + 4)
            val body = p + 8
            if (id == "fmt ") {
                channels = le16(b, body + 2)
                rate = le32(b, body + 4)
                bits = le16(b, body + 14)
            } else if (id == "data") {
                if (bits != 16) throw IOException("Nur 16-Bit-Audio wird unterstützt ($bits Bit)")
                val avail = b.size - body
                var len = if (size < 0 || size > avail) avail else size
                len -= len % (2 * channels)
                return Pcm(b, body, len, rate, channels)
            }
            if (size < 0) break
            p = body + size + (size and 1)
        }
        throw IOException("WAV ohne Daten")
    }
}

/**
 * Spielt Text lueckenlos ueber den Server-Stream ab.
 *
 * Wie im TTS-Streamer:
 *  - Text in grosse Bloecke schneiden (blockSize).
 *  - Pro Block ein Stream-Aufruf; der Server liefert Stuecke mit Rampe.
 *  - Jedes Stueck sofort an den AudioTrack haengen (kein Warten auf den ganzen Block).
 *  - Ist ein Block ganz empfangen, sofort den naechsten holen, solange weniger als
 *    LOOKAHEAD Sekunden Audio vorausliegen.
 */
class StreamEngine {

    companion object {
        const val LOOKAHEAD_SEC = 25.0
    }

    @Volatile private var track: AudioTrack? = null
    @Volatile private var rate = 0
    @Volatile private var channels = 1
    @Volatile var isPaused = false
        private set

    private val produced = AtomicLong(0) // Frames, die der Server schon geliefert hat
    private var written = 0L             // Frames, die im AudioTrack liegen (ohne Stille am Ende)
    private val blockStarts = mutableListOf<Long>()

    val hasAudio: Boolean get() = track != null

    val playedFrames: Long
        get() = track?.playbackHeadPosition?.toLong()?.and(0xffffffffL) ?: 0L

    fun playedSeconds(): Double = if (rate > 0) playedFrames.toDouble() / rate else 0.0

    /** Index des Blocks, der gerade zu hoeren ist. */
    fun currentBlock(): Int {
        val p = playedFrames
        synchronized(blockStarts) {
            return blockStarts.indexOfLast { it <= p }.coerceAtLeast(0)
        }
    }

    /** Wie viele Sekunden des aktuellen Blocks schon gespielt sind. */
    fun secondsIntoCurrentBlock(): Double {
        val p = playedFrames
        val start = synchronized(blockStarts) { blockStarts.lastOrNull { it <= p } ?: 0L }
        return if (rate > 0) (p - start).toDouble() / rate else 0.0
    }

    fun pause() {
        isPaused = true
        track?.pause()
    }

    fun resume() {
        isPaused = false
        track?.play()
    }

    suspend fun run(blocks: List<String>, cfg: TtsConfig) = coroutineScope {
        val queue = Channel<Pcm>(Channel.UNLIMITED)

        // Erzeuger: holt Block fuer Block vom Server.
        launch(Dispatchers.IO) {
            try {
                for (block in blocks) {
                    while (rate > 0 && (produced.get() - playedFrames).toDouble() / rate > LOOKAHEAD_SEC) {
                        delay(150)
                    }
                    synchronized(blockStarts) { blockStarts += produced.get() }
                    val frames = OmniApi.stream(cfg, block) { wav ->
                        val pcm = Wav.parse(wav)
                        produced.addAndGet(pcm.frames)
                        queue.send(pcm)
                    }
                    if (frames == 0) throw IOException("Der Server hat kein Audio geliefert.")
                }
            } finally {
                queue.close()
            }
        }

        // Verbraucher: schreibt die Stuecke nahtlos in den AudioTrack.
        withContext(Dispatchers.IO) {
            for (pcm in queue) write(pcm, countIt = true)
            drain()
        }
    }

    private fun createTrack(rate: Int, channels: Int): AudioTrack {
        val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(mask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min * 2, rate * channels)) // ca. 0,5 s
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private suspend fun write(p: Pcm, countIt: Boolean) {
        var t = track
        if (t == null) {
            t = createTrack(p.rate, p.channels)
            rate = p.rate
            channels = p.channels
            track = t
            if (!isPaused) t.play()
        }
        if (p.rate != rate || p.channels != channels) {
            throw IOException("Audioformat hat sich geändert (${p.rate} Hz)")
        }
        var off = p.offset
        val end = p.offset + p.length
        while (off < end) {
            currentCoroutineContext().ensureActive()
            val n = t.write(p.data, off, end - off, AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IOException("Audio-Fehler ($n)")
            off += n
            if (n == 0) delay(20)
        }
        if (countIt) written += p.frames
    }

    /** Wartet, bis alles gespielt ist. Etwas Stille hinten dran schiebt den Rest sicher raus. */
    private suspend fun drain() {
        if (track == null) return
        val silenceBytes = (rate * channels * 2 * 0.3).toInt().let { it - it % (2 * channels) }
        write(Pcm(ByteArray(silenceBytes), 0, silenceBytes, rate, channels), countIt = false)
        var last = playedFrames
        var stalledMs = 0
        while (playedFrames < written) {
            delay(100)
            val now = playedFrames
            if (!isPaused && now == last) {
                stalledMs += 100
                if (stalledMs > 3000) break
            } else {
                stalledMs = 0
            }
            last = now
        }
    }

    fun release() {
        track?.let {
            try {
                it.pause()
                it.flush()
                it.release()
            } catch (_: Exception) {
            }
        }
        track = null
    }
}
