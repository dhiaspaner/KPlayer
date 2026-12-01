package studio

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import designsystem.components.*
import designsystem.components.media.*
import designsystem.theme.StudioTheme
import designsystem.theme.StudioTokens
import designsystem.tokens.StudioMotion

internal enum class Destination(val glyph: String) {
    Discover("M12 2 A10 10 0 1 1 11.99 2 Z M16 8 L13.5 13.5 L8 16 L10.5 10.5 Z"),
    Library("M3 4 H7 V20 H3 Z M10 4 H13 V20 H10 Z M16 5 L19 4 L23 19 L20 20 Z"),
    Playground("M8 6 L2 12 L8 18 M16 6 L22 12 L16 18 M14 3 L10 21"),
    Settings("M3 6 H10 M15 6 H21 M3 12 H5 M10 12 H21 M3 18 H13 M18 18 H21 M10 3 H15 V9 H10 Z M5 9 H10 V15 H5 Z M13 15 H18 V21 H13 Z")
}
internal data class Location(val destination: Destination = Destination.Discover, val details: Media? = null, val player: Boolean = false)

@Composable fun StudioApplication(playback: StudioPlayback, onFullscreen: (Boolean) -> Unit = {}, onPip: (() -> Unit)? = null, hostFullscreen: Boolean? = null, inPip: Boolean = false) {
    StudioContent(playback, onFullscreen = onFullscreen, onPip = onPip, hostFullscreen = hostFullscreen, inPip = inPip)
}

@Composable internal fun StudioContent(playback: StudioPlayback, initialView: StudioView = StudioView.App,
    initial: Location = Location(), onFullscreen: (Boolean) -> Unit = {}, onPip: (() -> Unit)? = null, hostFullscreen: Boolean? = null, inPip: Boolean = false) {
    val prefs by playback.library.preferences.collectAsStateWithLifecycle()
    val motion = if (prefs.reduceMotion) StudioMotion(feedbackMillis = 0, transitionMillis = 0, animateIndicators = false) else StudioMotion()
    StudioTheme(StudioTokens(motion = motion)) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalArtworkTransition provides if (prefs.reduceMotion) null else this) {
                StudioShell(playback, initialView, initial, prefs, onFullscreen, onPip, hostFullscreen, inPip)
            }
        }
    }
}

