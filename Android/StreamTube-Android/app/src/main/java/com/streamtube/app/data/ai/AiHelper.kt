package com.streamtube.app.data.ai

import android.content.Context
import com.streamtube.app.data.YouTubeRepository
import com.streamtube.app.data.account.SecureStore
import com.streamtube.app.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/*
 * AI Helper: writes comments with an LLM, the same way as the "AI Helper" browser extension.
 * A command is a prompt with two placeholders:
 *   ${output}     - the text in the comment field, or (field empty) the comment you reply to
 *   ${transcript} - the spoken text of the video (its captions)
 * Two services: the Gemini API and OpenCode Go (OpenAI format).
 */

/** A service the helper can call. */
data class AiService(
    val id: String,
    val name: String,
    val gemini: Boolean,
    val base: String,
    val model: String,
    val hint: String,
)

val AI_SERVICES = listOf(
    AiService(
        "gemini", "Gemini API (Google)", true,
        "https://generativelanguage.googleapis.com", "gemini-3.1-flash-lite",
        "Schlüssel aus dem Google AI Studio. Rechnet nach Verbrauch ab.",
    ),
    AiService(
        "opencode", "OpenCode Go (Zen)", false,
        "https://opencode.ai/zen/go", "gpt-5.6-luna",
        "OpenAI-kompatibler Endpunkt. Ohne Schlüssel antwortet er mit 401.",
    ),
)

fun aiService(id: String): AiService = AI_SERVICES.firstOrNull { it.id == id } ?: AI_SERVICES[0]

/** Where the result goes. */
enum class AiTarget(val id: String, val label: String) {
    Auto("auto", "Ins Feld schreiben, sonst anzeigen"),
    Replace("ersetzen", "Immer ins Feld schreiben"),
    Show("anzeigen", "Nur anzeigen");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Auto
    }
}

@Serializable
data class AiCommand(val id: String, val name: String, val prompt: String, val ziel: String = "auto")

@Serializable
data class AiServiceConfig(val base: String = "", val model: String = "")

/** Everything except the API keys (those stay encrypted in [SecureStore]). */
@Serializable
data class AiConfig(
    val dienst: String = "gemini",
    val services: Map<String, AiServiceConfig> = emptyMap(),
    val temperatur: Double = 0.3,
    val befehle: List<AiCommand> = DEFAULT_AI_COMMANDS,
)

val DEFAULT_AI_COMMANDS = listOf(
    AiCommand(
        "korrektur", "Rechtschreibung korrigieren",
        "Korrigiere Rechtschreibung, Zeichensetzung und Grammatik im folgenden Text.\n" +
            "Behalte Sprache, Ton, Wortwahl und Absätze bei. Formuliere nichts um.\n\n\${output}",
    ),
    AiCommand(
        "umschreiben", "Umschreiben (klarer)",
        "Schreibe den folgenden Text klarer und flüssiger.\n" +
            "Gleiche Sprache, gleiche Aussage, gleiche Länge. Keine neuen Fakten.\n\n\${output}",
    ),
    AiCommand(
        "foermlich", "Förmlicher",
        "Schreibe den folgenden Text in einem höflichen, sachlichen Ton.\n" +
            "Gleiche Sprache, gleiche Aussage. Keine neuen Fakten.\n\n\${output}",
    ),
    AiCommand(
        "kuerzer", "Kürzer",
        "Kürze den folgenden Text auf das Wesentliche, höchstens die halbe Länge.\n" +
            "Gleiche Sprache, gleiche Kernaussage.\n\n\${output}",
    ),
    AiCommand("de", "Ins Deutsche übersetzen", "Übersetze den folgenden Text ins Deutsche. Natürlich und flüssig, nicht wörtlich.\n\n\${output}"),
    AiCommand("en", "Ins Englische übersetzen", "Übersetze den folgenden Text ins Englische. Natürlich und flüssig, nicht wörtlich.\n\n\${output}"),
    AiCommand(
        "video", "Video zusammenfassen",
        "Fasse den gesprochenen Text dieses YouTube-Videos auf Deutsch zusammen.\n" +
            "Erst ein Satz zum Kern, dann die wichtigsten Punkte als Liste.\n\n\${transcript}",
    ),
    AiCommand(
        "erklaeren", "Erklären",
        "Erkläre den folgenden Text auf Deutsch in einfachen Worten. Kurz und ohne Fachjargon.\n\n\${output}",
        "anzeigen",
    ),
)

