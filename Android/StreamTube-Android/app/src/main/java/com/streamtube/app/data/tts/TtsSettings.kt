package com.streamtube.app.data.tts

import android.content.Context
import com.streamtube.app.data.account.KeystoreSecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

const val DEFAULT_SERVER_URL = "https://omnivoice.wolfsherz.duckdns.org"

/** Language setting "the app finds the language itself". */
const val LANG_DETECT = "Detect"

/**
 * All settings for one OmniVoice call (taken from the OmniVoice Reader app).
 *
 * blockSize: so many characters go to the server per request.
 * chunkSize: target size of the server ramp (25 % -> 50 % -> 75 % -> 100 %).
 */
data class TtsConfig(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val voice: String = "fahle-tts",
    val voiceTr: String = "diamond-tr-tts",
    val voiceEn: String = "fahle-tts",
    val language: String = LANG_DETECT,
    val instruct: String = "",
    val speed: Float = 1.0f,
    val numStep: Int = 32,
    val guidance: Float = 2.0f,
    val denoise: Boolean = true,
    val chunkSize: Int = 600,
    val blockSize: Int = 1300,
) {
    fun resolveFor(text: String): Resolved {
        val lang = if (language == LANG_DETECT) LanguageDetector.detect(text) else language
        val v = when (lang) {
            "Turkish" -> voiceTr
            "English" -> voiceEn
            else -> voice
        }
        return Resolved(lang, v, language == LANG_DETECT)
    }
}

data class Resolved(val language: String, val voice: String, val detected: Boolean)

object TtsStore {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("omnivoice", Context.MODE_PRIVATE)

    fun load(ctx: Context): TtsConfig {
        val p = prefs(ctx)
        val d = TtsConfig()
        return TtsConfig(
            serverUrl = p.getString("serverUrl", d.serverUrl) ?: d.serverUrl,
            voice = p.getString("voice", d.voice) ?: d.voice,
            voiceTr = p.getString("voiceTr", d.voiceTr) ?: d.voiceTr,
            voiceEn = p.getString("voiceEn", d.voiceEn) ?: d.voiceEn,
            language = p.getString("language", d.language) ?: d.language,
            instruct = p.getString("instruct", d.instruct) ?: d.instruct,
            speed = p.getFloat("speed", d.speed),
            numStep = p.getInt("numStep", d.numStep),
            guidance = p.getFloat("guidance", d.guidance),
            denoise = p.getBoolean("denoise", d.denoise),
            chunkSize = p.getInt("chunkSize", d.chunkSize),
            blockSize = p.getInt("blockSize", d.blockSize),
        )
    }

    fun save(ctx: Context, c: TtsConfig) {
        prefs(ctx).edit()
            .putString("serverUrl", c.serverUrl)
            .putString("voice", c.voice)
            .putString("voiceTr", c.voiceTr)
            .putString("voiceEn", c.voiceEn)
            .putString("language", c.language)
            .putString("instruct", c.instruct)
            .putFloat("speed", c.speed)
            .putInt("numStep", c.numStep)
            .putFloat("guidance", c.guidance)
            .putBoolean("denoise", c.denoise)
            .putInt("chunkSize", c.chunkSize)
            .putInt("blockSize", c.blockSize)
            .apply()
    }
}

/** OmniVoice language names (API value) with a German label. */
val TTS_LANGUAGES: List<Pair<String, String>> = listOf(
    LANG_DETECT to "Automatisch erkennen",
    "German" to "Deutsch",
    "Turkish" to "Türkisch",
    "English" to "Englisch",
    "French" to "Französisch",
    "Spanish" to "Spanisch",
    "Italian" to "Italienisch",
    "Russian" to "Russisch",
    "Chinese" to "Chinesisch",
    "Japanese" to "Japanisch",
    "Korean" to "Koreanisch",
)

/** One AI connection, as in the OmniVoice Reader app. */
data class AiConnection(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Google Gemini",
    val type: String = TYPE_GEMINI,
    val model: String = "gemini-3.1-flash-lite",
    val baseUrl: String = "",
    val apiKey: String = "",
) {
    companion object {
        const val TYPE_GEMINI = "gemini"
        const val TYPE_OPENAI = "openai"
    }
}

