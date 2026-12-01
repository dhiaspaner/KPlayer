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

@Composable internal fun Art(item: Media, modifier: Modifier = Modifier.fillMaxSize()) =
    StudioArtwork(painterResource(item.art), null, modifier)

@Composable internal fun Title(text: String, display: Boolean = false) = StudioText(text,
    Modifier.semantics { heading() }, StudioTextDefaults.bodyStyle().copy(type =
        if (display) StudioTheme.typography.display else StudioTheme.typography.title))

@Composable internal fun Meta(text: String, accent: Boolean = false) = StudioText(text, style = StudioTextDefaults.monoStyle()
    .copy(color = if (accent) StudioTheme.colors.primaryHighlight else StudioTheme.colors.textSecondary))
@Composable internal fun Muted(text: String) = StudioText(text, style = StudioTextDefaults.bodyStyle().copy(color = StudioTheme.colors.textSecondary))

@Composable internal fun Action(label: String, onClick: () -> Unit, primary: Boolean = false, enabled: Boolean = true) {
    StudioButton(onClick, enabled = enabled, style = if (primary) StudioButtonDefaults.primaryStyle() else StudioButtonDefaults.secondaryStyle()) {
        StudioText(label, style = StudioTextDefaults.labelStyle())
    }
}

@Composable internal fun Choices(labels: List<String>, current: String, choose: (String) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { label ->
            StudioButton({ choose(label) }, selected = label == current,
                style = StudioButtonDefaults.ghostStyle().copy(horizontalPadding = StudioTheme.spacing.sm)) { StudioText(label, style = StudioTextDefaults.labelStyle()) }
        }
    }
}

internal val LocalShortPage = staticCompositionLocalOf { false }

@Composable internal fun PageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val short = maxHeight < 490.dp
        val inset = if (short || maxWidth < 580.dp) StudioTheme.spacing.md else StudioTheme.spacing.xl
        Column(Modifier.widthIn(max = 1420.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(inset),
            verticalArrangement = Arrangement.spacedBy(if (short) StudioTheme.spacing.sm else StudioTheme.spacing.lg)) {
            CompositionLocalProvider(LocalShortPage provides short) { content() }
        }
    }
}

@Composable internal fun CatalogTile(item: Media, modifier: Modifier, onDetails: (Media) -> Unit,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle(), progress: Long? = null) {
    StudioMediaCard({ Art(item) }, { StudioText(item.title, style = StudioTextDefaults.labelStyle()) }, modifier,
        metadata = { Meta(if (item.length == item.kind.label) item.kind.label else "${item.kind.label}   ·   ${item.length}") },
        progress = progress?.takeIf { item.duration > 0 }?.let { it.toFloat() / item.duration },
        onClick = { onDetails(item) }, style = style.copy(surface = style.surface.copy(fill = StudioTheme.colors.background,
            border = BorderStroke(StudioTheme.borders.hairline, Color.Transparent)), padding = StudioTheme.spacing.sm))
}

@Composable internal fun Shelf(title: String, media: List<Media>, onDetails: (Media) -> Unit,
    style: StudioMediaCardStyle = StudioMediaCardDefaults.landscapeStyle(), positions: Map<Media, Long> = emptyMap()) {
    StudioMediaSection({ Title(title) }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = StudioTheme.spacing.md
            val width = when {
                style.artworkRatio < 1f -> (maxWidth / 4).coerceIn(150.dp, 220.dp)
                style.artworkRatio == 1f -> (maxWidth / 3).coerceIn(156.dp, 240.dp)
                else -> ((maxWidth - gap * 2) / 3).coerceIn(218.dp, 430.dp)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
                items(media) { CatalogTile(it, Modifier.width(width), onDetails, style, positions[it]) }
            }
        }
    }
}

@Composable internal fun Feature(item: Media, eyebrow: String, playLabel: String, onPlay: () -> Unit, secondary: String, onSecondary: () -> Unit) {
    StudioFeaturedMedia({ Art(item) }, { Title(item.title, display = !LocalShortPage.current) }, { Muted(item.description) },
        metadata = { Meta(eyebrow, true) },
        primaryAction = { Action(playLabel, onPlay, true, enabled = !item.hls || supportsHls) }, secondaryAction = { Action(secondary, onSecondary) },
        style = StudioFeaturedMediaDefaults.cinematicStyle().copy(minimumHeight = if (LocalShortPage.current) 195.dp else 344.dp, contentWidth = 510.dp, compactArtworkRatio = 2.6f))
}

@Composable internal fun DiscoverScreen(catalog: List<Media>, watching: List<Media>, positions: Map<Media, Long>,
    onDetails: (Media) -> Unit, onPlay: (Media) -> Unit, modifier: Modifier = Modifier) {
    val feature = catalog.first()
    PageColumn(modifier) {
        Title("Discover")
        Feature(feature, "FEATURED VISUAL ESSAY   /   ${feature.length.uppercase()}", "Play film", { onPlay(feature) }, "View details", { onDetails(feature) })
        if (watching.isNotEmpty()) Shelf("Continue watching", watching, onDetails, positions = positions)
        Shelf("Short films & documentaries", catalog.filter { it.kind == Kind.Film || it.kind == Kind.Documentary }, onDetails, StudioMediaCardDefaults.posterStyle())
        if (catalog.any { it.kind == Kind.Live }) StudioMediaSection({ Title("Live now") }) {
            Column { catalog.filter { it.kind == Kind.Live }.forEach { item ->
                StudioMediaListItem({ Art(item) }, { StudioText(item.title) }, metadata = { Meta(item.maker) },
                    trailing = { StudioLiveIndicator() }, onClick = { onDetails(item) })
            } }
        }
        Shelf("Podcasts & spoken word", catalog.filter { it.kind == Kind.Podcast }, onDetails, StudioMediaCardDefaults.coverStyle())
        Shelf("Audiobooks", catalog.filter { it.kind == Kind.Book }, onDetails, StudioMediaCardDefaults.coverStyle())
    }
}

@Composable internal fun DetailsScreen(item: Media, saved: Boolean, position: Long, related: List<Media>,
    onPlay: (Int) -> Unit, onSave: () -> Unit, onDetails: (Media) -> Unit, back: () -> Unit, modifier: Modifier = Modifier, resumePart: Int = 0) {
    PageColumn(modifier) {
        Back(back)
        val play = when { item.kind == Kind.Live -> "Watch live"; position > 0 -> "Resume"; item.kind.audio -> "Listen"; else -> "Play film" }
        Feature(item, "${item.kind.label.uppercase()}   /   ${item.length.uppercase()}", play, { onPlay(resumePart) },
            if (saved) "Remove from saved" else "Save to library", onSave)
        Meta("${if (item.kind.audio) "VOICE" else "BY"}   /   ${item.maker}")
        if (item.parts.isNotEmpty()) StudioMediaSection({ Title(if (item.kind == Kind.Book) "Chapters" else "Episodes") }) {
            Column(verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) { item.parts.forEachIndexed { index, part ->
                StudioMediaListItem({ Art(item) }, { StudioText(part) }, metadata = { Meta("Part ${index + 1}") },
                    trailing = { StudioPlayPauseButton(false, { onPlay(index) }) }, onClick = { onPlay(index) })
            } }
        }
        Shelf("You may also like", related, onDetails)
        if (item.hls && !supportsHls) Muted("This platform does not support native HLS in Studio.")
    }
}

@Composable internal fun Back(onClick: () -> Unit) {
    StudioButton(onClick, style = StudioButtonDefaults.ghostStyle()) { StudioText("‹  Back") }
}
