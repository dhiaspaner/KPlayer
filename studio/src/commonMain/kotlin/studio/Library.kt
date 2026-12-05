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

internal data class LibraryView(
    val collection: String = "Recently played",
    val query: String = "",
    val filter: String = "All",
    val alphabetical: Boolean = false,
    val grid: Boolean = true,
)

@Composable
private fun Entry(
    value: String,
    onChange: (String) -> Unit,
    label: String,
) {
    var focused by remember { mutableStateOf(value = false) }
    val c = StudioTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
        StudioText(text = label, style = StudioTextDefaults.labelStyle())
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .background(color = c.surface, shape = StudioTheme.shapes.small)
                .border(
                    width = if (focused) StudioTheme.borders.focus else StudioTheme.borders.hairline,
                    color = if (focused) c.primary else c.outline, shape = StudioTheme.shapes.small
                ).padding(all = StudioTheme.spacing.md)
                .semantics { contentDescription = label },
            singleLine = true,
            textStyle = StudioTheme.typography.body.copy(color = c.textPrimary),
            cursorBrush = SolidColor(value = c.primary),
            decorationBox = { text ->
                Box { if (value.isEmpty()) Muted(text = if (label == "Media URL") "https://example.org/film.mp4" else "Title or creator"); text() }
            })
    }
}

internal val mediaExtensions = arrayOf("mp4", "m4v", "mov", "mp3", "m4a", "wav", "ogg", "webm")
internal fun pickedMedia(
    file: io.github.vinceglb.filekit.PlatformFile,
): Media {
    val audio = file.name.substringAfterLast(delimiter = '.').lowercase() in setOf("mp3", "m4a", "wav", "ogg")
    return importedMedia(title = file.name, source = pickedSource(file = file), audio = audio, origin = "Local file")
}

@Composable
internal fun LibraryScreen(
    view: LibraryView,
    onChange: (LibraryView) -> Unit,
    history: List<Media>,
    saved: Set<Media>,
    local: List<Media>,
    urls: List<Media>,
    positions: Map<Media, Long>,
    onAdd: (Media, Boolean) -> Unit,
    onDetails: (Media) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialogOpen by remember { mutableStateOf(value = false) }
    val picker = rememberFilePickerLauncher(type = FileKitType.File(*mediaExtensions)) { file ->
        if (file != null) {
            val item = pickedMedia(file = file)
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
        (item.title.contains(
            other = view.query.trim(),
            ignoreCase = true
        ) || item.maker.contains(other = view.query.trim(), ignoreCase = true)) &&
                when (view.filter) {
                    "Audio" -> item.kind.audio; "Video" -> !item.kind.audio; else -> true
                }
    }.let { if (view.alphabetical) it.sortedBy(selector = Media::title) else it }
    PageColumn(modifier = modifier) {
        Title(text = "Library", display = true)
        Choices(
            labels = listOf("Recently played", "Continue watching", "Saved media", "Local media", "Custom URLs"),
            current = view.collection,
            choose = { onChange(view.copy(collection = it)) })
        var filtersOpen by rememberSaveable { mutableStateOf(value = false) }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compact = maxWidth < 640.dp * LocalDensity.current.fontScale.coerceAtLeast(minimumValue = 1f)
            val search: @Composable () -> Unit =
                { Entry(value = view.query, onChange = { onChange(view.copy(query = it)) }, label = "Search library") }
            val filters: @Composable () -> Unit = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs)
                ) {
                    Choices(
                        labels = listOf("All", "Video", "Audio"),
                        current = view.filter
                    ) { onChange(view.copy(filter = it)) }
                    Action(
                        label = if (view.alphabetical) "Sort · A–Z" else "Sort · Collection order",
                        onClick = { onChange(view.copy(alphabetical = !view.alphabetical)) })
                }
            }
            if (compact) Column(verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                search()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                    Action(
                        label = if (filtersOpen) "Hide filters" else "Filter & sort",
                        onClick = { filtersOpen = !filtersOpen })
                    Action(
                        label = if (view.grid) "List view" else "Grid view",
                        onClick = { onChange(view.copy(grid = !view.grid)) })
                }
                if (filtersOpen) filters()
            } else Row(
                verticalAlignment = androidx.compose.ui.Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.md)
            ) {
                Box(modifier = Modifier.weight(weight = 1f)) { search() }
                filters()
                Action(
                    label = if (view.grid) "List view" else "Grid view",
                    onClick = { onChange(view.copy(grid = !view.grid)) })
            }
        }
        Meta(text = "${matches.size} ${if (matches.size == 1) "TITLE" else "TITLES"}   /   ${view.filter.uppercase()}")
        if (view.collection == "Local media") Action(
            label = "Select local file",
            onClick = { picker.launch() },
            primary = true
        )
        if (view.collection == "Custom URLs") Action(
            label = "Add media URL",
            onClick = { dialogOpen = true },
            primary = true
        )
        if (matches.isEmpty()) {
            Muted(text = if (source.isEmpty()) "Your ${view.collection.lowercase()} collection is empty." else "No titles match your filters.")
            if (source.isNotEmpty()) Action(
                label = "Clear search and filters",
                onClick = { onChange(view.copy(query = "", filter = "All")) })
        } else if (view.grid) BoxWithConstraints {
            val gap = StudioTheme.spacing.md
            val columns = (maxWidth / 225.dp).toInt().coerceIn(minimumValue = 1, maximumValue = 5)
            val width = (maxWidth - gap * (columns - 1)) / columns
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(space = gap),
                verticalArrangement = Arrangement.spacedBy(space = gap)
            ) {
                matches.forEach { item ->
                    CatalogTile(
                        item = item,
                        modifier = Modifier.width(width = width),
                        onDetails = onDetails,
                        progress = positions[item]
                    )
                }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            matches.forEach { item ->
                StudioMediaListItem(
                    artwork = { Art(item = item) },
                    title = { StudioText(text = item.title) },
                    metadata = { Meta(text = "${item.maker}  ·  ${item.length}") },
                    onClick = { onDetails(item) })
            }
        }
    }
    if (dialogOpen)
        UrlDialog(close = { dialogOpen = false }) { item ->
            onAdd(item, false)
            onChange(view.copy(collection = "Custom URLs", query = "", filter = "All"))
            dialogOpen = false
        }
}

