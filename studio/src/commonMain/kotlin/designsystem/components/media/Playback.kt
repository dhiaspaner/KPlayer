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

internal fun timestamp(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    fun padded(n: Long) = n.toString().padStart(2, '0')
    val minutes = seconds / 60
    val prefix = if (minutes < 60) "$minutes" else "${minutes / 60}:${padded(minutes % 60)}"
    return "$prefix:${padded(seconds % 60)}"
}

@Immutable
data class StudioPlaybackTimelineStyle(val bar: StudioSeekBarStyle, val time: StudioTextStyle)
object StudioPlaybackTimelineDefaults {
    @Composable fun standardStyle() = StudioPlaybackTimelineStyle(StudioSeekBarDefaults.standardStyle(), StudioTextDefaults.monoStyle())
}

/** Positions are milliseconds. A missing or nonpositive duration has no seek range. */
@Composable
fun StudioPlaybackTimeline(positionMs: Long, durationMs: Long?, modifier: Modifier = Modifier, bufferedMs: Long? = null,
    live: Boolean = false, enabled: Boolean = true, showTimestamps: Boolean = true,
    onSeek: ((Long) -> Unit)? = null, onSeekStart: () -> Unit = {}, onSeekFinished: (Long) -> Unit = {},
    style: StudioPlaybackTimelineStyle = StudioPlaybackTimelineDefaults.standardStyle()) {
    val duration = durationMs?.takeIf { it > 0 }
    var scrub by remember(duration, enabled, onSeek == null) { mutableStateOf<Long?>(null) }
    val current = (scrub ?: positionMs).coerceIn(0, duration ?: Long.MAX_VALUE)
    Column(modifier.fillMaxWidth()) {
        if (live) StudioLiveIndicator()
        if (duration != null) {
            fun time(f: Float) = (duration * f.toDouble()).roundToLong().coerceIn(0, duration)
            StudioSeekBar((current.toDouble() / duration).toFloat(), { f ->
                val next = time(f)
                scrub = next
                onSeek?.invoke(next)
            }, "Playback position", modifier = Modifier.semantics {
                stateDescription = "${timestamp(current)} of ${timestamp(duration)}"
            }, enabled = enabled && onSeek != null, style = style.bar,
                keyboardStep = (1000.0 / duration).toFloat().coerceAtMost(1f),
                bufferedValue = bufferedMs?.let { (it.toDouble() / duration).toFloat() },
                onValueChangeStarted = { scrub = current; onSeekStart() },
                onValueChangeFinished = { f ->
                    scrub = null
                    if (enabled && onSeek != null) onSeekFinished(time(f))
                })
        } else if (!live) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
                StudioLoadingIndicator()
                StudioText("Duration unknown")
            }
        }
        if (showTimestamps) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StudioText((if (scrub != null) "Seek to " else "") + timestamp(current), style = style.time)
            duration?.let { StudioText(timestamp(it), style = style.time) }
        }
    }
}

enum class StudioControlLayout { Cinema, Broadcast, Classic }
@Immutable
data class StudioPlaybackControlsStyle(val layout: StudioControlLayout, val surface: StudioSurfaceStyle, val padding: Dp)
object StudioPlaybackControlsDefaults {
    @Composable fun classicStyle() = StudioPlaybackControlsStyle(StudioControlLayout.Classic, StudioSurfaceDefaults.standardStyle(), StudioTheme.spacing.md)
    @Composable fun cinemaStyle() = classicStyle().copy(layout = StudioControlLayout.Cinema, surface = StudioSurfaceDefaults.standardStyle().copy(fill = StudioTheme.colors.background))
    @Composable fun broadcastStyle() = classicStyle().copy(layout = StudioControlLayout.Broadcast, surface = StudioSurfaceDefaults.elevatedStyle())
}

@Composable
fun StudioPlaybackControls(transport: @Composable () -> Unit, modifier: Modifier = Modifier, timeline: (@Composable () -> Unit)? = null,
    status: (@Composable () -> Unit)? = null, additional: (@Composable () -> Unit)? = null,
    style: StudioPlaybackControlsStyle = StudioPlaybackControlsDefaults.classicStyle()) {
    StudioSurface(modifier.fillMaxWidth(), style.surface) {
        Column(Modifier.fillMaxWidth().padding(style.padding), verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm)) {
            status?.invoke()
            if (style.layout != StudioControlLayout.Cinema) timeline?.invoke()
            if (style.layout == StudioControlLayout.Broadcast) StudioDivider()
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm,
                if (style.layout == StudioControlLayout.Cinema) Alignment.CenterHorizontally else Alignment.Start),
                verticalArrangement = Arrangement.spacedBy(StudioTheme.spacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
                transport()
                additional?.invoke()
            }
            if (style.layout == StudioControlLayout.Cinema) timeline?.invoke()
        }
    }
}

@Immutable
data class StudioMiniPlayerStyle(val card: StudioMediaCardStyle, val progress: StudioProgressBarStyle)
object StudioMiniPlayerDefaults {
    @Composable fun compactStyle() = StudioMiniPlayerStyle(StudioMediaListItemDefaults.compactStyle().card, StudioProgressBarDefaults.standardStyle())
    @Composable fun expandedStyle() = compactStyle().copy(card = StudioMediaCardDefaults.landscapeStyle())
}

@Composable
fun StudioMiniPlayer(artwork: @Composable () -> Unit, title: @Composable () -> Unit, subtitle: @Composable () -> Unit,
    playing: Boolean, onPlayPause: () -> Unit, onExpand: () -> Unit, modifier: Modifier = Modifier,
    progress: Float? = null, onDismiss: (() -> Unit)? = null, expandLabel: String = "Expand",
    style: StudioMiniPlayerStyle = StudioMiniPlayerDefaults.compactStyle(), playEnabled: Boolean = true) {
    Column(modifier) {
        StudioMediaCard(artwork, title, metadata = {
            subtitle()
            StudioText("$expandLabel  ↗", style = StudioTextDefaults.monoStyle(), maxLines = 1)
        }, onClick = onExpand, style = style.card,
            modifier = Modifier.semantics { onClick(label = expandLabel, action = null) },
            trailing = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(StudioTheme.spacing.xs)) {
                    StudioPlayPauseButton(playing, onPlayPause, enabled = playEnabled)
                    onDismiss?.let { GlyphButton(MediaGlyph.Close, "Dismiss", it, Modifier, true, StudioIconButtonDefaults.standardStyle()) }
                }
            })
        progress?.let { StudioProgressBar(it, style = style.progress) }
    }
}
