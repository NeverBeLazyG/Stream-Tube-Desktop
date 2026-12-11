package com.streamtube.app.data.account

import android.content.Context
import com.streamtube.app.data.innertube.YouTubeNotifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The red number on the bell. YouTube's unseen count, minus what was already there when the
 * inbox was last opened (in case YouTube does not reset its count for this client).
 */
class NotificationBell(context: Context, private val account: AccountRepository) {
    private val prefs = context.getSharedPreferences("bell", Context.MODE_PRIVATE)
    private val _badge = MutableStateFlow(0)
    val badge: StateFlow<Int> = _badge.asStateFlow()
    @Volatile private var lastServer = 0

    /** True when a youtube.com session is connected (the bell needs it). */
    val available: Boolean get() = account.webAuth() != null

    suspend fun refresh() {
        val auth = account.webAuth() ?: run { _badge.value = 0; return }
        val n = runCatching { YouTubeNotifications.unseenCount(auth) }.getOrNull() ?: return
        lastServer = n
        var base = prefs.getInt("base", 0)
        if (n < base) { base = 0; prefs.edit().putInt("base", 0).apply() } // YouTube reset its count
        _badge.value = (n - base).coerceAtLeast(0)
    }

    /** The inbox was opened: everything there now counts as seen. */
    fun opened() {
        prefs.edit().putInt("base", lastServer).apply()
        _badge.value = 0
    }
}
