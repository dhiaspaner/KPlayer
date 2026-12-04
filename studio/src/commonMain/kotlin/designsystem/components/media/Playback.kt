package designsystem.components.media

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import designsystem.components.*
import designsystem.theme.StudioTheme
import kotlin.math.roundToLong

internal fun timestamp(
    ms: Long,
): String {
    val seconds = ms.coerceAtLeast(minimumValue = 0) / 1000
    fun padded(
        n: Long,
    ) = n.toString().padStart(length = 2, padChar = '0')
    val minutes = seconds / 60
    val prefix = if (minutes < 60) "$minutes" else "${minutes / 60}:${padded(n = minutes % 60)}"
    return "$prefix:${padded(n = seconds % 60)}"
}

@Immutable
data class StudioPlaybackTimelineStyle(
    val bar: StudioSeekBarStyle,
    val time: StudioTextStyle,
)
object StudioPlaybackTimelineDefaults {
    @Composable fun standardStyle() = StudioPlaybackTimelineStyle(bar = StudioSeekBarDefaults.standardStyle(), time = StudioTextDefaults.monoStyle())
}

/** Positions are milliseconds. A missing or nonpositive duration has no seek range. */
@Composable
fun StudioPlaybackTimeline(
    positionMs: Long,
    durationMs: Long?,
    modifier: Modifier = Modifier,
    bufferedMs: Long? = null,
    live: Boolean = false,
    enabled: Boolean = true,
    showTimestamps: Boolean = true,
    onSeek: ((Long) -> Unit)? = null,
    onSeekStart: () -> Unit = {},
    onSeekFinished: (Long) -> Unit = {},
    style: StudioPlaybackTimelineStyle = StudioPlaybackTimelineDefaults.standardStyle(),
) {
    val duration = durationMs?.takeIf { it > 0 }
    var scrub by remember(key1 = duration, key2 = enabled, key3 = onSeek == null) { mutableStateOf<Long?>(value = null) }
    val current = (scrub ?: positionMs).coerceIn(minimumValue = 0, maximumValue = duration ?: Long.MAX_VALUE)
    Column(modifier = modifier.fillMaxWidth()) {
        if (live) StudioLiveIndicator()
        if (duration != null) {
            fun time(
                f: Float,
            ) = (duration * f.toDouble()).roundToLong().coerceIn(minimumValue = 0, maximumValue = duration)
            StudioSeekBar(value = (current.toDouble() / duration).toFloat(), onValueChange = { f ->
                val next = time(f = f)
                scrub = next
                onSeek?.invoke(next)
            }, description = "Playback position", modifier = Modifier.semantics {
                stateDescription = "${timestamp(ms = current)} of ${timestamp(ms = duration)}"
            }, enabled = enabled && onSeek != null, style = style.bar,
                keyboardStep = (1000.0 / duration).toFloat().coerceAtMost(maximumValue = 1f),
                bufferedValue = bufferedMs?.let { (it.toDouble() / duration).toFloat() },
                onValueChangeStarted = { scrub = current; onSeekStart() },
                onValueChangeFinished = { f ->
                    scrub = null
                    if (enabled && onSeek != null) onSeekFinished(time(f = f))
                })
        } else if (!live) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
                StudioLoadingIndicator()
                StudioText(text = "Duration unknown")
            }
        }
        if (showTimestamps) Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StudioText(text = (if (scrub != null) "Seek to " else "") + timestamp(ms = current), style = style.time)
            duration?.let { StudioText(text = timestamp(ms = it), style = style.time) }
        }
    }
}

enum class StudioControlLayout { Cinema, Broadcast, Classic }
@Immutable
data class StudioPlaybackControlsStyle(
    val layout: StudioControlLayout,
    val surface: StudioSurfaceStyle,
    val padding: Dp,
)
object StudioPlaybackControlsDefaults {
    @Composable fun classicStyle() = StudioPlaybackControlsStyle(layout = StudioControlLayout.Classic, surface = StudioSurfaceDefaults.standardStyle(), padding = StudioTheme.spacing.md)
    @Composable fun cinemaStyle() = classicStyle().copy(layout = StudioControlLayout.Cinema, surface = StudioSurfaceDefaults.standardStyle().copy(fill = StudioTheme.colors.background))
    @Composable fun broadcastStyle() = classicStyle().copy(layout = StudioControlLayout.Broadcast, surface = StudioSurfaceDefaults.elevatedStyle())
}

@Composable
fun StudioPlaybackControls(
    transport: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    timeline: (@Composable () -> Unit)? = null,
    status: (@Composable () -> Unit)? = null,
    additional: (@Composable () -> Unit)? = null,
    style: StudioPlaybackControlsStyle = StudioPlaybackControlsDefaults.classicStyle(),
) {
    StudioSurface(modifier = modifier.fillMaxWidth(), style = style.surface) {
        Column(modifier = Modifier.fillMaxWidth().padding(all = style.padding), verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm)) {
            status?.invoke()
            if (style.layout != StudioControlLayout.Cinema) timeline?.invoke()
            if (style.layout == StudioControlLayout.Broadcast) StudioDivider()
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm,
                alignment = if (style.layout == StudioControlLayout.Cinema) Alignment.CenterHorizontally else Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
                transport()
                additional?.invoke()
            }
            if (style.layout == StudioControlLayout.Cinema) timeline?.invoke()
        }
    }
}

@Immutable
data class StudioMiniPlayerStyle(
    val card: StudioMediaCardStyle,
    val progress: StudioProgressBarStyle,
)
object StudioMiniPlayerDefaults {
    @Composable fun compactStyle() = StudioMiniPlayerStyle(card = StudioMediaListItemDefaults.compactStyle().card, progress = StudioProgressBarDefaults.standardStyle())
    @Composable fun expandedStyle() = compactStyle().copy(card = StudioMediaCardDefaults.landscapeStyle())
}

@Composable
fun StudioMiniPlayer(
    artwork: @Composable () -> Unit,
    title: @Composable () -> Unit,
    subtitle: @Composable () -> Unit,
    playing: Boolean,
    onPlayPause: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    onDismiss: (() -> Unit)? = null,
    expandLabel: String = "Expand",
    style: StudioMiniPlayerStyle = StudioMiniPlayerDefaults.compactStyle(),
    playEnabled: Boolean = true,
) {
    Column(modifier = modifier) {
        StudioMediaCard(artwork = artwork, title = title, metadata = {
            subtitle()
            StudioText(text = "$expandLabel  ↗", style = StudioTextDefaults.monoStyle(), maxLines = 1)
        }, onClick = onExpand, style = style.card,
            modifier = Modifier.semantics { onClick(label = expandLabel, action = null) },
            trailing = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(space = StudioTheme.spacing.xs)) {
                    StudioPlayPauseButton(playing = playing, onClick = onPlayPause, enabled = playEnabled)
                    onDismiss?.let { GlyphButton(glyph = MediaGlyph.Close, label = "Dismiss", onClick = it, modifier = Modifier, enabled = true, style = StudioIconButtonDefaults.standardStyle()) }
                }
            })
        progress?.let { StudioProgressBar(value = it, style = style.progress) }
    }
}