private var importSequence = 0L
private fun importedMedia(
    title: String,
    source: MediaSource,
    audio: Boolean,
    origin: String,
): Media {
    val cover = if (audio) Catalog.river else Catalog.ridge
    return Media(
        id = "import-${++importSequence}",
        title = title,
        kind = if (audio) Kind.Podcast else Kind.Film,
        art = cover.art,
        maker = origin,
        description = origin,
        sources = listOf(element = source),
        hls = source is MediaSource.Url && source.value.substringBefore(delimiter = '?')
            .endsWith(suffix = ".m3u8", ignoreCase = true)
    )
}

@Composable
private fun UrlDialog(
    close: () -> Unit,
    add: (Media) -> Unit,
) {
    PreviewDialog(visible = true, dismiss = close) {
        var url by remember { mutableStateOf(value = "") }
        var type by remember { mutableStateOf(value = "Video") }
        val address = url.trim()
        val valid = Regex(pattern = "https?://[^/\\s?#]+(?:[/?#][^\\s]*)?").matches(input = address)
        StudioSurface(modifier = Modifier.widthIn(max = 460.dp)) {
            Column(
                modifier = Modifier.verticalScroll(state = rememberScrollState()).padding(all = 24.dp),
                verticalArrangement = Arrangement.spacedBy(space = 16.dp)
            ) {
                Title(text = "Custom media URL")
                Entry(value = url, onChange = { url = it }, label = "Media URL")
                Choices(labels = listOf("Video", "Audio", "Live"), current = type, choose = { type = it })
                if (url.isNotBlank() && !valid) Muted(text = "Enter an HTTP or HTTPS address with a host.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                    Action(label = "Cancel", onClick = close)
                    Action(label = "Add to library", onClick = {
                        val source = MediaSource.Url(value = address)
                        val item = importedMedia(
                            title = "Custom ${type.lowercase()}",
                            source = source,
                            audio = type == "Audio",
                            origin = "Remote URL"
                        )
                        add(if (type == "Live") item.copy(kind = Kind.Live) else item)
                    }, primary = true, enabled = valid)
                }
            }
        }
    }
}
