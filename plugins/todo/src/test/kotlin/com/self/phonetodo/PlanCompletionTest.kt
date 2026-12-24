package com.self.phonetodo

import com.self.phonetodo.domain.togglePlan
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.PlanPlacement
import com.self.phonetodo.model.PlanStatus
import org.junit.Assert.*
import org.junit.Test

class PlanCompletionTest {
    private fun row(id: String, parent: String? = null) = Plan(id, id, parentId = parent, createdAt = 1)

    @Test fun projectedRootDoesNotReattachToLegacyParent() {
        val old = row("old").copy(status = PlanStatus.ARCHIVED)
        val child = row("child", "old").copy(nowPlacement = PlanPlacement(parentId = null, updatedAt = 190))
        val plans = listOf(old, child)
        assertEquals(child, togglePlan(plans, "old", 100)!!.plans.last())
        val result = togglePlan(plans, "child", 100)!!
        assertEquals(old, result.plans.first())
        assertNull(result.parentTitle)
        assertEquals(191L, result.plans.last().updatedAt)
        val completedOld = old.copy(done = true, status = PlanStatus.COMPLETED, doneAt = 80)
        val reopened = togglePlan(listOf(completedOld, result.plans.last()), "child", 200)!!
        assertEquals(completedOld, reopened.plans.first())
        assertFalse(reopened.plans.last().isCompleted())
    }

    @Test fun deepReverseOrderedCascadeIsStackSafeAndPreservesEventOrder() {
        val rows = List(5000) { i -> row("$i", if (i == 0) null else (i - 1).toString()) }.reversed()
        val fromLeaf = togglePlan(rows, "4999", 50)!!
        assertEquals("4998", fromLeaf.parentTitle)
        assertEquals(rows.map { it.id }, fromLeaf.plans.map { it.id })
        assertTrue(fromLeaf.plans.all { it.done && it.doneAt == 50L && it.updatedAt == 50L })
        assertEquals(fromLeaf.plans, togglePlan(rows, "0", 50)!!.plans)
        val reopened = togglePlan(fromLeaf.plans, "4999", 50)!!
        assertTrue(reopened.plans.all { !it.done && it.doneAt == null && it.updatedAt == 51L })
    }

    @Test fun privateAndDeletedBranchesRemainUntouchedWhileDraftsBlockParentCompletion() {
        val root = row("r")
        val leaf = row("leaf", "r")
        val hidden = row("hidden", "r").copy(planGroup = "personal")
        val removed = row("gone", "r").copy(deletedAt = 10)
        val draft = row("draft", "r").copy(status = PlanStatus.IDEA)
        val rows = listOf(leaf, root, hidden, removed, draft)
        assertNull(togglePlan(rows, "gone", 60))
        val first = togglePlan(rows, "leaf", 60)!!
        assertNull(first.parentTitle)
        val last = togglePlan(first.plans, "draft", 70)!!
        assertEquals("r", last.parentTitle)
        assertEquals(listOf(hidden, removed), last.plans.subList(2, 4))
        assertEquals(60L, last.plans.first().doneAt)
        assertEquals(last.plans.subList(2, 4), togglePlan(rows, "r", 70)!!.plans.subList(2, 4))
    }
}