data class AiSettings(val activeId: String, val connections: List<AiConnection>) {
    val active: AiConnection? get() = connections.firstOrNull { it.id == activeId } ?: connections.firstOrNull()
}

/** The connections, API keys included, are kept encrypted with a key in the Android Keystore. */
object TtsAiStore {
    private fun store(ctx: Context) = KeystoreSecureStore(ctx.applicationContext, "tts_ai.bin", "stream_tube_tts_ai")

    fun load(ctx: Context): AiSettings {
        val raw = runCatching { store(ctx).read() }.getOrNull()
        if (raw == null) {
            val d = AiConnection()
            return AiSettings(d.id, listOf(d))
        }
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.getJSONArray("connections")
            val list = List(arr.length()) { i ->
                val c = arr.getJSONObject(i)
                AiConnection(
                    id = c.optString("id", UUID.randomUUID().toString()),
                    name = c.optString("name"),
                    type = c.optString("type", AiConnection.TYPE_GEMINI),
                    model = c.optString("model"),
                    baseUrl = c.optString("baseUrl"),
                    apiKey = c.optString("apiKey"),
                )
            }
            AiSettings(o.optString("activeId", list.firstOrNull()?.id.orEmpty()), list)
        }.getOrElse { val d = AiConnection(); AiSettings(d.id, listOf(d)) }
    }

    fun save(ctx: Context, s: AiSettings) {
        val arr = JSONArray()
        s.connections.forEach { c ->
            arr.put(
                JSONObject().put("id", c.id).put("name", c.name).put("type", c.type)
                    .put("model", c.model).put("baseUrl", c.baseUrl).put("apiKey", c.apiKey),
            )
        }
        store(ctx).write(JSONObject().put("activeId", s.activeId).put("connections", arr).toString())
    }
}

