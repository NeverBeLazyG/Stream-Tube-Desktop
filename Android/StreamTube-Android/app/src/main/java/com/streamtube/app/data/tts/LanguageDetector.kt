package com.streamtube.app.data.tts

import java.util.Locale

/**
 * Erkennt Deutsch, Tuerkisch oder Englisch. Laeuft lokal, ohne Internet.
 * Methode: haeufige Woerter zaehlen + typische Sonderzeichen gewichten.
 * Liefert den OmniVoice-Sprachnamen ("German", "Turkish", "English").
 */
object LanguageDetector {

    private val de = setOf(
        "der", "die", "das", "und", "ist", "nicht", "ein", "eine", "einen", "ich", "du", "er", "sie",
        "es", "wir", "ihr", "mit", "auf", "für", "von", "zu", "den", "dem", "des", "sich", "auch",
        "als", "wie", "aber", "wenn", "noch", "nur", "oder", "bei", "aus", "nach", "war", "hat",
        "haben", "werden", "wird", "kann", "sind", "im", "am", "zum", "zur", "über", "dass", "mir",
        "mich", "uns", "schon", "sehr", "hier", "jetzt", "dann", "doch", "kein", "keine", "man",
    )
    private val tr = setOf(
        "ve", "bir", "bu", "da", "de", "için", "ile", "ne", "çok", "daha", "gibi", "ama", "değil",
        "mi", "mı", "mu", "mü", "olan", "var", "yok", "ben", "sen", "biz", "siz", "onlar", "kadar",
        "sonra", "şey", "her", "olarak", "ise", "diye", "ki", "şu", "ya", "hem", "çünkü", "nasıl",
        "neden", "bana", "sana", "onu", "bunu", "şimdi", "evet", "hayır", "oldu", "olur", "benim",
    )
    private val en = setOf(
        "the", "and", "is", "are", "was", "were", "to", "of", "that", "it", "for", "on", "with",
        "as", "at", "by", "this", "be", "have", "has", "not", "you", "he", "she", "they", "we",
        "from", "or", "but", "which", "will", "would", "can", "there", "their", "what", "about",
        "if", "my", "your", "all", "been", "more", "when", "who", "just", "into", "than", "them",
    )

    private val wordSplit = Regex("[^\\p{L}]+")

    fun detect(text: String, fallback: String = "German"): String {
        val sample = text.take(4000).lowercase(Locale.ROOT)
        var sDe = 0.0
        var sTr = 0.0
        var sEn = 0.0

        for (w in sample.split(wordSplit)) {
            if (w.isEmpty()) continue
            if (w in de) sDe += 1
            if (w in tr) sTr += 1
            if (w in en) sEn += 1
            // Schwache Hinweise: typische Wortendungen / Buchstabenfolgen
            if (w.length > 4) {
                if (w.endsWith("ing") || w.endsWith("tion") || w.endsWith("ly") || w.contains("th")) sEn += 0.5
                if (w.endsWith("ung") || w.contains("sch") || w.contains("cht") || w.endsWith("keit")) sDe += 0.5
                if (w.endsWith("lar") || w.endsWith("ler") || w.contains("yor") || w.endsWith("dır") || w.endsWith("miş")) sTr += 0.5
            }
        }
        for (c in sample) {
            when (c) {
                'ğ', 'ı', 'ş' -> sTr += 1.5 // gibt es nur im Tuerkischen
                'ç' -> sTr += 0.5
                'ä', 'ß' -> sDe += 1.5     // gibt es nur im Deutschen
            }
        }

        val best = maxOf(sDe, sTr, sEn)
        if (best <= 0.0) return fallback
        return when (best) {
            sTr -> "Turkish"
            sEn -> if (sEn > sDe) "English" else "German"
            else -> "German"
        }
    }
}
