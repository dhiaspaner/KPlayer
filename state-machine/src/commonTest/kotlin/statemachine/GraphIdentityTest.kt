package com.dhiachemingui.statemachine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The value semantics the rest of the machine leans on.
 *
 * [Node] compares by `id` alone, and [MachineState] is a data class over nodes — so
 * `Dwelling(Light.Red)` built by hand equals the one a transition committed. Tests
 * elsewhere assert states that way; these are what make that legal.
 */
class GraphIdentityTest {

    private fun lights() = graph {
        initialState(id = Light.Red)
        state(id = Light.Red) { on<Signal.Go> { transitionTo(id = Light.Green) } }
        state(id = Light.Green) { on<Signal.Halt> { transitionTo(id = Light.Red) } }
    }

    // ── Node and MachineState ─────────────────────────────────────────────────

    @Test
    fun `nodes compare by id and ignore their hooks`() {
        val bare = Node(id = Light.Red)
        val decorated = Node(id = Light.Red).apply {
            onEnter = StateVisitor { _, _ -> }
            decision = Decision { _, _ -> Signal.Go }
        }

        assertEquals(expected = bare, actual = decorated)
        assertEquals(expected = bare.hashCode(), actual = decorated.hashCode())
    }

    @Test
    fun `a node with a different id is a different node`() {
        assertNotEquals(illegal = Node(id = Light.Red), actual = Node(id = Light.Green))
    }

    @Test
    fun `a hand-built Dwelling equals the one a transition commits`() {
        val machine = lights().start()

        machine.consume(event = Signal.Go)

        assertEquals(expected = MachineState.Dwelling(state = Light.Green), actual = machine.currentState)
    }

    @Test
    fun `Inactive carries the sentinel InactiveState`() {
        assertEquals(expected = MachineState.InactiveState, actual = MachineState.Inactive().id)
    }

    @Test
    fun `Traversing identifies itself by the pair of endpoints`() {
        val traversing = MachineState.Traversing(edge = Light.Red to Light.Green)

        assertEquals(
            expected = MachineState.CompoundState(from = Light.Red, to = Light.Green),
            actual = traversing.id,
        )
    }

    @Test
    fun `Traversing keeps the event that triggered it`() {
        val traversing = MachineState.Traversing(edge = Light.Red to Light.Green, trigger = Signal.Go)

        assertEquals(expected = Signal.Go, actual = traversing.trigger)
    }

    // ── Graph ─────────────────────────────────────────────────────────────────

    @Test
    fun `two graphs built from the same declaration are equal`() {
        assertEquals(expected = lights(), actual = lights())
        assertEquals(expected = lights().hashCode(), actual = lights().hashCode())
    }

    @Test
    fun `graphs that have moved to different states are not equal`() {
        val a = lights().start()
        val b = lights().start()

        a.consume(event = Signal.Go)

        assertNotEquals(illegal = a, actual = b)
    }

    @Test
    fun `a graph with a different node set is not equal`() {
        val extra = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) { on<Signal.Go> { transitionTo(id = Light.Green) } }
            state(id = Light.Green) { on<Signal.Halt> { transitionTo(id = Light.Red) } }
            state(id = Light.Yellow) {}
        }

        assertNotEquals(illegal = lights(), actual = extra)
    }

    @Test
    fun `a graph never equals a non-graph`() {
        assertTrue(actual = lights() != Any())
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    @Test
    fun `currentStateName names the state rather than the wrapper`() {
        val machine = lights().start()

        assertEquals(expected = "Red", actual = machine.currentStateName)
    }

    @Test
    fun `toString names the dwell and its state`() {
        val machine = lights().start()

        assertEquals(expected = "Dwelling on Red", actual = machine.toString())
    }

    @Test
    fun `toString renders an inactive graph without a state`() {
        assertEquals(expected = "Inactive", actual = lights().toString())
    }

    @Test
    fun `toString renders a traversal as an arrow between endpoints`() {
        val machine = lights().start()
        machine.currentState = MachineState.Traversing(edge = Light.Red to Light.Green)

        assertEquals(expected = "Traversing from Red -> Green", actual = machine.toString())
    }
}
