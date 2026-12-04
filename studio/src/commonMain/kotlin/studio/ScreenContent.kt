package studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme
import org.jetbrains.compose.resources.painterResource

@Composable internal fun Art(
    item: Media,
    modifier: Modifier = Modifier.fillMaxSize(),
) =
    StudioArtwork(painter = painterResource(resource = item.art), contentDescription = null, modifier = modifier)

@Composable internal fun Title(
    text: String,
    display: Boolean = false,
) = StudioText(text = text,
    modifier = Modifier.semantics { heading() }, style = StudioTextDefaults.bodyStyle().copy(type =
        if (display) StudioTheme.typography.display else StudioTheme.typography.title))

@Composable internal fun Meta(
    text: String,
    accent: Boolean = false,
) = StudioText(text = text, style = StudioTextDefaults.monoStyle()
    .copy(color = if (accent) StudioTheme.colors.primaryHighlight else StudioTheme.colors.textSecondary))
@Composable internal fun Muted(
    text: String,
) = StudioText(text = text, style = StudioTextDefaults.bodyStyle().copy(color = StudioTheme.colors.textSecondary))

@Composable internal fun Action(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    StudioButton(onClick = onClick, enabled = enabled, style = if (primary) StudioButtonDefaults.primaryStyle() else StudioButtonDefaults.secondaryStyle()) {
        StudioText(text = label, style = StudioTextDefaults.labelStyle())
    }
}

@Composable internal fun Choices(
    labels: List<String>,
    current: String,
    choose: (String) -> Unit,
) {
    FlowRow(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(space = 4.dp), verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
        labels.forEach { label ->
            StudioButton(onClick = { choose(label) }, selected = label == current,
                style = StudioButtonDefaults.ghostStyle().copy(horizontalPadding = StudioTheme.spacing.sm)) { StudioText(text = label, style = StudioTextDefaults.labelStyle()) }
        }
    }
}

internal val LocalShortPage = staticCompositionLocalOf { false }

@Composable internal fun PageColumn(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val short = maxHeight < 490.dp
        val inset = if (short || maxWidth < 580.dp) StudioTheme.spacing.md else StudioTheme.spacing.xl
        Column(modifier = Modifier.widthIn(max = 1420.dp).fillMaxWidth().verticalScroll(state = rememberScrollState()).padding(all = inset),
            verticalArrangement = Arrangement.spacedBy(space = if (short) StudioTheme.spacing.sm else StudioTheme.spacing.lg)) {
            CompositionLocalProvider(value = LocalShortPage provides short) { content() }
        }
    }
}

@Composable internal fun CatalogTile(
    item: Media,
    modifier: Modifier,
    onDetails: (Media) -> Unit,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle(),
    progress: Long? = null,
) {
    StudioMediaCard(artwork = { Art(item = item) }, title = { StudioText(text = item.title, style = StudioTextDefaults.labelStyle()) }, modifier = modifier,
        metadata = { Meta(text = if (item.length == item.kind.label) item.kind.label else "${item.kind.label}   ·   ${item.length}") },
        progress = progress?.takeIf { item.duration > 0 }?.let { it.toFloat() / item.duration },
        onClick = { onDetails(item) }, style = style.copy(surface = style.surface.copy(fill = StudioTheme.colors.background,
            border = BorderStroke(width = StudioTheme.borders.hairline, color = Color.Transparent)), padding = StudioTheme.spacing.sm))
}

@Composable internal fun Shelf(
    title: String,
    media: List<Media>,
    onDetails: (Media) -> Unit,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle(),
    positions: Map<Media, Long> = emptyMap(),
) {
    StudioMediaSection(header = { Title(text = title) }) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gap = StudioTheme.spacing.md
            val width = when {
                style.artworkRatio < 1f -> (maxWidth / 4).coerceIn(minimumValue = 150.dp, maximumValue = 220.dp)
                style.artworkRatio == 1f -> (maxWidth / 3).coerceIn(minimumValue = 156.dp, maximumValue = 240.dp)
                else -> ((maxWidth - gap * 2) / 3).coerceIn(minimumValue = 218.dp, maximumValue = 430.dp)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(space = gap)) {
                items(items = media) { CatalogTile(item = it, modifier = Modifier.width(width = width), onDetails = onDetails, style = style, progress = positions[it]) }
            }
        }
    }
}

