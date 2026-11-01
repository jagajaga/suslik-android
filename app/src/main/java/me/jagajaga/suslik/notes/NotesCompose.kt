/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

// Compose pieces still used by the Meetings / People screens (meetingsync-ui); removed with Compose.

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.delay
import me.jagajaga.meetingsync.ui.AppTheme
import me.jagajaga.meetingsync.ui.EmptyState
import me.jagajaga.meetingsync.ui.Loading
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusApi
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusStrings
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.theme.Theme

private sealed interface Load<out T> {
  data object Loading : Load<Nothing>
  data class Error(val message: String) : Load<Nothing>
  data class Ok<T>(val value: T) : Load<T>
}

@Composable
private fun <T> load(key: Any?, fetch: suspend () -> T): Load<T> {
  var state by remember(key) { mutableStateOf<Load<T>>(Load.Loading) }
  LaunchedEffect(key) { state = runCatching { Load.Ok(fetch()) }.getOrElse { Load.Error(it.message ?: it.toString()) } }
  return state
}

@Composable
fun NoteListItem(n: NoteRow, onClick: () -> Unit) {
  ListItem(
    headlineContent = { Text(n.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    supportingContent = {
      val sub = n.snippet?.replace(Regex("\\s+"), " ")
        ?: (n.path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { "$it · " }.orEmpty() +
          DateUtils.getRelativeTimeSpanString(n.mtime * 1000, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS))
      Text(sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
    },
    leadingContent = { Icon(Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
    modifier = Modifier.clickable(onClick = onClick),
  )
}

/** On a person's page: their vault note and the notes that link to it. */
@Composable
fun PersonNotes(personId: String?, name: String) {
  val ctx = LocalContext.current
  val state = load(personId to name) {
    val o = SusApi.get("/api/v1/notes/person/" + SusApi.q(personId ?: "-") + "?name=" + SusApi.q(name))
    listOfNotNull(o.optJSONObject("note")?.let { NoteRow.parse(it) }) + NoteRow.list(o.optJSONArray("mentions"))
  }
  val rows = (state as? Load.Ok)?.value.orEmpty()
  if (rows.isEmpty()) return
  Column(Modifier.padding(top = 8.dp)) {
    Text(SusStrings.get(SusStrings.NOTES), style = MaterialTheme.typography.titleSmall)
    rows.take(12).forEach { r -> NoteListItem(r) { SusNotes.open(ctx, r.path) } }
  }
}

/** On a recording's page: the meeting's vault note. */
@Composable
fun MeetingNotes(meetingId: String) {
  val ctx = LocalContext.current
  val state = load(meetingId) { NoteRow.list(SusApi.get("/api/v1/notes/meeting/" + SusApi.q(meetingId)).optJSONArray("notes")) }
  val rows = (state as? Load.Ok)?.value.orEmpty()
  if (rows.isEmpty()) return
  Column(Modifier.padding(top = 12.dp)) {
    Text(SusStrings.get(SusStrings.NOTES), style = MaterialTheme.typography.titleSmall)
    rows.forEach { r -> NoteListItem(r) { SusNotes.open(ctx, r.path) } }
  }
}