/** AI calls for the reader: translate to German before reading, and the connection test. */
object TtsAi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun translatePrompt(text: String) = """
        Übersetze den folgenden Text ins Deutsche.
        Regeln:
        - Natürliches, flüssiges Deutsch zum Vorlesen. Inhalt vollständig übernehmen, nichts weglassen, nichts hinzufügen.
        - Namen, Marken und Eigennamen nicht übersetzen.
        - Ist der Text schon Deutsch, gib ihn unverändert zurück.
        - Reiner Fließtext: kein Markdown, keine Emojis, keine Anmerkungen.
        - Keine Einleitung wie "Hier ist die Übersetzung". Beginne direkt mit dem Text.

        Text:
        $text
    """.trimIndent()

    suspend fun translate(conn: AiConnection, text: String): String = withContext(Dispatchers.IO) {
        if (conn.apiKey.isBlank()) throw IOException("Kein API-Key. Bitte in Einstellungen → Vorlesen eintragen.")
        val p = translatePrompt(text.take(200_000))
        val out = cleanForTts(if (conn.type == AiConnection.TYPE_OPENAI) openAi(conn, p) else gemini(conn, p))
        if (out.isBlank()) throw IOException("Die KI hat keine Übersetzung geliefert.")
        out
    }

    suspend fun test(conn: AiConnection): String = withContext(Dispatchers.IO) {
        if (conn.apiKey.isBlank()) throw IOException("Kein API-Key")
        val p = "Antworte nur mit: OK"
        (if (conn.type == AiConnection.TYPE_OPENAI) openAi(conn, p) else gemini(conn, p)).trim().take(60)
    }

    /**
     * A chat turn: [system] is the frame (video text and rules), [turns] are (user|model, text) in order.
     * Gemini gets a real systemInstruction; OpenAI-compatible services get a system message.
     */
    suspend fun chat(conn: AiConnection, system: String, turns: List<Pair<String, String>>, temperature: Double = 0.4): String = withContext(Dispatchers.IO) {
        if (conn.apiKey.isBlank()) throw IOException("Kein API-Key. Bitte in Einstellungen → Vorlesen (OmniVoice) → KI-Verbindungen eintragen.")
        if (conn.type == AiConnection.TYPE_OPENAI) {
            val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            turns.forEach { (r, t) -> msgs.put(JSONObject().put("role", if (r == "model") "assistant" else "user").put("content", t)) }
            val base = conn.baseUrl.trim().trimEnd('/').ifBlank { "https://openrouter.ai/api/v1" }
            val body = JSONObject().put("model", conn.model.trim()).put("messages", msgs).put("temperature", temperature)
                .toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("$base/chat/completions").header("Authorization", "Bearer ${conn.apiKey.trim()}").post(body).build()
            call(req).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
        } else {
            val model = conn.model.trim().removePrefix("models/").ifBlank { "gemini-3.1-flash-lite" }
            val contents = JSONArray()
            turns.forEach { (r, t) ->
                contents.put(JSONObject().put("role", if (r == "model") "model" else "user").put("parts", JSONArray().put(JSONObject().put("text", t))))
            }
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents)
                .put("generationConfig", JSONObject().put("temperature", temperature))
                .toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", conn.apiKey.trim())
                .post(body)
                .build()
            val parts = call(req).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            buildString {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.optBoolean("thought", false)) continue
                    append(p.optString("text"))
                }
            }
        }
    }

    private fun gemini(conn: AiConnection, prompt: String): String {
        val model = conn.model.trim().removePrefix("models/").ifBlank { "gemini-3.1-flash-lite" }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.3))
            .toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", conn.apiKey.trim())
            .post(body)
            .build()
        val parts = call(req).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        return buildString {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                append(p.optString("text"))
            }
        }
    }

    private fun openAi(conn: AiConnection, prompt: String): String {
        val base = conn.baseUrl.trim().trimEnd('/').ifBlank { "https://openrouter.ai/api/v1" }
        val body = JSONObject()
            .put("model", conn.model.trim())
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            .put("temperature", 0.3)
            .toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${conn.apiKey.trim()}")
            .post(body)
            .build()
        return call(req).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun call(req: Request): JSONObject = client.newCall(req).execute().use { r ->
        val s = r.body.string()
        if (!r.isSuccessful) {
            val msg = runCatching {
                val o = JSONObject(s)
                o.optJSONObject("error")?.optString("message") ?: o.optString("detail")
            }.getOrNull().orEmpty()
            throw IOException("KI-Fehler ${r.code}: ${msg.ifBlank { s.take(150) }}")
        }
        JSONObject(s)
    }

    /** Removes Markdown rests, so the voice does not read special characters. */
    fun cleanForTts(t: String): String {
        var s = t
        s = s.replace(Regex("```[\\s\\S]*?```"), "")
        s = s.replace(Regex("(?m)^#{1,6}\\s+"), "")
        s = s.replace(Regex("\\*{1,3}([^*\\n]+)\\*{1,3}"), "$1")
        s = s.replace(Regex("_{2,3}([^_\\n]+)_{2,3}"), "$1")
        s = s.replace(Regex("`([^`\\n]+)`"), "$1")
        s = s.replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
        s = s.replace(Regex("(?m)^\\s*\\d+\\.\\s+"), "")
        s = s.replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
        s = s.replace(Regex("(?m)^\\s*>\\s+"), "")
        s = s.replace(Regex("[*#~]"), "")
        s = s.replace(Regex("\\n{3,}"), "\n\n")
        return s.trim()
    }
}

/** Makes a YouTube comment ready to read: no links, no emojis, no extra spaces. */
object CommentText {
    private val url = Regex("""https?://\S+""")
    private val emoji = Regex("[\\p{So}\\p{Sk}\\p{Cs}\\x{FE0F}\\x{200D}\\x{20E3}]")

    fun clean(raw: String): String = raw
        .replace(url, " ")
        .replace(emoji, " ")
        .replace(Regex("[ \\t\\u000B\\f\\r]+"), " ")
        .replace(Regex(" *\n *"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}