/** Pure helpers: prompt building, cleaning, import and export. No Android, so unit tests can use them. */
object AiText {
    const val MAX_TEXT = 24_000
    const val MAX_TRANSCRIPT = 100_000
    const val FILE_TYPE = "ai-helper-befehle"

    private val OUTPUT_RE = Regex("""\$\{output\}|\$\{text\}|\{\{\s*(?:output|text)\s*\}\}""")
    private val TRANSCRIPT_RE = Regex("""\$\{transcript\}|\$\{transkript\}|\{\{\s*trans[ck]ript\s*\}\}""", RegexOption.IGNORE_CASE)
    private val ALL_RE = Regex(OUTPUT_RE.pattern + "|" + TRANSCRIPT_RE.pattern, RegexOption.IGNORE_CASE)

    fun needsOutput(prompt: String) = OUTPUT_RE.containsMatchIn(prompt)
    fun needsTranscript(prompt: String) = TRANSCRIPT_RE.containsMatchIn(prompt)

    /** A command without any placeholder works on the text, like one with ${output}. */
    fun textRequired(prompt: String) = needsOutput(prompt) || !needsTranscript(prompt)

    /** Both placeholders in one pass: inserted text is never read again. */
    fun buildPrompt(template: String, text: String, transcript: String): String {
        if (needsOutput(template) || needsTranscript(template)) {
            return ALL_RE.replace(template) { m -> if (TRANSCRIPT_RE.matches(m.value)) transcript else text }
        }
        return template.trimEnd() + "\n\n----\n\n" + text
    }

    private val SYS_REPLACE = listOf(
        "Du bist ein Textwerkzeug. Du bearbeitest den Text des Nutzers nach seiner Anweisung.",
        "Gib ausschließlich den fertigen Text zurück.",
        "Kein Vorwort, keine Erklärung, keine Anführungszeichen um das Ganze, kein Code-Zaun.",
        "Behalte Zeilenumbrüche, Absätze und Emojis bei.",
        "Behalte die Sprache des bearbeiteten Textes bei, nicht die der Anweisung,",
        "außer die Anweisung verlangt ausdrücklich eine bestimmte Sprache.",
        "Wenn nichts zu ändern ist, gib den Text unverändert zurück.",
    ).joinToString(" ")

    private val SYS_SHOW = listOf(
        "Du bist ein Textwerkzeug. Antworte knapp und sachlich. Kein Vorwort.",
        "Schreibe die Antwort in der Sprache des bearbeiteten Textes.",
        "Die Anweisung ist auf Deutsch; das ist kein Grund, auf Deutsch zu antworten.",
        "Verlangt die Anweisung ausdrücklich eine Sprache, gilt diese.",
    ).joinToString(" ")

    fun systemText(target: AiTarget) = if (target == AiTarget.Show) SYS_SHOW else SYS_REPLACE

    fun languageLine(code: String?): String {
        val c = code?.trim().orEmpty()
        if (c.isEmpty() || c == "?" || c == "und") return ""
        return " Der Text, den du bearbeitest, ist in der Sprache mit dem Code „$c\"." +
            " Antworte in genau dieser Sprache, außer die Anweisung verlangt ausdrücklich eine andere."
    }

    /** Some models put the answer in a code fence anyway. */
    fun withoutFence(t: String): String {
        val s = t.trim()
        val m = Regex("""^```[a-zA-Z]*\s*\n([\s\S]*?)\n?```$""").find(s)
        return m?.groupValues?.get(1) ?: s
    }

