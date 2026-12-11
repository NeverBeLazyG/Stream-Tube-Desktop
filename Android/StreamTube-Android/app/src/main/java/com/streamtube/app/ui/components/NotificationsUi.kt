package com.streamtube.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.streamtube.app.data.innertube.YouTubeNotifications
import com.streamtube.app.data.innertube.YtNotification
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.describe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The bell in the top bar, with YouTube's red count. Shown when a youtube.com session is connected. */
@Composable
fun NotificationBellButton() {
    val c = LocalContainer.current
    val bell = c.bell
    if (!bell.available) return
    val count by bell.badge.collectAsState()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { bell.refresh(); delay(5 * 60_000L) }
    }
    IconButton(onClick = { open = true; bell.opened() }) {
        BadgedBox(badge = {
            if (count > 0) Badge(containerColor = Color(0xFFFF0033), contentColor = Color.White) { Text(if (count > 99) "99+" else count.toString()) }
        }) { Icon(if (count > 0) Icons.Outlined.Notifications else Icons.Outlined.NotificationsNone, "Benachrichtigungen") }
    }
    if (open) NotificationsDialog(onDismiss = { open = false })
}

@Composable
private fun NotificationsDialog(onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<YtNotification>() }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val context = androidx.compose.ui.platform.LocalContext.current

    fun loadFirst() {
        val auth = c.account.webAuth() ?: run { error = "Verbinde deine Google-Sitzung unter „Konto“."; loading = false; return }
        loading = true; error = null
        scope.launch {
            runCatching { YouTubeNotifications.firstPage(auth) }
                .onSuccess { (page, raw) ->
                    items.clear(); items.addAll(page.items); next = page.next
                    launch { YouTubeNotifications.markSeen(auth, raw) }
                }
                .onFailure { error = describe(it) }
            loading = false
        }
    }
    LaunchedEffect(Unit) { loadFirst() }
    listState.OnNearEnd {
        val token = next ?: return@OnNearEnd
        val auth = c.account.webAuth() ?: return@OnNearEnd
        if (loading) return@OnNearEnd
        loading = true
        next = null
        scope.launch {
            runCatching { YouTubeNotifications.inbox(auth, token) }
                .onSuccess { p -> val have = items.map { it.id }.toSet(); items.addAll(p.items.filter { it.id !in have }); next = p.next }
            loading = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                    Text("Benachrichtigungen", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp))
                }
                when {
                    items.isEmpty() && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    items.isEmpty() && error != null -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error!!, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { loadFirst() }) { Text("Nochmal versuchen") }
                    }
                    items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Keine Benachrichtigungen.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> LazyColumn(state = listState) {
                        items(items, key = { it.id }) { n ->
                            NotificationRow(n, onLongClick = {
                                // for fixing the parser: the entry as YouTube sent it
                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("notification", n.raw))
                                actions.toast("Rohdaten in die Zwischenablage kopiert")
                            }) {
                                val vid = n.videoId
                                if (vid == null && n.url == null) {
                                    actions.toast("Kein Video zu dieser Benachrichtigung gefunden. Lange drücken kopiert die Daten.")
                                    return@NotificationRow
                                }
                                onDismiss()
                                if (vid != null) {
                                    c.commentJump.value = com.streamtube.app.data.innertube.CommentJump(vid, n.commentId)
                                    actions.playVideo(com.streamtube.app.data.model.VideoItem(vid, ""))
                                    return@NotificationRow
                                }
                                val url = n.url ?: return@NotificationRow
                                val full = if (url.startsWith("http")) url else "https://www.youtube.com$url"
                                if (!actions.handleLink(full)) actions.openUrl(full)
                            }
                        }
                        if (loading) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationRow(n: YtNotification, onLongClick: () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(start = 6.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(14.dp).padding(top = 20.dp), contentAlignment = Alignment.Center) {
            if (!n.read) Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF3EA6FF)))
        }
        Avatar(n.avatar, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(n.text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (n.read) FontWeight.Normal else FontWeight.Medium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (n.time.isNotEmpty()) Text(n.time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (n.thumbnail != null) {
            Spacer(Modifier.width(10.dp))
            AsyncImage(
                model = n.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
            )
        }
    }
}
