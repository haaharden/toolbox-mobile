package com.self.phonetodo.coordinators

import com.self.phonetodo.data.TodoRepository
import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlanMoveUndo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.ReadingRevision

class PlanCoordinator(
    private val todoRepository: TodoRepository,
) : PlanActions {
    override fun updateReading(id: String, expected: Long, reading: ReadingRevision): Boolean =
        todoRepository.updateReading(id, expected, reading)

    override fun togglePlanDone(planId: String) {
        todoRepository.togglePlanDone(planId)
    }

    override fun movePlan(move: PlanMove): PlanMoveUndo? = todoRepository.movePlan(move)

    override fun undoPlanMove(undo: PlanMoveUndo): Boolean = todoRepository.undoPlanMove(undo)

    override fun updatePeriodFocus(stage: String, text: String) {
        todoRepository.updatePeriodFocus(stage, text)
    }

    override fun updatePlan(planId: String, transform: (Plan) -> Plan) {
        todoRepository.updatePlan(planId, transform)
    }

    override fun deletePlan(planId: String, preserveChildren: Boolean) {
        todoRepository.deletePlan(planId, preserveChildren = preserveChildren)
    }

    override fun addPlan(title: String, parentId: String?, stage: String?, weight: String?) {
        todoRepository.addPlan(title = title, parentId = parentId, stage = stage, weight = weight)
    }

    fun addPlanDetailed(
        title: String,
        note: String,
        pinned: Boolean,
        stage: String,
    ): Plan? = todoRepository.addPlan(
        title = title,
        note = note,
        pinned = pinned,
        stage = stage,
        weight = "secondary",
        planGroup = "personal",
    )
}
