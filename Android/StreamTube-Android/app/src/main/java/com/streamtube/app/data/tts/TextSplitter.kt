package com.streamtube.app.data.tts

import kotlin.math.ceil

/**
 * Schneidet langen Text in Bloecke fuer den Server.
 * Gleiche Logik wie getDynamicChunk/findSplitPoint im TTS-Streamer:
 * Schnitt am letzten Satzende vor der Zielgroesse (aber nicht vor 30 %),
 * sonst am letzten Leerzeichen, sonst hart. Ein Rest bis 120 % kommt komplett mit.
 */
object TextSplitter {

    fun split(text: String, size: Int): List<String> {
        val target = size.coerceAtLeast(100)
        val out = mutableListOf<String>()
        var off = 0
        while (true) {
            while (off < text.length && text[off].isWhitespace()) off++
            if (off >= text.length) break
            val remaining = text.length - off
            if (remaining <= ceil(target * 1.2).toInt()) {
                out += text.substring(off).trim()
                break
            }
            val splitAt = findSplitPoint(text, off, target)
            val chunk = text.substring(off, splitAt).trim()
            if (chunk.isNotEmpty()) out += chunk
            off = splitAt
        }
        return out
    }

    private fun isSentenceEnd(c: Char) = c == '.' || c == '!' || c == '?' || c == '…'

    private fun findSplitPoint(t: String, from: Int, maxLen: Int): Int {
        val end = from + maxLen
        if (end >= t.length) return t.length
        val start = from + (maxLen * 0.3).toInt()

        for (i in end downTo start) {
            if (!isSentenceEnd(t[i])) continue
            val next = t.getOrNull(i + 1)
            if (next != null && next.isLetter()) continue
            var s = i + 1
            // Schliessende Klammern, Anfuehrungszeichen usw. mitnehmen
            while (s < t.length && !t[s].isWhitespace() && !t[s].isLetterOrDigit()) s++
            while (s < t.length && t[s].isWhitespace()) s++
            if (s > from) return s
        }

        for (i in end downTo start) {
            if (!t[i].isWhitespace()) continue
            var s = i + 1
            while (s < t.length && t[s].isWhitespace()) s++
            if (s < t.length) return s
        }

        return end
    }
}