@Composable internal fun Feature(
    item: Media,
    eyebrow: String,
    playLabel: String,
    onPlay: () -> Unit,
    secondary: String,
    onSecondary: () -> Unit,
) {
    StudioFeaturedMedia(artwork = { Art(item = item) }, title = { Title(text = item.title, display = !LocalShortPage.current) }, description = { Muted(text = item.description) },
        metadata = { Meta(text = eyebrow, accent = true) },
        primaryAction = { Action(label = playLabel, onClick = onPlay, primary = true, enabled = !item.hls || supportsHls) }, secondaryAction = { Action(label = secondary, onClick = onSecondary) },
        style = StudioFeaturedMediaDefaults.cinematicStyle().copy(minimumHeight = if (LocalShortPage.current) 195.dp else 344.dp, contentWidth = 510.dp, compactArtworkRatio = 2.6f))
}

@Composable internal fun DiscoverScreen(
    catalog: List<Media>,
    watching: List<Media>,
    positions: Map<Media, Long>,
    onDetails: (Media) -> Unit,
    onPlay: (Media) -> Unit,
    modifier: Modifier = Modifier,
) {
    val feature = catalog.first()
    PageColumn(modifier = modifier) {
        Title(text = "Discover")
        Feature(item = feature, eyebrow = "FEATURED VISUAL ESSAY   /   ${feature.length.uppercase()}", playLabel = "Play film", onPlay = { onPlay(feature) }, secondary = "View details", onSecondary = { onDetails(feature) })
        if (watching.isNotEmpty()) Shelf(title = "Continue watching", media = watching, onDetails = onDetails, positions = positions)
        Shelf(title = "Short films & documentaries", media = catalog.filter { it.kind == Kind.Film || it.kind == Kind.Documentary }, onDetails = onDetails, style = StudioMediaCardDefaults.posterStyle())
        if (catalog.any { it.kind == Kind.Live }) StudioMediaSection(header = { Title(text = "Live now") }) {
            Column { catalog.filter { it.kind == Kind.Live }.forEach { item ->
                StudioMediaListItem(artwork = { Art(item = item) }, title = { StudioText(text = item.title) }, metadata = { Meta(text = item.maker) },
                    trailing = { StudioLiveIndicator() }, onClick = { onDetails(item) })
            } }
        }
        Shelf(title = "Podcasts & spoken word", media = catalog.filter { it.kind == Kind.Podcast }, onDetails = onDetails, style = StudioMediaCardDefaults.coverStyle())
        Shelf(title = "Audiobooks", media = catalog.filter { it.kind == Kind.Book }, onDetails = onDetails, style = StudioMediaCardDefaults.coverStyle())
    }
}

@Composable internal fun DetailsScreen(
    item: Media,
    saved: Boolean,
    position: Long,
    related: List<Media>,
    onPlay: (Int) -> Unit,
    onSave: () -> Unit,
    onDetails: (Media) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    resumePart: Int = 0,
) {
    PageColumn(modifier = modifier) {
        Back(onClick = back)
        val play = when { item.kind == Kind.Live -> "Watch live"; position > 0 -> "Resume"; item.kind.audio -> "Listen"; else -> "Play film" }
        Feature(item = item, eyebrow = "${item.kind.label.uppercase()}   /   ${item.length.uppercase()}", playLabel = play, onPlay = { onPlay(resumePart) },
            secondary = if (saved) "Remove from saved" else "Save to library", onSecondary = onSave)
        Meta(text = "${if (item.kind.audio) "VOICE" else "BY"}   /   ${item.maker}")
        if (item.parts.isNotEmpty()) StudioMediaSection(header = { Title(text = if (item.kind == Kind.Book) "Chapters" else "Episodes") }) {
            Column(verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) { item.parts.forEachIndexed { index, part ->
                StudioMediaListItem(artwork = { Art(item = item) }, title = { StudioText(text = part) }, metadata = { Meta(text = "Part ${index + 1}") },
                    trailing = { StudioPlayPauseButton(playing = false, onClick = { onPlay(index) }) }, onClick = { onPlay(index) })
            } }
        }
        Shelf(title = "You may also like", media = related, onDetails = onDetails)
        if (item.hls && !supportsHls) Muted(text = "This platform does not support native HLS in Studio.")
    }
}

@Composable internal fun Back(
    onClick: () -> Unit,
) {
    StudioButton(onClick = onClick, style = StudioButtonDefaults.ghostStyle()) { StudioText(text = "‹  Back") }
}
