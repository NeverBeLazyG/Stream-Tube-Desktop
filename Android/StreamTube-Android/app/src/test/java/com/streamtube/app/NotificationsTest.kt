package com.streamtube.app

import com.streamtube.app.data.innertube.YouTubeNotifications
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The bell: parsing the notification menu answer. */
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
}
