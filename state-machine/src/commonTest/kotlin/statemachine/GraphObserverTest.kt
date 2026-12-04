package com.dhiachemingui.statemachine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Requirement 5 — outbound notification still works, and stays strictly separate from
 * how incoming events are serialized. The observer buffer is one slot; it is not a
 * mailbox, and nothing in the transition path waits on it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GraphObserverTest {

    private fun lights() = graph {
        initialState(id = Light.Red)
        state(id = Light.Red) { on<Signal.Go> { transitionTo(id = Light.Green) } }
        state(id = Light.Green) { on<Signal.Slow> { transitionTo(id = Light.Yellow) } }
        state(id = Light.Yellow) { on<Signal.Halt> { transitionTo(id = Light.Red) } }
    }

    @Test
    fun `a collector sees every dwell state`() = runTest(context = UnconfinedTestDispatcher()) {
        val machine = lights()
        val seen = mutableListOf<State>()
        val job = launch { machine.observeState().collect { seen += it } }

        machine.start()
        machine.consume(event = Signal.Go)
        machine.consume(event = Signal.Slow)
        machine.consume(event = Signal.Halt)
        advanceUntilIdle()

        assertEquals(
            expected = listOf<State>(Light.Red, Light.Green, Light.Yellow, Light.Red),
            actual = seen,
        )
        job.cancel()
    }

    @Test
    fun `observeStateChanges reports traversals as well as dwells`() =
        runTest(context = UnconfinedTestDispatcher()) {
            val machine = lights().start()
            val seen = mutableListOf<MachineState>()
            val job = launch { machine.observeStateChanges().collect { seen += it } }

            machine.consume(event = Signal.Go)
            advanceUntilIdle()

            assertTrue(
                actual = seen.any { it is MachineState.Traversing },
                message = "expected a Traversing notification but saw $seen",
            )
            assertTrue(
                actual = seen.last().let { it is MachineState.Dwelling && it.id == Light.Green },
                message = "expected to end dwelling on Green but saw $seen",
            )
            job.cancel()
        }

    @Test
    fun `transitions run to completion with nothing collecting`() {
        // No subscriber, no coroutine, no dispatcher: the transition path must not
        // depend on anyone draining the observer flows.
        val machine = lights().start()

        repeat(times = 50) {
            machine.consume(event = Signal.Go)
            machine.consume(event = Signal.Slow)
            machine.consume(event = Signal.Halt)
        }

        assertEquals(expected = Light.Red, actual = machine.currentState.id)
    }

    @Test
    fun `a collector that arrives late is not blocked by the one-slot buffer`() =
        runTest(context = UnconfinedTestDispatcher()) {
            val machine = lights().start()

            // Emissions with no subscriber are dropped on the floor, not queued.
            repeat(times = 30) {
                machine.consume(event = Signal.Go)
                machine.consume(event = Signal.Slow)
                machine.consume(event = Signal.Halt)
            }

            val seen = mutableListOf<State>()
            val job = launch { machine.observeState().collect { seen += it } }
            advanceUntilIdle()

            // replay = 0, so nothing is replayed to a late subscriber...
            assertEquals(expected = emptyList<State>(), actual = seen)

            // ...but it sees everything from the moment it subscribed.
            machine.consume(event = Signal.Go)
            advanceUntilIdle()
            assertEquals(expected = listOf<State>(element = Light.Green), actual = seen)

            job.cancel()
        }
}
