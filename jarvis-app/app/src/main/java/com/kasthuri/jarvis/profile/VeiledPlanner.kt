package com.kasthuri.jarvis.profile

import com.kasthuri.jarvis.model.Element
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.Planner
import com.kasthuri.jarvis.model.PlanRequest
import com.kasthuri.jarvis.model.Screen

/** The way to the AI while the user has a profile: labels go out, and the user's own words come back with the details in them. */
class VeiledPlanner(
    private val planner: Planner,
    private val veil: () -> Veil,
    private val cover: (ByteArray, List<Element>, Screen) -> ByteArray?,
) : Planner {
    override val name: String get() = planner.name
    override val lastTiming: String? get() = planner.lastTiming
    override suspend fun warm() = planner.warm()
    override suspend fun plan(request: PlanRequest, onMove: suspend (Move) -> Unit) =
        through(planner::plan, request, onMove)
    override suspend fun draft(request: PlanRequest, onMove: suspend (Move) -> Unit) =
        through(planner::draft, request, onMove)

    private suspend fun through(
        ask: suspend (PlanRequest, suspend (Move) -> Unit) -> Unit, request: PlanRequest, onMove: suspend (Move) -> Unit,
    ) {
        val veil = veil()
        if (veil.isEmpty) ask(request, onMove) else ask(veil.hide(request, cover)) { onMove(veil.reveal(it)) }
    }
}
