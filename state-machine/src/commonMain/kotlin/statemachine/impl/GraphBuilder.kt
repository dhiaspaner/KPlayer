@file:Suppress("unused")

package com.dhiachemingui.statemachine.impl

import com.dhiachemingui.statemachine.*

@DslMarker
@InternalApi
internal annotation class GraphBuilderMarker

@DslMarker
@InternalApi
internal annotation class StateBuilderMarker

@DslMarker
@InternalApi
internal annotation class EdgeBuilderMarker

@Suppress("unused")
@GraphBuilderMarker
@InternalApi
class GraphBuilder {
    private var initial: State? = null
    private val states: MutableList<StateBuilder> = mutableListOf()
    private val transitions: MutableList<(MachineState) -> Unit> = mutableListOf()
    private val stateChanges: MutableList<(State) -> Unit> = mutableListOf()

    fun build(): Graph {
        return Graph().apply {
            val allNodes = mutableMapOf<State, Node>().apply {
                states.forEach { putAll(from = it.allNodes()) }
            }

            states.forEach { sb ->
                allNodes[sb.id]?.let { n ->
                    sb.eventProducer?.let {
                        n.decision = Decision { state: State, trigger: Event? -> sb.eventProducer!!(state, trigger) }
                    }
                    sb.enter?.let { n.onEnter = it }
                    sb.exit?.let { n.onExit = it }
                }
            }
            allNodes.values.forEach { add(node = it) }

            initial?.let {
                val node = allNodes[initial]
                node?.let { initialState = MachineState.Dwelling(node = it) }
            }

            buildGraphEdges(allNodes = allNodes)
        }
    }

    private fun Graph.buildGraphEdges(
        allNodes: MutableMap<State, Node>,
    ) {
        states.forEach { sb ->
            val from = allNodes[sb.id]!!
            sb.allowed.forEach { add(edge = Edge(from = from, to = allNodes[it]!!)) }
            sb.edges.forEach { add(edge = it.value.build(from = from, allNodes = allNodes)) }
            sb.events.forEach { (eventClass, edgeBuilder) ->
                with(receiver = edgeBuilder.build(from = from, allNodes = allNodes)) {
                    add(edge = this)
                    this.from.edgeTriggers[eventClass] = this
                }
            }
        }
    }

    fun state(
        id: State,
        initBlock: StateBuilder.() -> Unit = {},
    ) {
        states.add(element = StateBuilder(id = id).apply(block = initBlock))
    }

    fun initialState(
        id: State,
    ) {
        initial = id
    }

    fun onTransition(
        action: (MachineState) -> Unit,
    ) {
        transitions.add(element = action)
    }

    fun onState(
        action: (State) -> Unit,
    ) {
        stateChanges.add(element = action)
    }
}

@StateBuilderMarker
@InternalApi
class StateBuilder(
    val id: State,
) {
    internal val events: MutableMap<kotlin.reflect.KClass<out Event>, EdgeBuilder> = mutableMapOf()
    internal val edges: MutableMap<State, EdgeBuilder> = mutableMapOf()
    internal var enter: StateVisitor? = null
    internal var exit: StateVisitor? = null
    internal var allowed: MutableList<State> = mutableListOf()
    internal var eventProducer: ((State, Event?) -> Event?)? = null

    @PublishedApi
    internal fun registerEvent(
        type: kotlin.reflect.KClass<out Event>,
        initBlock: EdgeBuilder.() -> Unit,
    ) {
        events[type] = EdgeBuilder().apply(block = initBlock)
    }

    inline fun <reified T : Event> on(
        noinline initBlock: EdgeBuilder.() -> Unit,
    ) {
        registerEvent(type = T::class, initBlock = initBlock)
    }

    fun <T : Event> on(
        event: T,
        initBlock: EdgeBuilder.() -> Unit,
    ) {
        events[event::class] = EdgeBuilder().apply(block = initBlock)
    }

    fun <T : State> onTransitionTo(
        state: T,
        initBlock: EdgeBuilder.() -> Unit,
    ) {
        edges[state] = EdgeBuilder(destination = state).apply(block = initBlock)
    }

    fun decision(
        producer: (State, Event?) -> Event?,
    ) {
        this.eventProducer = producer
    }

    internal fun allNodes(): Map<State, Node> = mutableSetOf<Node>().apply {
        add(element = Node(id = id))
        addAll(elements = allowed.map { Node(id = it) })
        addAll(elements = edges.map { Node(id = it.value.destination!!) })
        addAll(elements = events.map { Node(id = it.value.destination!!) })
    }.associateBy { it.id }

    fun onEnter(
        action: (State, Event?) -> Unit,
    ) {
        enter = StateVisitor { state, trigger -> action(state, trigger) }
    }

    fun onExit(
        action: (State, Event?) -> Unit,
    ) {
        exit = StateVisitor { state, trigger -> action(state, trigger) }
    }

    fun allows(
        vararg states: State,
    ) {
        allowed.addAll(elements = states)
    }
}

@EdgeBuilderMarker
@InternalApi
class EdgeBuilder(
    var destination: State? = null,
) {
    private var enter: EdgeVisitor? = null
    private var exit: EdgeVisitor? = null
    private var transitionAction: EdgeAction = { }

    fun transitionTo(
        id: State,
        action: EdgeAction = { },
    ) {
        destination = id
        transitionAction = action
    }

    fun execute(
        action: EdgeAction,
    ) {
        transitionAction = action
    }

    fun onEnter(
        action: (Pair<State, State>) -> Unit,
    ) {
        enter = EdgeVisitor { action(it) }
    }

    fun onExit(
        action: (Pair<State, State>) -> Unit,
    ) {
        exit = EdgeVisitor { action(it) }
    }

    internal fun build(
        from: Node,
        allNodes: MutableMap<State, Node>,
    ): Edge {
        return Edge(from = from, to = allNodes[destination!!]!!).apply {
            enter?.let { onEnter = it }
            exit?.let { onExit = it }
            action = transitionAction
        }
    }
}

internal fun Graph.add(
    state: State,
) {
    nodes.add(element = Node(id = state))
}

internal fun Graph.add(
    node: Node,
) {
    nodes.add(element = node)
}

internal fun Graph.add(
    edge: Pair<State, State>,
) {
    edges.add(element = Edge(from = Node(id = edge.first), to = Node(id = edge.second)))
}

internal fun Graph.add(
    edge: Edge,
) {
    edges.add(element = edge)
}
