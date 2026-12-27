package com.self.phonetodo.coordinators

import com.self.phonetodo.domain.PlanMove
import com.self.phonetodo.domain.PlanMoveUndo
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.ReadingRevision

interface PlanActions {
    fun updateReading(id: String, expected: Long, reading: ReadingRevision): Boolean
    fun togglePlanDone(planId: String)
    fun movePlan(move: PlanMove): PlanMoveUndo?
    fun undoPlanMove(undo: PlanMoveUndo): Boolean
    fun updatePeriodFocus(stage: String, text: String)
    fun updatePlan(planId: String, transform: (Plan) -> Plan)
    fun deletePlan(planId: String, preserveChildren: Boolean)
    fun addPlan(title: String, parentId: String?, stage: String?, weight: String?)
}
