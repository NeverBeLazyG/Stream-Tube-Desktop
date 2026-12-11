package com.streamtube.app

import com.streamtube.app.data.ai.AiCommand
import com.streamtube.app.data.ai.AiConfig
import com.streamtube.app.data.ai.AiTarget
import com.streamtube.app.data.ai.AiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI Helper: placeholders, cleaning, captions and the command file. */
class AiHelperTest {
    @Test
    fun placeholdersAreReplacedInOnePass() {
        val p = AiText.buildPrompt("A \${output} B \${transcript} C {{ text }}", "TXT \${transcript}", "SPOKEN")
        assertEquals("A TXT \${transcript} B SPOKEN C TXT \${transcript}", p)
        assertEquals("Do it\n\n----\n\nhello", AiText.buildPrompt("Do it  ", "hello", ""))
    }

    @Test
    fun whatACommandNeeds() {
        assertTrue(AiText.textRequired("x \${output}"))
        assertTrue(AiText.textRequired("no placeholder"))
        assertFalse(AiText.textRequired("sum \${transcript}"))
        assertTrue(AiText.needsTranscript("sum \${Transkript}"))
    }

    @Test
    fun fencesKeysAndMentions() {
        assertEquals("hi\nthere", AiText.withoutFence("```text\nhi\nthere\n```"))
        assertEquals("plain", AiText.withoutFence("  plain "))
        assertEquals("abc123", AiText.cleanKey("“abc​ 123”\n"))
        assertEquals(null, AiText.badKeyChar("abc"))
        assertTrue(AiText.badKeyChar("ab—c") != null)
        assertEquals("@bob " to "hello", AiText.splitMention("@bob hello"))
        assertEquals("" to "hello", AiText.splitMention("hello"))
    }

    @Test
    fun captionsBecomePlainText() {
        val vtt = """
            WEBVTT
            Kind: captions
            Language: en

            00:00:00.000 --> 00:00:02.000 align:start position:0%
            hello<00:00:00.500><c> world</c>

            00:00:02.000 --> 00:00:04.000
            hello world
            it&#39;s &amp; fine
        """.trimIndent()
        assertEquals("hello world it's & fine", AiText.vttToText(vtt))
    }

    @Test
    fun commandFileRoundTrip() {
        val cfg = AiConfig(befehle = listOf(AiCommand("a", "One", "p \${output}", "anzeigen"), AiCommand("b", "Two", "q")))
        val back = AiText.importJson(AiText.exportJson(cfg, "2026-12-11T00:00:00Z"))
        assertEquals(cfg.befehle, back)
        val messy = """{"befehle":[{"id":"x","name":"A","prompt":"p"},{"id":"x","name":"B","prompt":"q","ziel":"weird"},{"name":"","prompt":"z"}]}"""
        val list = AiText.importJson(messy)
        assertEquals(2, list.size)
        assertTrue(list[0].id != list[1].id)
        assertEquals(AiTarget.Auto.id, list[1].ziel)
    }

    @Test
    fun originalTrackAndJson3() {
        val en = AiText.Track("u-en", "en", false)
        val deAsr = AiText.Track("u-de-asr", "de", true)
        val de = AiText.Track("u-de", "de", false)
        val ar = AiText.Track("u-ar", "ar", false)
        // no dubbing: the automatic track tells the language, written captions win
        assertEquals(de, AiText.pickTrack(listOf(ar, en, deAsr, de), emptyList(), null))
        // dubbed video: the ".4" audio track is the original
        val audio = listOf(AiText.AudioTrack("de-DE.10", 2), AiText.AudioTrack("en-US.4", 0))
        assertEquals(en, AiText.pickTrack(listOf(ar, en, de), audio, 0))
        val j = """{"events":[{"segs":[{"utf8":"Hello"},{"utf8":" there"}]},{"tStartMs":5},{"segs":[{"utf8":"\n world "}]}]}"""
        assertEquals("Hello there world", AiText.json3ToText(j))
    }
}
