/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notes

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

/** A note in a list (browse, search, backlinks, a person's notes). */
data class NoteRow(val path: String, val title: String, val mtime: Long, val snippet: String?) {
  companion object {
    fun parse(o: JSONObject) = NoteRow(o.getString("path"), o.optString("title"), o.optLong("mtime"), o.optString("snippet").takeIf { it.isNotEmpty() })
    fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { parse(a!!.getJSONObject(it)) }
  }
}

object SusNotes {
  /** Opens Notes, at a note (vault path) over the folder list when given. */
  @JvmStatic
  fun open(context: Context, path: String? = null) {
    context.startActivity(Intent(context, SusNotesActivity::class.java).putExtra("path", path)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
  }

  fun noteRoute(path: String) = "note?path=" + Uri.encode(path)
}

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

class SusNotesActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val target = if (savedInstanceState == null) intent.getStringExtra("path") else null
    setContent {
      AppTheme(dark = Theme.isDark(), dynamic = false) {
        val nav = rememberNavController()
        // A deep link builds the stack: the vault's top folder, then the note over it.
        LaunchedEffect(target) { if (target != null) nav.navigate(SusNotes.noteRoute(target)) }
        NavHost(nav, startDestination = "browse?dir=") {
          composable("browse?dir={dir}", arguments = listOf(navArgument("dir") { type = NavType.StringType; defaultValue = "" })) { e ->
            BrowseScreen(e.arguments?.getString("dir").orEmpty(), nav) { if (!nav.popBackStack()) finish() }
          }
          composable("note?path={path}", arguments = listOf(navArgument("path") { type = NavType.StringType; defaultValue = "" })) { e ->
            NoteScreen(e.arguments?.getString("path").orEmpty(), nav) { if (!nav.popBackStack()) finish() }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowseScreen(dir: String, nav: NavHostController, onBack: () -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  var debounced by remember { mutableStateOf("") }
  LaunchedEffect(query) { delay(300); debounced = query.trim() }
  val folder = load(dir) { SusApi.get("/api/v1/notes?dir=" + SusApi.q(dir)) }
  val results = load(debounced) { if (debounced.isEmpty()) null else NoteRow.list(SusApi.get("/api/v1/notes/search?q=" + SusApi.q(debounced)).optJSONArray("notes")) }
  val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
  val daily = if (dir.isEmpty()) load("daily") { SusApi.get("/api/v1/notes/daily?date=$today").optJSONObject("note")?.let { NoteRow.parse(it) } } else null
  Scaffold(topBar = {
    TopAppBar(
      title = { Text(if (dir.isEmpty()) SusStrings.get(SusStrings.NOTES) else dir.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) } },
    )
  }) { pad ->
    LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
      if (dir.isEmpty()) item {
        OutlinedTextField(
          value = query, onValueChange = { query = it }, singleLine = true,
          placeholder = { Text(SusStrings.get(SusStrings.NOTES_SEARCH)) },
          leadingIcon = { Icon(Icons.Outlined.Search, null) },
          shape = MaterialTheme.shapes.large,
          colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedBorderColor = MaterialTheme.colorScheme.surfaceContainerLow,
          ),
          modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 8.dp),
        )
      }
      if (debounced.isNotEmpty()) {
        when (results) {
          is Load.Loading -> item { Box(Modifier.fillMaxWidth().height(160.dp)) { Loading() } }
          is Load.Error -> item { EmptyState(SusStrings.get(SusStrings.NOTES), results.message) }
          is Load.Ok -> {
            val list = results.value.orEmpty()
            if (list.isEmpty()) item { EmptyState(SusStrings.get(SusStrings.NOTHING_FOUND), "") }
            items(list, key = { "s:" + it.path }) { NoteListItem(it) { nav.navigate(SusNotes.noteRoute(it.path)) } }
          }
        }
        return@LazyColumn
      }
      (daily as? Load.Ok)?.value?.let { d ->
        item {
          ListItem(
            headlineContent = { Text(SusStrings.get(SusStrings.NOTES_TODAY)) },
            supportingContent = { Text(d.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingContent = { Icon(Icons.Outlined.Today, null, tint = MaterialTheme.colorScheme.primary) },
            modifier = Modifier.clickable { nav.navigate(SusNotes.noteRoute(d.path)) },
          )
          HorizontalDivider()
        }
      }
      when (folder) {
        is Load.Loading -> item { Box(Modifier.fillMaxWidth().height(240.dp)) { Loading() } }
        is Load.Error -> item { EmptyState(SusStrings.get(SusStrings.NOTES), folder.message) }
        is Load.Ok -> {
          val folders = folder.value.optJSONArray("folders")
          val notes = NoteRow.list(folder.value.optJSONArray("notes"))
          val fl = (0 until (folders?.length() ?: 0)).map { folders!!.getJSONObject(it) }
          if (fl.isEmpty() && notes.isEmpty()) item { EmptyState(SusStrings.get(SusStrings.NOTES), SusStrings.get(SusStrings.NOTES_EMPTY)) }
          items(fl, key = { "f:" + it.getString("path") }) { f ->
            ListItem(
              headlineContent = { Text(f.getString("name"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
              trailingContent = { Text(f.optInt("count").toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
              leadingContent = { Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
              modifier = Modifier.clickable { nav.navigate("browse?dir=" + Uri.encode(f.getString("path"))) },
            )
          }
          items(notes, key = { "n:" + it.path }) { NoteListItem(it) { nav.navigate(SusNotes.noteRoute(it.path)) } }
        }
      }
    }
  }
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

private data class Note(
  val path: String, val title: String, val blocks: List<NoteMarkdown.Block>, val links: Map<String, String?>,
  val backlinks: List<NoteRow>, val personId: String?, val meetingId: String?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteScreen(path: String, nav: NavHostController, onBack: () -> Unit) {
  val ctx = LocalContext.current
  val state = load(path) {
    val o = SusApi.get("/api/v1/notes/note?path=" + SusApi.q(path))
    val lj = o.optJSONObject("links")
    val links = lj?.keys()?.asSequence()?.associateWith { k -> lj.optString(k).takeIf { !lj.isNull(k) && it.isNotEmpty() } }.orEmpty()
    Note(o.getString("path"), o.optString("title"), NoteMarkdown.parse(o.optString("markdown")), links,
      NoteRow.list(o.optJSONArray("backlinks")), o.optString("personId").takeIf { !o.isNull("personId") && it.isNotEmpty() },
      o.optString("meetingId").takeIf { !o.isNull("meetingId") && it.isNotEmpty() })
  }
  val title = (state as? Load.Ok)?.value?.title ?: path.substringAfterLast('/').removeSuffix(".md")
  Scaffold(topBar = {
    TopAppBar(
      title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) } },
    )
  }) { pad ->
    when (state) {
      is Load.Loading -> Box(Modifier.padding(pad)) { Loading() }
      is Load.Error -> Box(Modifier.padding(pad)) { EmptyState(title, state.message) }
      is Load.Ok -> {
        val n = state.value
        val openWiki: (String) -> Unit = { target -> n.links[target]?.let { nav.navigate(SusNotes.noteRoute(it)) } }
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (n.personId != null || n.meetingId != null) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              n.personId?.let { id ->
                AssistChip(onClick = { ctx.startActivity(SusLinks.intent(ctx, SusLink.person(id))) },
                  label = { Text(SusStrings.get(SusStrings.OPEN_PERSON)) }, leadingIcon = { Icon(Icons.Outlined.Person, null) })
              }
              n.meetingId?.let { id ->
                AssistChip(onClick = { ctx.startActivity(SusLinks.intent(ctx, SusLink.meeting(id))) },
                  label = { Text(SusStrings.get(SusStrings.OPEN_MEETING)) }, leadingIcon = { Icon(Icons.Outlined.Mic, null) })
              }
            }
          }
          items(n.blocks.size) { i -> BlockView(n.blocks[i], n.links, openWiki) }
          if (n.backlinks.isNotEmpty()) {
            item {
              Spacer(Modifier.height(16.dp))
              Text(SusStrings.get(SusStrings.NOTES_LINKED_FROM), style = MaterialTheme.typography.titleSmall)
            }
            items(n.backlinks, key = { "b:" + it.path }) { NoteListItem(it) { nav.navigate(SusNotes.noteRoute(it.path)) } }
          }
        }
      }
    }
  }
}

@Composable
private fun BlockView(b: NoteMarkdown.Block, links: Map<String, String?>, openWiki: (String) -> Unit) {
  val t = MaterialTheme.typography
  when (b) {
    is NoteMarkdown.Block.Heading -> Text(spans(b.text, links, openWiki), Modifier.padding(top = if (b.level <= 2) 12.dp else 6.dp),
      style = when (b.level) { 1 -> t.headlineSmall; 2 -> t.titleLarge; 3 -> t.titleMedium; else -> t.titleSmall })
    is NoteMarkdown.Block.Paragraph -> Text(spans(b.text, links, openWiki), style = t.bodyLarge)
    is NoteMarkdown.Block.Bullet -> Row(Modifier.padding(start = (b.depth * 16).dp)) {
      Text(b.marker, Modifier.width(22.dp), style = t.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(spans(b.text, links, openWiki), style = t.bodyLarge)
    }
    is NoteMarkdown.Block.Quote -> Row {
      Box(Modifier.width(3.dp).height(22.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
      Spacer(Modifier.width(10.dp))
      Text(spans(b.text, links, openWiki), style = t.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    is NoteMarkdown.Block.Code -> Text(b.text,
      Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp)).padding(10.dp),
      style = t.bodyMedium.copy(fontFamily = FontFamily.Monospace))
    is NoteMarkdown.Block.Embed -> Row(verticalAlignment = Alignment.CenterVertically) {
      Text("📎 " + b.target, style = t.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    NoteMarkdown.Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 6.dp))
  }
}

@Composable
private fun spans(list: List<NoteMarkdown.Span>, links: Map<String, String?>, openWiki: (String) -> Unit): AnnotatedString {
  val linkColor = MaterialTheme.colorScheme.primary
  val missing = MaterialTheme.colorScheme.onSurfaceVariant
  val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
  return buildAnnotatedString {
    for (s in list) when (s) {
      is NoteMarkdown.Span.Text -> withStyle(SpanStyle(
        fontWeight = if (s.bold) FontWeight.SemiBold else null, fontStyle = if (s.italic) FontStyle.Italic else null,
        fontFamily = if (s.code) FontFamily.Monospace else null, background = if (s.code) codeBg else androidx.compose.ui.graphics.Color.Unspecified,
        textDecoration = if (s.strike) TextDecoration.LineThrough else null)) { append(s.text) }
      is NoteMarkdown.Span.Wiki -> if (links[s.target] != null) {
        withLink(LinkAnnotation.Clickable(s.target, TextLinkStyles(SpanStyle(color = linkColor))) { openWiki(s.target) }) { append(s.label) }
      } else {
        withStyle(SpanStyle(color = missing)) { append(s.label) }
      }
      is NoteMarkdown.Span.Url -> withLink(LinkAnnotation.Url(s.url, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(s.label) }
    }
  }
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
