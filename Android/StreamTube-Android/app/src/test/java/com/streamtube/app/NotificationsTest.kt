package com.streamtube.app

import com.streamtube.app.data.innertube.YouTubeNotifications
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The bell: parsing the notification menu answer. */
@RunWith(RobolectricTestRunner::class)
class NotificationsTest {
    @Test
    fun parsesInboxItemsAndContinuation() {
        val raw = """
        {"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"sections":[{"multiPageMenuNotificationSectionRenderer":{"items":[
          {"notificationRenderer":{"notificationId":"n1","read":false,
            "shortMessage":{"simpleText":"@heinrich hat geantwortet: nein"},
            "sentTimeText":{"simpleText":"vor 43 Minuten"},
            "thumbnail":{"thumbnails":[{"url":"https://a/1.jpg","width":88,"height":88}]},
            "videoThumbnail":{"thumbnails":[{"url":"https://v/1.jpg","width":320,"height":180}]},
            "navigationEndpoint":{"commandMetadata":{"webCommandMetadata":{"url":"/watch?v=abc&lc=XYZ"}},"watchEndpoint":{"videoId":"abc","params":"PARAMS"}}}},
          {"continuationItemRenderer":{"continuationEndpoint":{"getNotificationMenuEndpoint":{"ctoken":"NEXT"}}}}
        ]}}]}}}}]}
        """.trimIndent()
        val page = YouTubeNotifications.parse(Json.parseToJsonElement(raw))
        assertEquals(1, page.items.size)
        val n = page.items[0]
        assertEquals("@heinrich hat geantwortet: nein", n.text)
        assertEquals("vor 43 Minuten", n.time)
        assertEquals("abc", n.videoId)
        assertEquals("PARAMS", n.params)
        assertEquals("/watch?v=abc&lc=XYZ", n.url)
        assertFalse(n.read)
        assertEquals("NEXT", page.next)
    }

    @Test
    fun highlightTokenMatchesYouTube() {
        // youtube.com's own token for /watch?v=dQw4w9WgXcQ&lc=Ugzemy2nvw_7EyaIWj54AaABAg
        assertEquals(
            "Eg0SC2RRdzR3OVdnWGNRGAYyQiIuIgtkUXc0dzlXZ1hjUTAAeAKCARpVZ3plbXkybnZ3XzdFeWFJV2o1NEFhQUJBZ0IQY29tbWVudHMtc2VjdGlvbg%3D%3D",
            com.streamtube.app.data.innertube.YouTubeWeb.highlightToken("dQw4w9WgXcQ", "Ugzemy2nvw_7EyaIWj54AaABAg"),
        )
        assertEquals("Ugx.Abc_1", com.streamtube.app.data.innertube.commentIdOf("/watch?v=abc&lc=Ugx.Abc_1&pp=x"))
        assertEquals(null, com.streamtube.app.data.innertube.commentIdOf("/watch?v=abc"))
    }

    @Test
    fun findsTheTargetWhereverYouTubePutsIt() {
        val raw = """
        {"items":[{"notificationRenderer":{"notificationId":"n2","shortMessage":{"simpleText":"@a hat geantwortet"},
          "navigationEndpoint":{"commandExecutorCommand":{"commands":[{"commandMetadata":{"webCommandMetadata":{"url":"/watch?v=xyzXYZ12345&lc=Ugw1.AbC-d_9"}},
             "watchEndpoint":{"videoId":"xyzXYZ12345"}}]}},
          "thumbnail":{"thumbnails":[{"url":"https://yt3.ggpht.com/a.jpg"}]}}}]}
        """.trimIndent()
        val n = YouTubeNotifications.parse(Json.parseToJsonElement(raw)).items.single()
        assertEquals("xyzXYZ12345", n.videoId)
        assertEquals("Ugw1.AbC-d_9", n.commentId)
        assertEquals("/watch?v=xyzXYZ12345&lc=Ugw1.AbC-d_9", n.url)
    }
}