    /** Invisible characters, spaces and quotes from a copied command break the HTTP header. */
    fun cleanKey(raw: String): String = raw
        .replace(Regex("[​-‍﻿­]"), "")
        .replace(Regex("\\s+"), "")
        .replace(Regex("^[\"'`‘’“”]+"), "")
        .replace(Regex("[\"'`‘’“”]+$"), "")

    fun badKeyChar(key: String): String? {
        key.forEachIndexed { i, ch ->
            if (ch.code > 0xFF || ch.code < 0x20) {
                return "Der Schlüssel enthält an Stelle ${i + 1} das Zeichen „$ch\" (U+%04X), das nicht in eine HTTP-Kopfzeile passt. Schlüssel neu einfügen.".format(ch.code)
            }
        }
        return null
    }

    /** "@name " at the start of a reply is not text for the model. */
    fun splitMention(field: String): Pair<String, String> {
        val m = Regex("""^(@\S+\s+)""").find(field) ?: return "" to field
        return m.value to field.substring(m.value.length)
    }

    /** Spoken text from a WebVTT file: no header, no times, no tags, no rolling repeats. */
    fun vttToText(vtt: String): String {
        val out = ArrayList<String>()
        var inNote = false
        for (raw in vtt.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) { inNote = false; continue }
            if (inNote) continue
            if (line.startsWith("WEBVTT") || line.startsWith("Kind:") || line.startsWith("Language:")) continue
            if (line.startsWith("NOTE") || line.startsWith("STYLE") || line.startsWith("REGION")) { inNote = true; continue }
            if (line.contains("-->")) continue
            if (line.all { it.isDigit() }) continue
            val clean = decode(line.replace(Regex("<[^>]*>"), "")).trim()
            if (clean.isEmpty() || out.lastOrNull() == clean) continue
            out += clean
        }
        return out.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun decode(s: String) = s
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")

    data class Track(val url: String, val language: String, val asr: Boolean)
    data class AudioTrack(val id: String, val defaultCaption: Int?)

    /**
     * The original-language track. Dubbed videos have one audio track id ending in ".4": the
     * original. Its caption index is used only when its language fits; else the language decides.
     * Without dubbing, the automatic (asr) track tells the spoken language. Captions written by
     * the channel are preferred over the automatic ones.
     */
    fun pickTrack(tracks: List<Track>, audio: List<AudioTrack>, defaultAudio: Int?): Track {
        val tone = audio.filter { it.id.endsWith(".4") }.singleOrNull() ?: defaultAudio?.let { audio.getOrNull(it) }
        val proposal = tone?.defaultCaption?.let { tracks.getOrNull(it) }
        var code = tone?.id.orEmpty().substringBefore('.').lowercase()
        val asr = tracks.filter { it.asr }
        if (code.isEmpty() && asr.size == 1) code = asr[0].language.lowercase()
        val short = code.substringBefore('-')
        fun langOf(t: Track) = t.language.lowercase().substringBefore('-')
        var orig = tracks[0]
        if (proposal != null && (short.isEmpty() || langOf(proposal) == short)) {
            orig = proposal
        } else {
            val fit = if (short.isEmpty()) null else tracks.firstOrNull { it.language.lowercase() == code } ?: tracks.firstOrNull { langOf(it) == short }
            orig = fit ?: proposal ?: orig
        }
        if (orig.asr) {
            val lang = langOf(orig)
            tracks.firstOrNull { !it.asr && it.language.lowercase().startsWith(lang) }?.let { return it }
        }
        return orig
    }

