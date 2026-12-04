package kplayer.core.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SurfaceAttachmentsTest {
    @Test
    fun failedDisconnectionStillDetachesOtherViewsExactlyOnce() {
        val registry = SurfaceAttachments()
        val calls = mutableListOf<String>()
        val view = registry.attach(connect = {}, disconnect = { calls += "first"; error(message = "native failure") })
        registry.attach(connect = {}, disconnect = { calls += "second" })
        assertFailsWith<IllegalStateException> { registry.close() }
        registry.close()
        view()
        registry.attach(connect = { error(message = "attached after close") }, disconnect = {})
        assertEquals(expected = listOf("first", "second"), actual = calls)
    }
}