@Composable private fun StudioShell(playback: StudioPlayback, initialView: StudioView, initial: Location,
    prefs: Preferences, onFullscreen: (Boolean) -> Unit, onPip: (() -> Unit)?, hostFullscreen: Boolean?, inPip: Boolean) {
    var stack by remember { mutableStateOf(listOf(initial)) }
    val page = stack.last()
    val routes = rememberSaveableStateHolder()
    val current by playback.active.collectAsStateWithLifecycle()
    val archivedDemo by playback.lastDemo.collectAsStateWithLifecycle()
    val session = current
    val inspected = if (!page.player && page.destination == Destination.Playground) current?.takeIf { it.demo } ?: archivedDemo else current
    val library = playback.library
    val history by library.history.collectAsStateWithLifecycle()
    val saved by library.saved.collectAsStateWithLifecycle()
    val positions by library.positions.collectAsStateWithLifecycle()
    var local by remember { mutableStateOf(emptyList<Media>()) }
    var urls by remember { mutableStateOf(emptyList<Media>()) }
    var filters by remember { mutableStateOf(LibraryView()) }
    var inspecting by remember { mutableStateOf(false) }
    var inspector by remember(inspected) { mutableStateOf(InspectorView()) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(hostFullscreen) { if (hostFullscreen == false) full = false }
    val clipboard = LocalClipboardManager.current
    fun fullscreen(value: Boolean) { full = value; onFullscreen(value) }
    fun back() {
        when {
            inspecting -> inspecting = false
            full -> fullscreen(false)
            stack.size > 1 -> stack = stack.dropLast(1)
        }
    }
    StudioBackHandler(inspecting || full || stack.size > 1, ::back)
    fun navigate(dest: Destination) {
        if (full) fullscreen(false)
        inspecting = false
        stack = listOf(Location(dest))
    }
    fun details(item: Media) { stack = stack + Location(page.destination, details = item) }
    fun play(item: Media, part: Int) {
        playback.load(item, part)
        inspecting = false
        stack = stack + Location(page.destination, player = true)
    }
    val immersive = full || inPip
    StudioViews(initialView, immersive) {
        BoxWithConstraints(Modifier.fillMaxSize().background(StudioTheme.colors.background).onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape && (inspecting || full || stack.size > 1)) { back(); true } else false
        }) {
            val rail = maxWidth >= 760.dp
            val narrowRail = maxWidth < 1040.dp
            val sideInspector = maxWidth >= 1060.dp
            val inspect: @Composable (Modifier) -> Unit = { bounds ->
                if (inspected != null) {
                    val policy by inspected.policyName.collectAsStateWithLifecycle()
                    val s by inspected.state.collectAsStateWithLifecycle()
                    val events by inspected.events.collectAsStateWithLifecycle()
                    InspectorScreen(s, prefs.copy(policy = policy), events, inspector, { inspector = it }, { inspecting = false },
                        { clipboard.setText(AnnotatedString(it)) }, { inspected.events.value = emptyList() }, bounds)
                }
            }
            Row {
                if (rail && !immersive) Sidebar(page.destination, narrowRail, ::navigate)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.weight(1f)) {
                        val route = "${page.destination}/${if (page.player) "player/${session?.item?.id}" else page.details?.id ?: "browse"}"
                        key(route) { routes.SaveableStateProvider(route) {
                            MotionEntry(Modifier.weight(1f).fillMaxHeight(), rise = page.player) {
                                val bounds = Modifier.fillMaxSize()
                                when {
                                    page.player && session != null -> {
                                        val s by session.state.collectAsStateWithLifecycle()
                                        val act: (PlayerAction) -> Unit = { playback.action(session, it) }
                                        if (inPip && !s.media.kind.audio) VideoSurface(session)
                                        else if (s.media.kind.audio) AudioScreen(s, act, { inspecting = !inspecting }, { navigate(page.destination) }, bounds)
                                        else VideoScreen(s, act, prefs.layout, full, { fullscreen(!full) }, { inspecting = !inspecting },
                                            { navigate(page.destination) }, bounds, onPip) { VideoSurface(session) }
                                    }
                                    page.details != null -> {
                                        val item = page.details
                                        DetailsScreen(item, item in saved, positions[item] ?: 0L, Catalog.items.filter { it != item }.take(3),
                                            { play(item, it) }, { library.toggleSaved(item) }, ::details, ::back, bounds, library.part(item))
                                    }
                                    page.destination == Destination.Discover -> DiscoverScreen(Catalog.items.filter { !it.hls || supportsHls },
                                        history.filter { !it.kind.audio && (positions[it] ?: 0L) > 0 }, positions, ::details, { play(it, library.part(it)) }, bounds)
                                    page.destination == Destination.Library -> LibraryScreen(filters, { filters = it }, history, saved, local,
                                        urls, positions, { item, isLocal ->
                                            if (isLocal) { playback.own(item.sources.first()); local = (local + item).distinct() }
                                            else urls = (urls + item).distinct()
                                        }, ::details, bounds)
                                    page.destination == Destination.Playground -> PlaygroundScreen(playback, session, prefs, { inspecting = true }, bounds)
                                    else -> SettingsScreen(prefs, playback::preferences, session, playback::action, bounds)
                                }
                            }
                        } }
                        val duration = StudioTheme.motion.transitionMillis
                        AnimatedVisibility(inspecting && inspected != null && sideInspector && !inPip, enter = fadeIn(tween(duration)), exit = fadeOut(tween(duration))) {
                            inspect(Modifier.width(370.dp).fillMaxHeight())
                        }
                        if (!sideInspector && !inPip) PreviewDialog(inspecting && inspected != null, { inspecting = false }, sheet = true) { inspect(Modifier.fillMaxSize()) }
                    }
                    if (session != null && !session.demo && !page.player) MiniSession(session, { playback.action(session, PlayerAction.Toggle) },
                        { inspecting = false; stack = stack + Location(page.destination, player = true) }, { inspecting = false; playback.release() })
                    if (!rail && !immersive) {
                        StudioDivider()
                        Row(Modifier.fillMaxWidth().background(StudioTheme.colors.surface).selectableGroup()) {
                            Destination.entries.forEach { NavItem(it, it == page.destination, true, false, { navigate(it) }, Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun VideoSurface(handle: ActiveSession) {
    val engine by handle.engine.collectAsStateWithLifecycle()
    engine?.let { key(it) {
        kplayer.ui.NativeVideoSurface(it, kplayer.ui.VideoSurfaceConfig(renderMode = studioVideoMode), Modifier.fillMaxSize())
    } }
}

@Composable private fun MiniSession(handle: ActiveSession, toggle: () -> Unit, expand: () -> Unit, dismiss: () -> Unit) {
    val s by handle.state.collectAsStateWithLifecycle()
    StudioMiniPlayer({ SessionArt(s.media) }, { StudioText(s.media.title, style = StudioTextDefaults.labelStyle(), maxLines = 2) },
        { StudioText(s.failureDetail ?: s.media.maker, style = StudioTextDefaults.monoStyle(), maxLines = 1) }, s.playing, toggle, expand,
        progress = if (s.duration > 0 && !s.live) s.position.toFloat() / s.duration else null,
        onDismiss = dismiss, playEnabled = s.canToggle, expandLabel = "Open player")
}

@Composable private fun Sidebar(selected: Destination, narrow: Boolean, select: (Destination) -> Unit) {
    Column(Modifier.width(if (narrow) 74.dp else 186.dp).fillMaxHeight().background(StudioTheme.colors.surface)
        .padding(horizontal = 8.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            StudioMark()
            if (!narrow) StudioText("KPlayer Studio", style = StudioTextDefaults.labelStyle())
        }
        StudioDivider()
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Destination.entries.forEach { dest -> NavItem(dest, selected == dest, false, narrow, { select(dest) }, Modifier.fillMaxWidth()) }
        }
        Spacer(Modifier.weight(1f))
        if (!narrow) Meta("STUDIO   /   0.3")
    }
}

@Composable private fun NavItem(dest: Destination, active: Boolean, bottom: Boolean, iconOnly: Boolean, click: () -> Unit, modifier: Modifier) {
    val c = StudioTheme.colors
    val style = StudioButtonDefaults.ghostStyle().copy(fill = if (active) c.surfaceElevated else c.surface,
        ink = if (active) c.primaryHighlight else c.textSecondary, horizontalPadding = 4.dp)
    val marker = StudioTheme.borders.focus
    StudioButton(click, modifier.drawWithContent {
        drawContent()
        if (active) {
            val thickness = marker.toPx()
            if (bottom) drawLine(c.primary, Offset(size.width * .3f, thickness / 2), Offset(size.width * .7f, thickness / 2), thickness)
            else drawLine(c.primary, Offset(thickness / 2, size.height * .25f), Offset(thickness / 2, size.height * .75f), thickness)
        }
    }.semantics { selected = active; if (iconOnly) contentDescription = dest.name }, style = style) {
        val path = remember(dest) { PathParser().parsePathString(dest.glyph).toPath() }
        val ink = StudioTextDefaults.labelStyle().color
        val icon: @Composable () -> Unit = { Canvas(Modifier.size(19.dp)) {
            scale(size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path, ink, style = Stroke(1.7f)) }
        } }
        if (bottom) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            StudioText(dest.name, style = StudioTextDefaults.labelStyle().let { it.copy(type = it.type.copy(fontSize = 11.sp)) })
        } else Row(Modifier.fillMaxWidth().padding(horizontal = if (iconOnly) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, if (iconOnly) Alignment.CenterHorizontally else Alignment.Start),
            verticalAlignment = Alignment.CenterVertically) { icon(); if (!iconOnly) StudioText(dest.name, style = StudioTextDefaults.labelStyle()) }
    }
}
