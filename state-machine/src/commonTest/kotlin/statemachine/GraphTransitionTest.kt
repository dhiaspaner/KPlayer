package com.dhiachemingui.statemachine

import com.dhiachemingui.statemachine.impl.MAX_TRANSITION_DEPTH
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Requirement 7 — the transition semantics that existed before the graph became
 * synchronous still hold, now without a dispatcher or a coroutine anywhere in sight.
 * Every test in this file calls the machine from plain, non-suspending test code:
 * that it compiles at all is half the point.
 */
class GraphTransitionTest {

    private fun lights(
        onRedEnter: (Event?) -> Unit = {},
    ) = graph {
        initialState(id = Light.Red)
        state(id = Light.Red) {
            onEnter { _, trigger -> onRedEnter(trigger) }
            on<Signal.Go> { transitionTo(id = Light.Green) }
        }
        state(id = Light.Green) {
            on<Signal.Slow> { transitionTo(id = Light.Yellow) }
        }
        state(id = Light.Yellow) {
            on<Signal.Halt> { transitionTo(id = Light.Red) }
        }
    }.start()

    @Test
    fun `consume moves along a declared edge`() {
        val machine = lights()

        machine.consume(event = Signal.Go)

        assertEquals(expected = Light.Green, actual = machine.currentState.id)
    }

    @Test
    fun `consume is synchronous - the new state is readable on the next line`() {
        val machine = lights()

        machine.consume(event = Signal.Go)
        val immediately = machine.currentState.id

        assertEquals(expected = Light.Green, actual = immediately)
    }

    @Test
    fun `an event with no edge on the current node is ignored`() {
        val machine = lights()

        machine.consume(event = Signal.Unknown)
        machine.consume(event = Signal.Halt)

        assertEquals(expected = Light.Red, actual = machine.currentState.id)
    }

    @Test
    fun `onEnter receives the event that caused the transition`() {
        var seen: Event? = null
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) { on<Signal.Go> { transitionTo(id = Light.Green) } }
            state(id = Light.Green) { onEnter { _, trigger -> seen = trigger } }
        }.start()

        machine.consume(event = Signal.Go)

        assertEquals(expected = Signal.Go, actual = seen)
    }

    @Test
    fun `fail aborts the transition and stays on the source state`() {
        val exits = mutableListOf<State>()
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) {
                onExit { state, _ -> exits += state }
                on<Signal.Go> { transitionTo(id = Light.Green) { fail() } }
            }
            state(id = Light.Green) {}
        }.start()

        machine.consume(event = Signal.Go)

        assertEquals(expected = Light.Red, actual = machine.currentState.id)
        // Documented asymmetry: onExit has already run by the time an action can veto.
        assertEquals(expected = listOf<State>(element = Light.Red), actual = exits)
    }

    @Test
    fun `failAndExit also runs the edge onExit`() {
        val edgeExits = mutableListOf<Pair<State, State>>()
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) {
                on<Signal.Go> {
                    transitionTo(id = Light.Green) { failAndExit() }
                    onExit { edgeExits += it }
                }
            }
            state(id = Light.Green) {}
        }.start()

        machine.consume(event = Signal.Go)

        assertEquals(expected = Light.Red, actual = machine.currentState.id)
        assertEquals(expected = listOf<Pair<State, State>>(element = Light.Red to Light.Green), actual = edgeExits)
    }

    @Test
    fun `transitionTo reaches a node with no declared edge`() {
        val machine = lights()

        val landed = machine.transitionTo(state = Light.Yellow)

        assertEquals(expected = Light.Yellow, actual = landed)
        assertEquals(expected = Light.Yellow, actual = machine.currentState.id)
    }

    @Test
    fun `transitionTo returns null for a state the graph does not contain`() {
        val machine = lights()

        assertNull(actual = machine.transitionTo(state = Parity.Even))
        assertEquals(expected = Light.Red, actual = machine.currentState.id)
    }

    @Test
    fun `edge action runs between the source exit and the target entry`() {
        val order = mutableListOf<String>()
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) {
                onExit { _, _ -> order += "from.onExit" }
                on<Signal.Go> {
                    transitionTo(id = Light.Green) { order += "action" }
                    onEnter { order += "edge.onEnter" }
                    onExit { order += "edge.onExit" }
                }
            }
            state(id = Light.Green) { onEnter { _, _ -> order += "to.onEnter" } }
        }.start()

        machine.consume(event = Signal.Go)

        assertEquals(
            expected = listOf("from.onExit", "edge.onEnter", "action", "edge.onExit", "to.onEnter"),
            actual = order,
        )
    }

    // ── Requirement 3 & 4 — re-entrant Decision chains ───────────────────────

    @Test
    fun `a decision re-enters consume without deadlocking`() {
        // Green's decision immediately fires Halt, so one consume(Go) must land on Red.
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) { on<Signal.Go> { transitionTo(id = Light.Green) } }
            state(id = Light.Green) {
                decision { _, _ -> Signal.Slow }
                on<Signal.Slow> { transitionTo(id = Light.Yellow) }
            }
            state(id = Light.Yellow) { on<Signal.Halt> { transitionTo(id = Light.Red) } }
        }.start()

        machine.consume(event = Signal.Go)

        assertEquals(expected = Light.Yellow, actual = machine.currentState.id)
    }

    @Test
    fun `nested transitions finish before the outer consume returns`() {
        val arrivals = mutableListOf<State>()
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Red) {
                onEnter { s, _ -> arrivals += s }
                on<Signal.Go> { transitionTo(id = Light.Green) }
            }
            state(id = Light.Green) {
                onEnter { s, _ -> arrivals += s }
                decision { _, _ -> Signal.Slow }
                on<Signal.Slow> { transitionTo(id = Light.Yellow) }
            }
            state(id = Light.Yellow) {
                onEnter { s, _ -> arrivals += s }
                decision { _, _ -> Signal.Halt }
                on<Signal.Halt> { transitionTo(id = Light.Red) }
            }
        }.start()

        arrivals.clear()
        machine.consume(event = Signal.Go)

        // Two nested hops happened inside the single consume() call above.
        assertEquals(expected = listOf<State>(Light.Green, Light.Yellow, Light.Red), actual = arrivals)
        assertEquals(expected = Light.Red, actual = machine.currentState.id)
    }

    @Test
    fun `a cycling decision chain fails with a diagnostic instead of dying on the stack`() {
        val machine = graph {
            initialState(id = Parity.Even)
            state(id = Parity.Even) {
                decision { _, _ -> Tick }
                on<Tick> { transitionTo(id = Parity.Odd) }
            }
            state(id = Parity.Odd) {
                decision { _, _ -> Tick }
                on<Tick> { transitionTo(id = Parity.Even) }
            }
        }.start()

        val failure = assertFailsWith<IllegalStateException> { machine.consume(event = Tick) }

        assertTrue(
            actual = failure.message!!.contains(other = "$MAX_TRANSITION_DEPTH"),
            message = "expected the depth limit in the message but got: ${failure.message}",
        )
        assertTrue(
            actual = failure.message!!.contains(other = "Decision"),
            message = "expected the message to name Decision as the cause but got: ${failure.message}",
        )
    }
}
