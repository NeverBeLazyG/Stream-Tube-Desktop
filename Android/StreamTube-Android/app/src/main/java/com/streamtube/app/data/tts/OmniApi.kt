package com.streamtube.app.data.tts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Zugriff auf den OmniVoice-Server (/api/voices und /api/tts/stream). */
object OmniApi {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Der erste Teil kann dauern, wenn die GPU noch beschaeftigt ist.
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    private fun base(url: String) = url.trim().trimEnd('/')

    suspend fun voices(serverUrl: String): List<String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(base(serverUrl) + "/api/voices").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val arr = JSONObject(r.body.string()).getJSONArray("voices")
            List(arr.length()) { arr.getString(it) }
        }
    }

    /**
     * Schickt EINEN Textblock an den Server und ruft [onFrame] fuer jedes WAV-Stueck auf,
     * sobald es ankommt. Protokoll: [4 Byte Laenge, Big-Endian][WAV-Bytes], immer wieder.
     * Die Rampe (25 % -> 50 % -> 75 % -> 100 % von chunk_size) macht der Server.
     * Gibt die Zahl der empfangenen Stuecke zurueck.
     */
    suspend fun stream(cfg: TtsConfig, text: String, onFrame: suspend (ByteArray) -> Unit): Int =
        coroutineScope {
            val body = JSONObject()
                .put("text", text)
                .put("language", cfg.language)
                .put("saved_voice", cfg.voice)
                .put("instruct", cfg.instruct)
                .put("speed", cfg.speed.toDouble())
                .put("duration", 0.0)
                .put("num_step", cfg.numStep)
                .put("denoise", cfg.denoise)
                .put("guidance_scale", cfg.guidance.toDouble())
                .put("preprocess_prompt", true)
                .put("postprocess_output", true)
                .put("chunk_size", cfg.chunkSize)
                .toString()
                .toRequestBody("application/json".toMediaType())

            val call = client.newCall(
                Request.Builder().url(base(cfg.serverUrl) + "/api/tts/stream").post(body).build()
            )
            // Blockierendes Lesen abbrechen, sobald die Coroutine abgebrochen wird.
            val watcher = launch {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { r ->
                        if (!r.isSuccessful) {
                            val msg = r.body.string().take(200)
                            throw IOException("Server-Fehler ${r.code} $msg".trim())
                        }
                        val src = r.body.source()
                        var frames = 0
                        while (src.request(4)) {
                            val len = src.readInt()
                            if (len <= 0 || len > 100_000_000) throw IOException("Ungültiges Audio-Stück ($len)")
                            val bytes = src.readByteArray(len.toLong())
                            frames++
                            onFrame(bytes)
                        }
                        frames
                    }
                }
            } finally {
                watcher.cancel()
            }
        }
}
