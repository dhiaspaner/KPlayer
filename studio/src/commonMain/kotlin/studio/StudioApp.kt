package studio

import kplayer.videoplayer.pictureInPicture
import kplayer.ui.PictureInPictureHost
import kplayer.engine.*
import kotlinx.coroutines.launch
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

internal enum class Destination(
    val glyph: String,
) {
    Discover(glyph = "M12 2 A10 10 0 1 1 11.99 2 Z M16 8 L13.5 13.5 L8 16 L10.5 10.5 Z"),
    Library(glyph = "M3 4 H7 V20 H3 Z M10 4 H13 V20 H10 Z M16 5 L19 4 L23 19 L20 20 Z"),
    Playground(glyph = "M8 6 L2 12 L8 18 M16 6 L22 12 L16 18 M14 3 L10 21"),
    Settings(glyph = "M3 6 H10 M15 6 H21 M3 12 H5 M10 12 H21 M3 18 H13 M18 18 H21 M10 3 H15 V9 H10 Z M5 9 H10 V15 H5 Z M13 15 H18 V21 H13 Z")
}
internal data class Location(
    val destination: Destination = Destination.Discover,
    val details: Media? = null,
    val player: Boolean = false,
)

@Composable fun StudioApplication(
    playback: StudioPlayback,
    onFullscreen: (Boolean) -> Unit = {},
    onPip: (() -> Unit)? = null,
    hostFullscreen: Boolean? = null,
    inPip: Boolean = false,
) {
    StudioContent(
        playback = playback,
        onFullscreen = onFullscreen,
        onPip = onPip,
        hostFullscreen = hostFullscreen,
        inPip = inPip
    )
}

@Composable internal fun StudioContent(
    playback: StudioPlayback,
    initialView: StudioView = StudioView.App,
    initial: Location = Location(),
    onFullscreen: (Boolean) -> Unit = {},
    onPip: (() -> Unit)? = null,
    hostFullscreen: Boolean? = null,
    inPip: Boolean = false,
) {
    val prefs by playback.library.preferences.collectAsStateWithLifecycle()
    val motion = if (prefs.reduceMotion) StudioMotion(feedbackMillis = 0, transitionMillis = 0, animateIndicators = false) else StudioMotion()
    StudioTheme(tokens = StudioTokens(motion = motion)) {
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(value = LocalArtworkTransition provides if (prefs.reduceMotion) null else this) {
                StudioShell(playback = playback, initialView = initialView, initial = initial, prefs = prefs, onFullscreen = onFullscreen, onPip = onPip, hostFullscreen = hostFullscreen, inPip = inPip)
            }
        }
    }
}

