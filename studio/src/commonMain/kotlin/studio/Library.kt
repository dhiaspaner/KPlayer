package studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import kplayer.core.state.MediaSource
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme

internal data class LibraryView(val collection: String = "Recently played", val query: String = "", val filter: String = "All",
    val alphabetical: Boolean = false, val grid: Boolean = true)

@Composable private fun Entry(value: String, onChange: (String) -> Unit, label: String) {
    var focused by remember { mutableStateOf(false) }
    val c = StudioTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
        StudioText(label, style = StudioTextDefaults.labelStyle())
        BasicTextField(value, onChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.background(c.surface, StudioTheme.shapes.small)
            .border(if (focused) StudioTheme.borders.focus else StudioTheme.borders.hairline,
                if (focused) c.primary else c.outline, StudioTheme.shapes.small).padding(StudioTheme.spacing.md)
            .semantics { contentDescription = label }, singleLine = true, textStyle = StudioTheme.typography.body.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.primary), decorationBox = { text ->
                Box { if (value.isEmpty()) Muted(if (label == "Media URL") "https://example.org/film.mp4" else "Title or creator"); text() }
            })
    }
}

internal val mediaExtensions = arrayOf("mp4", "m4v", "mov", "mp3", "m4a", "wav", "ogg", "webm")
internal fun pickedMedia(file: io.github.vinceglb.filekit.PlatformFile): Media {
    val audio = file.name.substringAfterLast('.').lowercase() in setOf("mp3", "m4a", "wav", "ogg")
    return importedMedia(file.name, pickedSource(file), audio, "Local file")
}

@Composable internal fun LibraryScreen(view: LibraryView, onChange: (LibraryView) -> Unit, history: List<Media>, saved: Set<Media>,
    local: List<Media>, urls: List<Media>, positions: Map<Media, Long>, onAdd: (Media, Boolean) -> Unit,
    onDetails: (Media) -> Unit, modifier: Modifier = Modifier) {
    var dialogOpen by remember { mutableStateOf(false) }
    val picker = rememberFilePickerLauncher(type = FileKitType.File(*mediaExtensions)) { file ->
        if (file != null) {
            val item = pickedMedia(file)
            onAdd(item, true)
            onChange(view.copy(collection = "Local media", query = "", filter = "All"))
        }
    }
    val source = when (view.collection) {
        "Continue watching" -> history.filter { !it.kind.audio && (positions[it] ?: 0) > 0 }
        "Saved media" -> saved.toList()
        "Local media" -> local
        "Custom URLs" -> urls
        else -> history
    }
    val matches = source.filter { item ->
        (item.title.contains(view.query.trim(), true) || item.maker.contains(view.query.trim(), true)) &&
            when (view.filter) { "Audio" -> item.kind.audio; "Video" -> !item.kind.audio; else -> true }
    }.let { if (view.alphabetical) it.sortedBy(Media::title) else it }
    PageColumn(modifier) {
        Title("Library", true)
        Choices(listOf("Recently played", "Continue watching", "Saved media", "Local media", "Custom URLs"), view.collection,
            { onChange(view.copy(collection = it)) })
        var filtersOpen by rememberSaveable { mutableStateOf(false) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 640.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val search: @Composable () -> Unit = { Entry(view.query, { onChange(view.copy(query = it)) }, "Search library") }
            val filters: @Composable () -> Unit = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs)) {
                    Choices(listOf("All", "Video", "Audio"), view.filter) { onChange(view.copy(filter = it)) }
                    Action(if (view.alphabetical) "Sort · A–Z" else "Sort · Collection order", { onChange(view.copy(alphabetical = !view.alphabetical)) })
                }
            }
            if (compact) Column(verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                search()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                    Action(if (filtersOpen) "Hide filters" else "Filter & sort", { filtersOpen = !filtersOpen })
                    Action(if (view.grid) "List view" else "Grid view", { onChange(view.copy(grid = !view.grid)) })
                }
                if (filtersOpen) filters()
            } else Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.md)) {
                Box(Modifier.weight(1f)) { search() }
                filters()
                Action(if (view.grid) "List view" else "Grid view", { onChange(view.copy(grid = !view.grid)) })
            }
        }
        Meta("${matches.size} ${if (matches.size == 1) "TITLE" else "TITLES"}   /   ${view.filter.uppercase()}")
        if (view.collection == "Local media") Action("Select local file", { picker.launch() }, true)
        if (view.collection == "Custom URLs") Action("Add media URL", { dialogOpen = true }, true)
        if (matches.isEmpty()) {
            Muted(if (source.isEmpty()) "Your ${view.collection.lowercase()} collection is empty." else "No titles match your filters.")
            if (source.isNotEmpty()) Action("Clear search and filters", { onChange(view.copy(query = "", filter = "All")) })
        } else if (view.grid) BoxWithConstraints {
            val gap = StudioTheme.spacing.md
            val columns = (maxWidth / 225.dp).toInt().coerceIn(1, 5)
            val width = (maxWidth - gap * (columns - 1)) / columns
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                matches.forEach { item -> CatalogTile(item, Modifier.width(width), onDetails, progress = positions[item]) }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { matches.forEach { item ->
            StudioMediaListItem({ Art(item) }, { StudioText(item.title) }, metadata = { Meta("${item.maker}  ·  ${item.length}") }, onClick = { onDetails(item) })
        } }
    }
    if (dialogOpen) UrlDialog({ dialogOpen = false }) { item ->
        onAdd(item, false)
        onChange(view.copy(collection = "Custom URLs", query = "", filter = "All"))
        dialogOpen = false
    }
}

private var importSequence = 0L
private fun importedMedia(title: String, source: MediaSource, audio: Boolean, origin: String): Media {
    val cover = if (audio) Catalog.river else Catalog.ridge
    return Media("import-${++importSequence}", title, if (audio) Kind.Podcast else Kind.Film, cover.art, origin,
        origin, sources = listOf(source), hls = source is MediaSource.Url && source.value.substringBefore('?').endsWith(".m3u8", true))
}

@Composable private fun UrlDialog(close: () -> Unit, add: (Media) -> Unit) {
    PreviewDialog(true, close) {
        var url by remember { mutableStateOf("") }
        var type by remember { mutableStateOf("Video") }
        val address = url.trim()
        val valid = Regex("https?://[^/\\s?#]+(?:[/?#][^\\s]*)?").matches(address)
        StudioSurface(Modifier.widthIn(max = 460.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Title("Custom media URL")
                Entry(url, { url = it }, "Media URL")
                Choices(listOf("Video", "Audio", "Live"), type, { type = it })
                if (url.isNotBlank() && !valid) Muted("Enter an HTTP or HTTPS address with a host.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Cancel", close)
                    Action("Add to library", {
                        val source = MediaSource.Url(address)
                        val item = importedMedia("Custom ${type.lowercase()}", source, type == "Audio", "Remote URL")
                        add(if (type == "Live") item.copy(kind = Kind.Live) else item)
                    }, true, valid)
                }
            }
        }
    }
}
