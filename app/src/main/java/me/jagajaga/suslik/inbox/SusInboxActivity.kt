/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.inbox

import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.suspendCancellableCoroutine
import me.jagajaga.meetingsync.ui.AppTheme
import me.jagajaga.meetingsync.ui.EmptyState
import me.jagajaga.meetingsync.ui.Loading
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONObject
import org.thunderdog.challegram.theme.Theme

/** Inbox: the bot's own notifications, newest first. Swipe left to dismiss, right to mark read; tap opens. */
class SusInboxActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent { AppTheme(dark = Theme.isDark(), dynamic = false) { InboxScreen() } }
  }

  private sealed interface State {
    data object Loading : State
    data class Error(val message: String) : State
    data class Ok(val items: List<InboxItem>) : State
  }

  private suspend fun fetch(): State = suspendCancellableCoroutine { cont ->
    SusInbox.call("GET", "/api/v1/inbox", null) { json, err ->
      val s = if (json == null) State.Error(err ?: "?") else runCatching {
        val arr = JSONObject(json).getJSONArray("items")
        State.Ok((0 until arr.length()).map { InboxItem.parse(arr.getJSONObject(it)) })
      }.getOrElse { State.Error(it.toString()) }
      cont.resumeWith(Result.success(s))
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun InboxScreen() {
    var state by remember { mutableStateOf<State>(State.Loading) }
    var refreshing by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val changed by SusInbox.changed.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Reload on every return to the screen and whenever an item arrives or changes elsewhere.
    LaunchedEffect(changed) {
      lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        state = fetch().let { if (it is State.Error && state is State.Ok) state else it }
        refreshing = false
      }
    }
    fun local(id: String, change: (List<InboxItem>) -> List<InboxItem>) {
      (state as? State.Ok)?.let { state = State.Ok(change(it.items)) }
      SusInbox.cancel(this, id)
    }
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text(SusStrings.get(SusStrings.INBOX)) },
          navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) } },
        )
      },
      snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
      PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; SusInbox.bump() }, modifier = Modifier.padding(pad)) {
        when (val s = state) {
          is State.Loading -> Loading()
          is State.Error -> LazyColumn(Modifier.fillMaxSize()) { item { EmptyState("Can't reach the server", s.message) } }
          is State.Ok -> if (s.items.isEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) { item { EmptyState(SusStrings.get(SusStrings.INBOX), SusStrings.get(SusStrings.INBOX_EMPTY)) } }
          } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
              items(s.items, key = { it.id }) { item ->
                InboxRow(item,
                  onOpen = {
                    local(item.id) { l -> l.map { if (it.id == item.id) it.copy(read = true) else it } }
                    SusInbox.open(this@SusInboxActivity, item.id)
                  },
                  onRead = {
                    local(item.id) { l -> l.map { if (it.id == item.id) it.copy(read = true) else it } }
                    SusInbox.call("POST", "/api/v1/inbox/${android.net.Uri.encode(item.id)}/read", "{}") { _, _ -> }
                  },
                  onDismiss = {
                    local(item.id) { l -> l.filter { it.id != item.id } }
                    SusInbox.call("POST", "/api/v1/inbox/${android.net.Uri.encode(item.id)}/dismiss", "{}") { _, _ -> }
                  })
              }
            }
          }
        }
      }
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun InboxRow(item: InboxItem, onOpen: () -> Unit, onRead: () -> Unit, onDismiss: () -> Unit) {
    val swipe = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
      when (v) {
        SwipeToDismissBoxValue.EndToStart -> { onDismiss(); true }
        SwipeToDismissBoxValue.StartToEnd -> { onRead(); false } // springs back, now read
        else -> false
      }
    })
    SwipeToDismissBox(
      state = swipe,
      enableDismissFromStartToEnd = !item.read,
      backgroundContent = {
        val toRead = swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
        Box(
          Modifier.fillMaxSize().background(if (toRead) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 24.dp),
          contentAlignment = if (toRead) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
          Icon(if (toRead) Icons.Outlined.DoneAll else Icons.Outlined.Delete,
            contentDescription = SusStrings.get(if (toRead) SusStrings.INBOX_MARK_READ else SusStrings.INBOX_DISMISSED),
            tint = if (toRead) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer)
        }
      },
    ) {
      Surface(Modifier.fillMaxWidth().clickable(onClick = onOpen), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
          Box(Modifier.padding(top = 7.dp).size(8.dp).background(
            if (item.read) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primary, CircleShape))
          Spacer(Modifier.width(12.dp))
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(item.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                fontWeight = if (item.read) FontWeight.Normal else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
              Spacer(Modifier.width(8.dp))
              Text(DateUtils.getRelativeTimeSpanString(item.createdAt * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE).toString(), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val body = SusInbox.plain(item.body)
            if (body.isNotEmpty()) Text(body, style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
  }
}
