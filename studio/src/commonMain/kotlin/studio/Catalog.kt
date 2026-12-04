package studio

import designsystem.components.media.*
import designsystem.gallery.resources.*
import kplayer.core.state.MediaSource
import kplayer.interruption.*
import org.jetbrains.compose.resources.DrawableResource

internal enum class Kind(
    val label: String,
) {
    Film(label = "Short film"), Documentary(label = "Visual essay"), Live(label = "Live"), Podcast(label = "Spoken word"), Book(label = "Audiobook");
    val audio get() = this == Podcast || this == Book
}

internal data class Media(
    val id: String,
    val title: String,
    val kind: Kind,
    val art: DrawableResource,
    val maker: String,
    val description: String,
    val duration: Long = 0,
    val parts: List<String> = emptyList(),
    val sources: List<MediaSource> = emptyList(),
    val bundled: String? = null,
    val hls: Boolean = false,
) {
    val length get() = when {
        kind == Kind.Live -> "Live feed"
        duration > 0 -> timestamp(ms = duration)
        else -> kind.label
    }
    fun sourceLabel(
        part: Int,
    ): String = when (val source = sources.getOrNull(index = part)) {
        is MediaSource.Url -> if (source.value.startsWith(prefix = "blob:")) "Browser file" else
            source.value.substringAfter(delimiter = "://").substringBefore(delimiter = '/').substringBefore(delimiter = '?').substringBefore(delimiter = '#').substringAfterLast(delimiter = '@')
        is MediaSource.AndroidUriString -> "Android content URI"
        is MediaSource.FilePath -> "Local file"
        is MediaSource.Custom -> "Platform source"
        null -> "Bundled media"
    }
}

internal enum class Mode { Loading, Ready, Playing, Paused, Buffering, Failure, Completed, Stopped, Released }
internal data class Capabilities(
    val seek: Boolean = false,
    val speed: Boolean = false,
    val volume: Boolean = false,
    val fullscreen: Boolean = true,
    val transport: Boolean = false,
)
internal sealed interface PlayerAction {
    data object Toggle : PlayerAction
    data class Seek(
        val ms: Long,
    ) : PlayerAction
    data class SetSpeed(
        val rate: Float,
    ) : PlayerAction
    data class SetVolume(
        val level: Float,
    ) : PlayerAction
    data class SelectPart(
        val index: Int,
    ) : PlayerAction
}
internal data class Session(
    val media: Media,
    val id: Long,
    val part: Int = 0,
    val mode: Mode = Mode.Loading,
    val position: Long = 0,
    val duration: Long = 0,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val capabilities: Capabilities = Capabilities(),
    val failureDetail: String? = null,
    val bufferedMs: Long? = null,
) {
    val live get() = media.kind == Kind.Live
    val playing get() = mode == Mode.Playing
    val canSeek get() = capabilities.seek
    val canToggle get() = capabilities.transport
}
internal data class Preferences(
    val layout: StudioControlLayout = StudioControlLayout.Cinema,
    val speed: Float = 1f,
    val policy: String = "StrictManualResume",
    val showEvents: Boolean = true,
    val reduceMotion: Boolean = false,
)
internal data class DiagnosticEvent(
    val id: String,
    val time: String,
    val name: String,
    val severity: StudioSeverity,
    val details: String,
)

internal object Catalog {
    val ridge = Media(id = "ridgeline", title = "Above the cloud line", kind = Kind.Documentary, art = Res.drawable.ridgeline, maker = "KPlayer Studio",
        description = "A silent moving study of an alpine ridge, composed from the Studio artwork.", duration = 12000, bundled = "ridgeline.mp4")
    val river = Media(id = "river-excerpt", title = "The river bank", kind = Kind.Podcast, art = Res.drawable.voices, maker = "Mark F. Smith · LibriVox",
        description = "An excerpt from Kenneth Grahame’s The Wind in the Willows, read by Mark F. Smith.", duration = 35000, bundled = "river-bank.mp3")
    val book = Media(id = "wind-willows", title = "The Wind in the Willows", kind = Kind.Book, art = Res.drawable.redwood, maker = "Mark F. Smith · LibriVox",
        description = "The first two chapters of Kenneth Grahame’s riverside adventure.", parts = listOf("The River Bank", "The Open Road"),
        sources = listOf("01", "02").map { MediaSource.Url(value = "https://archive.org/download/wind_in_the_willows_solo/wind_willows_${it}_grahame_64kb.mp3") })
    val trailer = Media(id = "bunny-trailer", title = "Big Buck Bunny", kind = Kind.Film, art = Res.drawable.bunny_trailer, maker = "Blender Foundation",
        description = "The official trailer for the open animated short. © Blender Foundation, shared under CC BY 3.0.",
        sources = listOf(element = MediaSource.Url(value = "https://media.w3.org/2010/05/bunny/trailer.mp4")))
    val adaptive = Media(id = "bip-bop", title = "Bip Bop", kind = Kind.Film, art = Res.drawable.observatory, maker = "Apple Developer",
        description = "Apple’s adaptive streaming reference, with a timed picture and audio track.",
        sources = listOf(element = MediaSource.Url(value = "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8")), hls = true)
    val live = Media(id = "reference-live", title = "Live reference channel", kind = Kind.Live, art = Res.drawable.beacon, maker = "Unified Streaming",
        description = "A live HLS reference feed published for streaming demonstrations.",
        sources = listOf(element = MediaSource.Url(value = "https://demo.unified-streaming.com/k8s/live/stable/scte35.isml/.m3u8")), hls = true)
    val items = listOf(ridge, river, book, trailer, adaptive, live)
    val policies = mapOf("StrictManualResume" to InterruptionConfig.StrictManualResume, "AutoResuming" to InterruptionConfig.AutoPlay,
        "PauseAndRestore" to InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndRestore),
        "PauseAndStayPaused" to InterruptionConfig(backgroundPolicy = BackgroundPolicy.PauseAndStayPaused),
        "KeepState" to InterruptionConfig(backgroundPolicy = BackgroundPolicy.KeepState))
    val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 2f)
}
