package com.dhiachemingui.statemachine

@Suppress("unused")
sealed interface MachineState {
    val id: State

    data class Inactive(
        override val id: State = InactiveState,
    ) : MachineState

    data class Dwelling(
        val node: Node,
        override val id: State = node.id,
    ) : MachineState {
        constructor(
            state: State,
        ) : this(node = Node(id = state))
    }

    data class Traversing(
        val edge: Edge,
        override val id: State = CompoundState(from = edge.from.id, to = edge.to.id),
        val trigger: Event? = null,
    ) : MachineState {
        constructor(
            edge: Pair<State, State>,
            trigger: Event? = null,
        ) : this(
            edge = Edge(
                from = Node(id = edge.first),
                to = Node(id = edge.second)
            ),
            trigger = trigger
        )
    }

    object InactiveState : State

    data class CompoundState(
        val from: State,
        val to: State,
    ) : State
}