    /** Spoken text from YouTube's json3 caption format, without times. */
    fun json3ToText(json: String): String {
        val events = (Json.parseToJsonElement(json).jsonObject["events"] as? JsonArray).orEmpty()
        val parts = ArrayList<String>()
        for (e in events) {
            val segs = ((e as? JsonObject)?.get("segs") as? JsonArray).orEmpty()
            val t = segs.joinToString("") { ((it as? JsonObject)?.get("utf8") as? JsonPrimitive)?.contentOrNull.orEmpty() }
                .replace(Regex("\\s+"), " ").trim()
            if (t.isNotEmpty()) parts += t
        }
        return parts.joinToString(" ").trim()
    }

    // ---------------------------------------------------------------- file import and export

    fun exportJson(cfg: AiConfig, createdIso: String): String {
        val o = buildJsonObject {
            put("typ", FILE_TYPE)
            put("version", 1)
            put("erstellt", createdIso)
            put("standardBefehl", cfg.befehle.firstOrNull()?.id ?: "")
            put("befehle", buildJsonArray {
                cfg.befehle.forEach { b ->
                    add(buildJsonObject { put("id", b.id); put("name", b.name); put("prompt", b.prompt); put("ziel", b.ziel) })
                }
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), o)
    }

    /** Takes only what makes a command. Entries without a name or prompt are left out, double ids get a new one. */
    fun importJson(text: String): List<AiCommand> {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrElse { throw IllegalArgumentException("Die Datei ist kein gültiges JSON.") }
        val list: JsonArray = when {
            root is JsonArray -> root
            root is JsonObject && root["befehle"] is JsonArray -> root["befehle"]!!.jsonArray
            else -> throw IllegalArgumentException("In der Datei steht keine Liste „befehle\".")
        }
        val seen = HashSet<String>()
        val out = ArrayList<AiCommand>()
        for (e in list) {
            val o = e as? JsonObject ?: continue
            fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val name = str("name")
            val prompt = (o["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (name.isEmpty() || prompt.isBlank()) continue
            var id = str("id").ifEmpty { newId() }
            while (!seen.add(id)) id = newId()
            out += AiCommand(id, name, prompt, AiTarget.of(str("ziel")).id)
        }
        if (out.isEmpty()) throw IllegalArgumentException("Die Datei enthält keinen gültigen Befehl.")
        return out
    }

    fun newId(): String = "b" + java.lang.Long.toString(System.currentTimeMillis(), 36) + (1000..9999).random()

    private val prettyJson = Json { prettyPrint = true }
}

/**
 * The helper: settings (commands as JSON in SharedPreferences, keys encrypted) and the calls.
 */
class AiHelper(context: Context, private val youtube: YouTubeRepository, private val keys: SecureStore) {
    private val prefs = context.getSharedPreferences("ai_helper", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _config = MutableStateFlow(load())
    val config: StateFlow<AiConfig> = _config.asStateFlow()

    private fun load(): AiConfig =
        prefs.getString("cfg", null)?.let { runCatching { json.decodeFromString(AiConfig.serializer(), it) }.getOrNull() } ?: AiConfig()

    fun save(cfg: AiConfig, apiKeys: Map<String, String>) {
        prefs.edit().putString("cfg", json.encodeToString(AiConfig.serializer(), cfg)).apply()
        val clean = apiKeys.mapValues { AiText.cleanKey(it.value) }.filterValues { it.isNotEmpty() }
        keys.write(json.encodeToString(JsonObject.serializer(), JsonObject(clean.mapValues { JsonPrimitive(it.value) })))
        _config.value = cfg
    }

    fun apiKeys(): Map<String, String> = runCatching {
        val t = keys.read() ?: return emptyMap()
        Json.parseToJsonElement(t).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }.getOrDefault(emptyMap())

    /** The resolved service: id, base, model and key. */
    data class Resolved(val service: AiService, val base: String, val model: String, val key: String)

    fun resolve(cfg: AiConfig, apiKeys: Map<String, String>): Resolved {
        val s = aiService(cfg.dienst)
        val own = cfg.services[s.id] ?: AiServiceConfig()
        return Resolved(
            s,
            own.base.trim().ifEmpty { s.base }.trimEnd('/'),
            own.model.trim().ifEmpty { s.model },
            AiText.cleanKey(apiKeys[s.id].orEmpty()),
        )
    }

    // ---------------------------------------------------------------- running a command

    /**
     * Runs [cmd]. [fieldText] is the text in the comment field without a leading "@name",
     * [replyTo] the comment answered (used for ${output} when the field is empty).
     */
    suspend fun run(cmd: AiCommand, videoId: String, fieldText: String, replyTo: String?): String {
        val cfg = _config.value
        val target = AiTarget.of(cmd.ziel)
        var text = fieldText.trim().ifEmpty { replyTo?.trim().orEmpty() }
        if (AiText.textRequired(cmd.prompt) && text.isEmpty()) {
            throw IllegalStateException("Kein Text da. Schreibe erst etwas ins Feld oder antworte auf einen Kommentar.")
        }
        if (text.length > AiText.MAX_TEXT) text = text.take(AiText.MAX_TEXT)
        var transcript = ""
        var language: String? = null
        if (AiText.needsTranscript(cmd.prompt)) {
            val t = transcript(videoId)
            transcript = t.first; language = t.second
        }
        val answer = ask(cfg, apiKeys(), AiText.systemText(target) + AiText.languageLine(language), AiText.buildPrompt(cmd.prompt, text, transcript))
        return if (target == AiTarget.Show) answer else AiText.withoutFence(answer)
    }

    private val transcriptCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    /**
     * The original-language captions of the video as plain text, and their language.
     * Same way as the browser extension: the caption URLs of the web player want a proof token
     * (without it YouTube answers 200 with no bytes); the ANDROID client's URLs do not.
     */
    suspend fun transcript(videoId: String): Pair<String, String> = withContext(Dispatchers.IO) {
        transcriptCache[videoId]?.let { return@withContext it }
        val body = buildJsonObject {
            put("videoId", videoId)
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "ANDROID"); put("clientVersion", "20.10.38"); put("androidSdkVersion", 30)
                    put("hl", "en"); put("gl", "US")
                })
            })
        }
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody(jsonType))
            .header("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip")
            .build()
        val data = Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("YouTube antwortet mit ${r.code}.")
            Json.parseToJsonElement(r.body.string()).jsonObject
        }
        val renderer = ((data["captions"] as? JsonObject)?.get("playerCaptionsTracklistRenderer") as? JsonObject)
        val tracks = (renderer?.get("captionTracks") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { t ->
                val url = (t["baseUrl"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                AiText.Track(url, (t["languageCode"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (t["kind"] as? JsonPrimitive)?.contentOrNull == "asr")
            }
        if (tracks.isEmpty()) throw IllegalStateException("Dieses Video hat keine Untertitel. Ohne sie gibt es kein Transkript.")
        val audio = (renderer?.get("audioTracks") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { a ->
            AiText.AudioTrack(
                (a["audioTrackId"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                (a["defaultCaptionTrackIndex"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull(),
            )
        }
        val defaultAudio = (renderer?.get("defaultAudioTrackIndex") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        val track = AiText.pickTrack(tracks, audio, defaultAudio)
        var used = track
        var text = trackText(track) ?: throw java.io.IOException("Untertitel-Abruf fehlgeschlagen.")
        // a channel that uploaded only the title as "subtitles": take the automatic track instead
        if (!track.asr) {
            val seconds = ((data["videoDetails"] as? JsonObject)?.get("lengthSeconds") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            val minChars = if (seconds > 0) seconds * 3 else 500
            val thin = text.length < minChars
            val lang = track.language.substringBefore('-').lowercase()
            val asr = if (thin) tracks.firstOrNull { it.asr && it.language.lowercase().startsWith(lang) } else null
            if (asr != null) trackText(asr)?.takeIf { it.length > text.length }?.let { text = it; used = asr }
        }
        if (text.isBlank()) throw IllegalStateException("Die Untertitelspur ist leer.")
        (text.take(AiText.MAX_TRANSCRIPT) to used.language).also { transcriptCache[videoId] = it }
    }

    private fun trackText(t: AiText.Track): String? = runCatching {
        val url = if (Regex("[?&]fmt=").containsMatchIn(t.url)) t.url.replace(Regex("([?&]fmt=)[^&]*"), "$1json3") else t.url + "&fmt=json3"
        Http.client.newCall(Request.Builder().url(url).header("User-Agent", Http.BROWSER_UA).build()).execute().use { r ->
            if (!r.isSuccessful) null else AiText.json3ToText(r.body.string())
        }
    }.getOrNull()

    // ---------------------------------------------------------------- the services

    private val client by lazy {
        Http.client.newBuilder().cache(null).readTimeout(240, TimeUnit.SECONDS).callTimeout(240, TimeUnit.SECONDS).build()
    }
    private val jsonType = "application/json".toMediaType()

    /** Models moved to the Responses API on OpenCode Go; a 500 from another one adds it. */
    private val responsesModels = java.util.Collections.synchronizedSet(
        mutableSetOf("gpt-6-luna", "gpt-5.6-luna", "grok-4.7", "grok-4.6", "grok-4.5", "muse-spark-1.2-contributor"),
    )

    suspend fun ask(cfg: AiConfig, apiKeys: Map<String, String>, system: String, user: String): String = withContext(Dispatchers.IO) {
        val d = resolve(cfg, apiKeys)
        if (d.model.isEmpty()) throw IllegalStateException("Kein Modell eingetragen.")
        if (d.key.isEmpty()) throw IllegalStateException("Kein API-Key eingetragen. Öffne die Einstellungen (Zahnrad).")
        AiText.badKeyChar(d.key)?.let { throw IllegalStateException(it) }
        if (d.service.gemini) gemini(d, system, user, cfg.temperatur) else openAi(d, system, user, cfg.temperatur, null)
    }

    private fun post(url: String, headers: Map<String, String>, body: JsonObject): Pair<Int, String> {
        val b = Request.Builder().url(url).post(body.toString().toRequestBody(jsonType))
        headers.forEach { (k, v) -> b.header(k, v) }
        return try {
            client.newCall(b.build()).execute().use { it.code to it.body.string() }
        } catch (e: java.io.InterruptedIOException) {
            throw java.io.IOException("Zeitüberschreitung: der Dienst hat nicht geantwortet.")
        }
    }

    private fun get(url: String, headers: Map<String, String>): Pair<Int, String> {
        val b = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> b.header(k, v) }
        return client.newCall(b.build()).execute().use { it.code to it.body.string() }
    }

    private fun errorText(status: Int, body: String, name: String): String {
        val msg = runCatching {
            val o = Json.parseToJsonElement(body).jsonObject
            val e = o["error"]
            when {
                e is JsonObject -> (e["message"] as? JsonPrimitive)?.contentOrNull ?: e.toString()
                e is JsonPrimitive -> e.content
                else -> (o["message"] as? JsonPrimitive)?.contentOrNull
            }
        }.getOrNull() ?: body
        val core = msg.trim().take(300)
        return when (status) {
            401, 403 -> "$name: Schlüssel abgelehnt ($status). $core"
            404 -> "$name: Modell oder Adresse nicht gefunden (404). $core"
            429 -> "$name: Zu viele Anfragen (429). $core"
            else -> "$name: HTTP $status. $core"
        }
    }

    private fun gemini(d: Resolved, system: String, user: String, temperature: Double): String {
        val url = "${d.base}/v1beta/models/${java.net.URLEncoder.encode(d.model, "UTF-8")}:generateContent"
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) }) })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", user) }) })
                })
            })
            put("generationConfig", buildJsonObject { put("temperature", temperature) })
        }
        val (code, txt) = post(url, mapOf("x-goog-api-key" to d.key), body)
        if (code !in 200..299) throw java.io.IOException(errorText(code, txt, "Gemini"))
        val j = runCatching { Json.parseToJsonElement(txt).jsonObject }.getOrElse { throw java.io.IOException("Gemini: unlesbare Antwort.") }
        val cand = (j["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val parts = ((cand?.get("content") as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val out = parts.joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }.trim()
        if (out.isEmpty()) {
            val reason = (cand?.get("finishReason") as? JsonPrimitive)?.contentOrNull
                ?: ((j["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull
            throw java.io.IOException("Gemini hat nichts geliefert" + (reason?.let { " ($it)" } ?: "") + ".")
        }
        return out
    }

    private fun openAiPath(base: String, path: String): String {
        val b = base.trimEnd('/').replace(Regex("/(chat/completions|responses)$"), "").trimEnd('/')
        return if (Regex("/v\\d+(beta)?$").containsMatchIn(b)) b + path else "$b/v1$path"
    }

    private fun openAi(d: Resolved, system: String, user: String, temperature: Double, sessionIn: String?): String {
        val responses = d.service.id == "opencode" && d.model in responsesModels
        val url = openAiPath(d.base, if (responses) "/responses" else "/chat/completions")
        val headers = LinkedHashMap<String, String>()
        headers["Authorization"] = "Bearer ${d.key}"
        // OpenCode Go wants a session id; a retry keeps it
        var session = sessionIn
        if (d.service.id == "opencode") {
            session = session ?: ("aih-" + java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + (100000..999999).random())
            headers["x-opencode-session"] = session
        }
        val body = if (responses) buildJsonObject {
            put("model", d.model)
            put("instructions", system)
            put("input", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", user) }) })
            put("stream", false)
        } else buildJsonObject {
            put("model", d.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
            put("temperature", temperature)
            put("stream", false)
        }
        val (code, txt) = post(url, headers, body)
        if (code == 500 && d.service.id == "opencode" && !responses) {
            responsesModels.add(d.model)
            return openAi(d, system, user, temperature, session)
        }
        if (code !in 200..299) throw java.io.IOException(errorText(code, txt, d.service.name))
        val j = runCatching { Json.parseToJsonElement(txt).jsonObject }.getOrElse { throw java.io.IOException("${d.service.name}: unlesbare Antwort.") }
        val out = if (responses) {
            (j["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { (it["type"] as? JsonPrimitive)?.contentOrNull == "message" }
                .joinToString("") { m ->
                    (m["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                        .filter { (it["type"] as? JsonPrimitive)?.contentOrNull == "output_text" }
                        .joinToString("") { (it["text"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
                }.trim()
        } else {
            val first = (j["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ((first?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        }
        if (out.isEmpty()) throw java.io.IOException("${d.service.name} hat nichts geliefert.")
        return out
    }

    /** The service's models, for the list in the settings. */
    suspend fun models(cfg: AiConfig, apiKeys: Map<String, String>): List<String> = withContext(Dispatchers.IO) {
        val d = resolve(cfg, apiKeys)
        if (d.key.isEmpty()) throw IllegalStateException("Kein API-Key eingetragen.")
        AiText.badKeyChar(d.key)?.let { throw IllegalStateException(it) }
        if (d.service.gemini) {
            val (code, txt) = get("${d.base}/v1beta/models?pageSize=200", mapOf("x-goog-api-key" to d.key))
            if (code !in 200..299) throw java.io.IOException(errorText(code, txt, "Gemini"))
            (Json.parseToJsonElement(txt).jsonObject["models"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { m -> (m["supportedGenerationMethods"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == "generateContent" } }
                .mapNotNull { (it["name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("models/") }
                .filter { it.isNotEmpty() }.sorted()
        } else {
            val (code, txt) = get(openAiPath(d.base, "/models"), mapOf("Authorization" to "Bearer ${d.key}"))
            if (code !in 200..299) throw java.io.IOException(errorText(code, txt, d.service.name))
            (Json.parseToJsonElement(txt).jsonObject["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }.sorted()
        }
    }
}
