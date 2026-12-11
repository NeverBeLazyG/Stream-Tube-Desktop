package com.streamtube.app.data.innertube

import com.streamtube.app.data.innertube.J.get
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put

/** One entry of the account's notification inbox (the bell on youtube.com). */
data class YtNotification(
    val id: String,
    val text: String,
    val time: String,
    val avatar: String?,
    val thumbnail: String?,
    val read: Boolean,
    /** Where a tap goes, e.g. /watch?v=…&lc=… for a reply to a comment. */
    val url: String?,
    val videoId: String? = null,
    /** The watch endpoint's params: with them the comments start with the highlighted comment. */
    val params: String? = null,
    /** The comment or reply the notification is about (lc=), when found. */
    val commentId: String? = null,
    /** The renderer as YouTube sent it (long-press copies it, for fixing the parser). */
    val raw: String = "",
)

/** A notification was opened: play [videoId] and open its comments with [commentId] on top. */
data class CommentJump(val videoId: String, val commentId: String?)

/** The lc= parameter of a notification's link: the comment or reply it is about. */
fun commentIdOf(url: String?): String? =
    url?.let { Regex("[?&]lc=([^&#]+)").find(it)?.groupValues?.get(1) }?.let { java.net.URLDecoder.decode(it, "UTF-8") }

data class NotificationPage(val items: List<YtNotification>, val next: String?)

/** The bell: unseen count and the inbox, read with the youtube.com session (WEB client). */
object YouTubeNotifications {
    suspend fun unseenCount(auth: InnerTubeAuth): Int {
        val r = InnerTube.call("notification/get_unseen_count", InnerTube.Client.WEB, auth) {}
        J.long(r["unseenCount"])?.let { return it.toInt() }
        J.find(r, "updateNotificationsUnseenCountAction")?.let { a -> J.long(a["unseenCount"])?.let { return it.toInt() } }
        return J.long(J.find(r, "unseenCount"))?.toInt() ?: 0
    }

    suspend fun inbox(auth: InnerTubeAuth, continuation: String? = null): NotificationPage {
        val r = InnerTube.call("notification/get_notification_menu", InnerTube.Client.WEB, auth) {
            if (continuation != null) put("ctoken", continuation)
            else put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
        }
        return parse(r)
    }

    fun parse(r: JsonElement): NotificationPage {
        val items = J.findAll(r, "notificationRenderer").mapNotNull { n ->
            val text = J.optText(n["shortMessage"]) ?: return@mapNotNull null
            val nav = n["navigationEndpoint"]
            // YouTube puts the target in different places per kind; search the whole entry
            val all = n.toString()
            val urls = J.findAll(n, "url").mapNotNull { J.str(it) }
            val watchUrl = urls.firstOrNull { it.contains("watch?v=") || it.contains("/shorts/") }
            val vid = J.s(nav, "/watchEndpoint/videoId")
                ?: J.str(J.find(nav, "videoId"))
                ?: watchUrl?.let { Regex("(?:v=|/shorts/)([\\w-]{11})").find(it)?.groupValues?.get(1) }
                ?: J.str(J.find(n, "videoId"))
                ?: Regex("watch\\?v=([\\w-]{11})").find(all)?.groupValues?.get(1)
            val lc = commentIdOf(watchUrl)
                ?: J.str(J.find(n, "linkedCommentId")) ?: J.str(J.find(n, "highlightedCommentId"))
                ?: Regex("[?&](?:amp;)?lc=([\\w.\\-]+)").find(all)?.groupValues?.get(1)
            YtNotification(
                id = J.str(n["notificationId"]) ?: text.hashCode().toString(),
                text = text,
                time = J.optText(n["sentTimeText"]).orEmpty(),
                avatar = J.bestThumb(n["thumbnail"]),
                thumbnail = J.bestThumb(n["videoThumbnail"]),
                read = J.bool(n["read"]) ?: false,
                url = watchUrl ?: J.s(nav, "/commandMetadata/webCommandMetadata/url")
                    ?: vid?.let { "/watch?v=$it" },
                videoId = vid,
                params = J.s(nav, "/watchEndpoint/params"),
                commentId = lc,
                raw = all,
            )
        }.distinctBy { it.id }
        val cont = J.findAll(r, "continuationItemRenderer").firstNotNullOfOrNull {
            J.str(J.find(it, "getNotificationMenuEndpoint")?.get("ctoken")) ?: J.str(J.find(it, "ctoken"))
        }
        return NotificationPage(items, cont)
    }

    /**
     * Tells YouTube the inbox was seen, the way youtube.com does when the menu opens: it posts the
     * serialized requests the menu answer carries. Errors are ignored; the badge is reset locally too.
     */
    suspend fun markSeen(auth: InnerTubeAuth, menuAnswer: JsonElement) {
        val requests = J.findAll(menuAnswer, "serializedRecordNotificationInteractionsRequest").mapNotNull { J.str(it) }.distinct()
        for (s in requests) runCatching {
            InnerTube.call("notification/record_interactions", InnerTube.Client.WEB, auth) {
                put("serializedRecordNotificationInteractionsRequest", s)
            }
        }
    }

    /** The first page and the raw answer (for [markSeen]). */
    suspend fun firstPage(auth: InnerTubeAuth): Pair<NotificationPage, JsonElement> {
        val r = InnerTube.call("notification/get_notification_menu", InnerTube.Client.WEB, auth) {
            put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
        }
        return parse(r) to r
    }
}
