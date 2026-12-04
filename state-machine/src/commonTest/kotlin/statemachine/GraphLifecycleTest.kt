package com.dhiachemingui.statemachine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Before the first transition: what a graph does between [graph] and [Graph.start],
 * and how entering a node directly differs from arriving along an edge.
 *
 * The distinction matters because [Graph.transitionTo] is the escape hatch the media
 * backends use for "valid from anywhere" moves — failure and release — and those
 * happen to be the moves most likely to land on a node while the machine has not
 * started yet.
 */
class GraphLifecycleTest {

    private fun lights(
        onRedEnter: (Event?) -> Unit = {},
        onRedExit: (Event?) -> Unit = {},
        greenDecision: Event? = null,
    ) = graph {
        initialState(id = Light.Red)
        state(id = Light.Red) {
            onEnter { _, trigger -> onRedEnter(trigger) }
            onExit { _, trigger -> onRedExit(trigger) }
            on<Signal.Go> { transitionTo(id = Light.Green) }
        }
        state(id = Light.Green) {
            greenDecision?.let { decision { _, _ -> it } }
            on<Signal.Halt> { transitionTo(id = Light.Red) }
        }
        state(id = Light.Yellow) {
            on<Signal.Halt> { transitionTo(id = Light.Red) }
        }
    }

    @Test
    fun `a graph that has not started is Inactive`() {
        val machine = lights()

        assertIs<MachineState.Inactive>(value = machine.currentState)
    }

    @Test
    fun `consume before start is ignored`() {
        var entered = false
        val machine = lights(onRedEnter = { entered = true })

        machine.consume(event = Signal.Go)

        assertIs<MachineState.Inactive>(value = machine.currentState)
        assertFalse(actual = entered, message = "nothing should have been entered before start")
    }

    @Test
    fun `start enters the initial node and runs onEnter with no trigger`() {
        var entries = 0
        var trigger: Event? = Signal.Go
        val machine = lights(onRedEnter = { entries++; trigger = it })

        machine.start()

        assertEquals(expected = Light.Red, actual = machine.currentState.id)
        assertEquals(expected = 1, actual = entries)
        assertEquals(expected = null, actual = trigger, message = "start has no event behind it")
    }

    @Test
    fun `start can override the declared initial state`() {
        val machine = lights()

        machine.start(startingState = MachineState.Dwelling(state = Light.Yellow))

        assertEquals(expected = Light.Yellow, actual = machine.currentState.id)
    }

    @Test
    fun `start rejects a Traversing starting state`() {
        val machine = lights()

        assertFailsWith<IllegalArgumentException> {
            machine.start(startingState = MachineState.Traversing(edge = Light.Red to Light.Green))
        }
    }

    /**
     * An initial state that was never declared as a `state { }` leaves the machine
     * Inactive rather than inventing a node for it — the builder only knows the
     * nodes the DSL named.
     */
    @Test
    fun `start on an undeclared initial state leaves the machine Inactive`() {
        val machine = graph {
            initialState(id = Light.Red)
            state(id = Light.Green) {
                on<Signal.Halt> { transitionTo(id = Light.Yellow) }
            }
        }

        machine.start()

        assertIs<MachineState.Inactive>(value = machine.currentState)
    }

    /**
     * From Inactive there is no source node to leave, so the move is a direct entry:
     * no edge is traversed and no `onExit` runs anywhere.
     */
    @Test
    fun `transitionTo from Inactive enters the node directly`() {
        var exits = 0
        val machine = lights(onRedExit = { exits++ })

        val landed = machine.transitionTo(state = Light.Green)

        assertEquals(expected = Light.Green, actual = landed)
        assertEquals(expected = Light.Green, actual = machine.currentState.id)
        assertEquals(expected = 0, actual = exits)
    }

    /**
     * The counterpart to the direct entry above: once dwelling there *is* a node to
     * leave, so the same call traverses an edge and the source's `onExit` runs.
     */
    @Test
    fun `transitionTo while dwelling leaves the source node properly`() {
        var exits = 0
        val machine = lights(onRedExit = { exits++ }).start()

        machine.transitionTo(state = Light.Green)

        assertEquals(expected = Light.Green, actual = machine.currentState.id)
        assertEquals(expected = 1, actual = exits)
    }

    @Test
    fun `transitionTo still refuses a state the graph does not contain even while Inactive`() {
        val machine = lights()

        assertEquals(expected = null, actual = machine.transitionTo(state = Parity.Even))
        assertIs<MachineState.Inactive>(value = machine.currentState)
    }

    /**
     * A decision fires on entry *along an edge*. Direct entry — [Graph.start] and a
     * [Graph.transitionTo] out of Inactive — deliberately does not run it, so
     * restoring a machine into a state cannot immediately fire it back out again.
     */
    @Test
    fun `a decision does not fire on direct entry`() {
        val machine = lights(greenDecision = Signal.Halt)

        machine.transitionTo(state = Light.Green)

        assertEquals(
            expected = Light.Green,
            actual = machine.currentState.id,
            message = "the decision fired on a direct entry and bounced the machine to Red",
        )
    }

    @Test
    fun `a decision does fire when the same node is reached along an edge`() {
        val machine = lights(greenDecision = Signal.Halt).start()

        machine.consume(event = Signal.Go)

        assertEquals(
            expected = Light.Red,
            actual = machine.currentState.id,
            message = "Green's decision should have fired Halt on arrival",
        )
    }

    @Test
    fun `withTransitionLock is re-entrant so consume works inside it`() {
        val machine = lights().start()

        val landed = machine.withTransitionLock {
            machine.consume(event = Signal.Go)
            machine.currentState.id
        }

        assertEquals(expected = Light.Green, actual = landed)
    }

    @Test
    fun `withTransitionLock returns the block's value`() {
        val machine = lights().start()

        assertTrue(actual = machine.withTransitionLock { true })
    }
}