@Composable private fun StudioShell(
    playback: StudioPlayback,
    initialView: StudioView,
    initial: Location,
    prefs: Preferences,
    onFullscreen: (Boolean) -> Unit,
    onPip: (() -> Unit)?,
    hostFullscreen: Boolean?,
    inPip: Boolean,
) {
    var stack by remember { mutableStateOf(value = listOf(element = initial)) }
    val page = stack.last()
    DisposableEffect(key1 = playback, key2 = page.destination) {
        onDispose {
            if (page.destination == Destination.Playground && playback.active.value?.demo == true) playback.release()
        }
    }
    val routes = rememberSaveableStateHolder()
    val current by playback.active.collectAsStateWithLifecycle()
    val archivedDemo by playback.lastDemo.collectAsStateWithLifecycle()
    val session = current
    val inspected = if (!page.player && page.destination == Destination.Playground) current?.takeIf { it.demo } ?: archivedDemo else current
    val library = playback.library
    val history by library.history.collectAsStateWithLifecycle()
    val saved by library.saved.collectAsStateWithLifecycle()
    val positions by library.positions.collectAsStateWithLifecycle()
    var local by remember { mutableStateOf(value = emptyList<Media>()) }
    var urls by remember { mutableStateOf(value = emptyList<Media>()) }
    var filters by remember { mutableStateOf(value = LibraryView()) }
    var inspecting by remember { mutableStateOf(value = false) }
    var inspector by remember(key1 = inspected) { mutableStateOf(value = InspectorView()) }
    var full by remember { mutableStateOf(value = false) }
    LaunchedEffect(key1 = hostFullscreen) { if (hostFullscreen == false) full = false }
    val clipboard = LocalClipboardManager.current
    fun fullscreen(
        value: Boolean,
    ) { full = value; onFullscreen(value) }
    fun back() {
        when {
            inspecting -> inspecting = false
            full -> fullscreen(value = false)
            stack.size > 1 -> stack = stack.dropLast(n = 1)
        }
    }
    StudioBackHandler(enabled = inspecting || full || stack.size > 1, onBack = ::back)
    fun navigate(
        dest: Destination,
    ) {
        if (full) fullscreen(value = false)
        inspecting = false
        stack = listOf(element = Location(destination = dest))
    }
    fun details(
        item: Media,
    ) { stack = stack + Location(destination = page.destination, details = item) }
    fun play(
        item: Media,
        part: Int,
    ) {
        playback.load(item = item, part = part)
        inspecting = false
        stack = stack + Location(destination = page.destination, player = true)
    }
    val engine = session?.engine?.collectAsState()?.value?.takeIf { !session.item.kind.audio }
    val controller = engine?.pictureInPicture
    val pip = controller?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()
    val pipAction: (() -> Unit)? = when {
        controller == null -> null
        pip?.canRequestEnter == true -> { ->
            if (onPip == null) scope.launch { controller.requestEnter() } else onPip()
            Unit
        }
        pip?.canOpenSettings == true -> controller::openSettings
        else -> null
    }
    val presenting = pip != null && pip.presentation != VideoPresentation.Inline
    val systemPip = inPip || presenting && pip?.presentsWholeActivity == true
    val immersive = full || systemPip
    val shell: @Composable () -> Unit = {
        StudioViews(initial = initialView, fullscreen = immersive) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize().background(color = StudioTheme.colors.background).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.Escape && (inspecting || full || stack.size > 1)) { back(); true } else false
            }) {
                val rail = maxWidth >= 760.dp
                val narrowRail = maxWidth < 1040.dp
                val sideInspector = maxWidth >= 1060.dp
                val inspect: @Composable (Modifier) -> Unit = { bounds ->
                    if (inspected != null) {
                        val s by inspected.state.collectAsStateWithLifecycle()
                        val events by inspected.events.collectAsStateWithLifecycle()
                        InspectorScreen(s = s, prefs = prefs, events = events, view = inspector, onChange = { inspector = it }, close = { inspecting = false },
                            copy = { clipboard.setText(annotatedString = AnnotatedString(text = it)) }, clear = { inspected.events.value = emptyList() }, modifier = bounds)
                    }
                }
                Row {
                    if (rail && !immersive) Sidebar(selected = page.destination, narrow = narrowRail, select = ::navigate)
                    Column(modifier = Modifier.weight(weight = 1f).fillMaxHeight()) {
                        Row(modifier = Modifier.weight(weight = 1f)) {
                            val route = "${page.destination}/${if (page.player) "player/${session?.item?.id}" else page.details?.id ?: "browse"}"
                            key(route) { routes.SaveableStateProvider(key = route) {
                                MotionEntry(modifier = Modifier.weight(weight = 1f).fillMaxHeight(), rise = page.player) {
                                    val bounds = Modifier.fillMaxSize()
                                    when {
                                        systemPip && session != null -> VideoSurface(handle = session)
                                        page.player && session != null -> {
                                            val s by session.state.collectAsStateWithLifecycle()
                                            val act: (PlayerAction) -> Unit = { playback.action(h = session, action = it) }
                                            if (s.media.kind.audio) AudioScreen(s = s, act = act, onInspector = { inspecting = !inspecting }, minimize = { navigate(dest = page.destination) }, modifier = bounds)
                                            else VideoScreen(s = s, act = act, layout = prefs.layout, fullscreen = full, onFullscreen = { fullscreen(value = !full) }, onInspector = { inspecting = !inspecting },
                                                minimize = { navigate(dest = page.destination) }, modifier = bounds,
                                                pipLabel = when {
                                                    pip?.canOpenSettings == true -> "PiP settings"
                                                    pip?.kind == PictureInPictureKind.FloatingWindow -> "Floating mini-player"
                                                    else -> "Picture in picture"
                                                },
                                                onPip = pipAction,
                                            ) { VideoSurface(handle = session) }
                                        }
                                        page.details != null -> {
                                            val item = page.details
                                            DetailsScreen(item = item, saved = item in saved, position = positions[item] ?: 0L, related = Catalog.items.filter { it != item }.take(n = 3),
                                                onPlay = { play(item = item, part = it) }, onSave = { library.toggleSaved(item = item) }, onDetails = ::details, back = ::back, modifier = bounds, resumePart = library.part(item = item))
                                        }
                                        page.destination == Destination.Discover -> DiscoverScreen(catalog = Catalog.items.filter { !it.hls || supportsHls },
                                            watching = history.filter { !it.kind.audio && (positions[it] ?: 0L) > 0 }, positions = positions, onDetails = ::details, onPlay = { play(item = it, part = library.part(item = it)) }, modifier = bounds)
                                        page.destination == Destination.Library -> LibraryScreen(view = filters, onChange = { filters = it }, history = history, saved = saved, local = local,
                                            urls = urls, positions = positions, onAdd = { item, isLocal ->
                                                if (isLocal) { playback.own(source = item.sources.first()); local = (local + item).distinct() }
                                                else urls = (urls + item).distinct()
                                            }, onDetails = ::details, modifier = bounds)
                                        page.destination == Destination.Playground -> PlaygroundScreen(playback = playback, active = session, prefs = prefs, inspect = { inspecting = true }, modifier = bounds)
                                        else -> SettingsScreen(prefs = prefs, change = playback::preferences, session = session, act = playback::action, modifier = bounds)
                                    }
                                }
                            } }
                            val duration = StudioTheme.motion.transitionMillis
                            AnimatedVisibility(visible = inspecting && inspected != null && sideInspector && !systemPip, enter = fadeIn(animationSpec = tween(durationMillis = duration)), exit = fadeOut(animationSpec = tween(durationMillis = duration))) {
                                inspect(Modifier.width(width = 370.dp).fillMaxHeight())
                            }
                            if (!sideInspector && !systemPip) PreviewDialog(visible = inspecting && inspected != null, dismiss = { inspecting = false }, sheet = true) { inspect(Modifier.fillMaxSize()) }
                        }
                        if (session != null && !session.demo && !page.player && !systemPip) MiniSession(handle = session, toggle = { playback.action(h = session, action = PlayerAction.Toggle) },
                            expand = { inspecting = false; stack = stack + Location(destination = page.destination, player = true) }, dismiss = { inspecting = false; playback.release() })
                        if (!rail && !immersive) {
                            StudioDivider()
                            Row(modifier = Modifier.fillMaxWidth().background(color = StudioTheme.colors.surface).selectableGroup()) {
                                Destination.entries.forEach { NavItem(dest = it, active = it == page.destination, bottom = true, iconOnly = false, click = { navigate(dest = it) }, modifier = Modifier.weight(weight = 1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
    // Binding a new host must preserve the current route's composition (including demo selection).
    val latestShell by rememberUpdatedState(newValue = shell)
    val routeContent = remember { movableContentOf { latestShell() } }
    if (engine != null) PictureInPictureHost(
        player = engine,
        restore = { done ->
            if (!page.player && session?.demo != true) stack = stack + Location(destination = page.destination, player = true)
            scope.launch {
                withFrameNanos { }
                done(playback.active.value === session)
            }
        },
        content = routeContent,
    ) else routeContent()
}

@Composable internal fun VideoSurface(
    handle: ActiveSession,
) {
    val engine by handle.engine.collectAsStateWithLifecycle()
    engine?.let { key(it) {
        kplayer.ui.NativeVideoSurface(player = it, config = kplayer.ui.VideoSurfaceConfig(renderMode = studioVideoMode), modifier = Modifier.fillMaxSize())
    } }
}

@Composable private fun MiniSession(
    handle: ActiveSession,
    toggle: () -> Unit,
    expand: () -> Unit,
    dismiss: () -> Unit,
) {
    val s by handle.state.collectAsStateWithLifecycle()
    StudioMiniPlayer(artwork = { if (s.media.kind.audio) SessionArt(item = s.media) else VideoSurface(handle = handle) }, title = { StudioText(text = s.media.title, style = StudioTextDefaults.labelStyle(), maxLines = 2) },
        subtitle = { StudioText(text = s.failureDetail ?: s.media.maker, style = StudioTextDefaults.monoStyle(), maxLines = 1) }, playing = s.playing, onPlayPause = toggle, onExpand = expand,
        progress = if (s.duration > 0 && !s.live) s.position.toFloat() / s.duration else null,
        onDismiss = dismiss, playEnabled = s.canToggle, expandLabel = "Open player")
}

@Composable private fun Sidebar(
    selected: Destination,
    narrow: Boolean,
    select: (Destination) -> Unit,
) {
    Column(modifier = Modifier.width(width = if (narrow) 74.dp else 186.dp).fillMaxHeight().background(color = StudioTheme.colors.surface)
        .padding(horizontal = 8.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(space = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space = 8.dp, alignment = Alignment.CenterHorizontally)) {
            StudioMark()
            if (!narrow) StudioText(text = "KPlayer Studio", style = StudioTextDefaults.labelStyle())
        }
        StudioDivider()
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(space = 4.dp)) {
            Destination.entries.forEach { dest -> NavItem(dest = dest, active = selected == dest, bottom = false, iconOnly = narrow, click = { select(dest) }, modifier = Modifier.fillMaxWidth()) }
        }
        Spacer(modifier = Modifier.weight(weight = 1f))
        if (!narrow) Meta(text = "STUDIO   /   0.3")
    }
}

@Composable private fun NavItem(
    dest: Destination,
    active: Boolean,
    bottom: Boolean,
    iconOnly: Boolean,
    click: () -> Unit,
    modifier: Modifier,
) {
    val c = StudioTheme.colors
    val style = StudioButtonDefaults.ghostStyle().copy(fill = if (active) c.surfaceElevated else c.surface,
        ink = if (active) c.primaryHighlight else c.textSecondary, horizontalPadding = 4.dp)
    val marker = StudioTheme.borders.focus
    StudioButton(onClick = click, modifier = modifier.drawWithContent {
        drawContent()
        if (active) {
            val thickness = marker.toPx()
            if (bottom) drawLine(color = c.primary, start = Offset(x = size.width * .3f, y = thickness / 2), end = Offset(x = size.width * .7f, y = thickness / 2), strokeWidth = thickness)
            else drawLine(color = c.primary, start = Offset(x = thickness / 2, y = size.height * .25f), end = Offset(x = thickness / 2, y = size.height * .75f), strokeWidth = thickness)
        }
    }.semantics { selected = active; if (iconOnly) contentDescription = dest.name }, style = style) {
        val path = remember(key1 = dest) { PathParser().parsePathString(pathData = dest.glyph).toPath() }
        val ink = StudioTextDefaults.labelStyle().color
        val icon: @Composable () -> Unit = { Canvas(modifier = Modifier.size(size = 19.dp)) {
            scale(scale = size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path = path, color = ink, style = Stroke(width = 1.7f)) }
        } }
        if (bottom) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            StudioText(text = dest.name, style = StudioTextDefaults.labelStyle().let { it.copy(type = it.type.copy(fontSize = 11.sp)) })
        } else Row(modifier = Modifier.fillMaxWidth().padding(horizontal = if (iconOnly) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(space = 12.dp, alignment = if (iconOnly) Alignment.CenterHorizontally else Alignment.Start),
            verticalAlignment = Alignment.CenterVertically) { icon(); if (!iconOnly) StudioText(text = dest.name, style = StudioTextDefaults.labelStyle()) }
    }
}
