package studio

import designsystem.components.media.StudioControlLayout
import kotlinx.coroutines.flow.MutableStateFlow

/** Keys are restricted to the built-in catalog. Picked documents and URLs stay in memory. */
internal class StudioLibrary(
    private val read: (String) -> String? = ::setting,
    private val write: (String, String) -> Unit = ::storeSetting,
) {
    private val items = Catalog.items.associateBy { it.id }
    private fun list(
        key: String,
    ) = read(key).orEmpty().split(',').mapNotNull(transform = items::get)
    val history = MutableStateFlow(value = list(key = "history"))
    val saved = MutableStateFlow(value = list(key = "saved").toSet())
    val preferences = MutableStateFlow(value = Preferences(
        layout = StudioControlLayout.entries.firstOrNull { it.name == read("layout") } ?: StudioControlLayout.Cinema,
        speed = read("speed")?.toFloatOrNull()?.takeIf { it in Catalog.speeds } ?: 1f,
        policy = read("policy")?.takeIf { it in Catalog.policies } ?: "StrictManualResume",
        showEvents = read("events") != "false", reduceMotion = read("reduceMotion") == "true"))
    val positions = MutableStateFlow(value = items.values.associateWith { position(item = it, part = part(item = it)) })
    fun part(
        item: Media,
    ) = read("part.${item.id}")?.toIntOrNull()?.takeIf { it in item.parts.indices } ?: 0
    fun position(
        item: Media,
        part: Int,
    ) = if (item.id in items) read("pos.${item.id}.$part")?.toLongOrNull()?.coerceAtLeast(minimumValue = 0) ?: 0L else 0L
    fun played(
        item: Media,
    ) {
        history.value = (listOf(element = item) + history.value.filter { it != item }).take(n = 80)
        write("history", history.value.filter { it.id in items }.joinToString(separator = ",") { it.id })
    }
    fun bookmark(
        s: Session,
    ) {
        if (s.media.id !in items || s.live || s.duration <= 0 || s.mode !in listOf(Mode.Playing, Mode.Paused, Mode.Completed)) return
        val position = if (s.mode == Mode.Completed) 0L else s.position
        write("pos.${s.media.id}.${s.part}", position.toString())
        write("part.${s.media.id}", s.part.toString())
        positions.value = positions.value + (s.media to position)
    }
    fun toggleSaved(
        item: Media,
    ) {
        saved.value = if (item in saved.value) saved.value - item else saved.value + item
        write("saved", saved.value.filter { it.id in items }.joinToString(separator = ",") { it.id })
    }
    fun configure(
        p: Preferences,
    ) {
        preferences.value = p
        write("layout", p.layout.name)
        write("policy", p.policy)
        write("speed", p.speed.toString())
        write("events", p.showEvents.toString())
        write("reduceMotion", p.reduceMotion.toString())
    }
}
