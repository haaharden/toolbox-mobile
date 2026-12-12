package com.self.toolbox

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSchedulingTest {
    private val reader = CloudRow("reader", "阅读", true, success = 10)
    private val todo = CloudRow("todo", "待办与积分", true, success = 10)
    private val meals = CloudRow("meals", "饮食", false)
    private val state = CloudState(connected = true, rows = listOf(reader, todo, meals))

    @Test fun onlyEnabledEditsArePendingAndSeparateSyncDoesNotClearThem() {
        assertEquals(state, state.edited(setOf("meals")))
        val dirty = state.edited(setOf("reader", "todo", "habits"))
        assertEquals(setOf("reader", "todo"), dirty.changes)
        assertFalse(dirty.needsRetry)
        val reading = dirty.starting(reader.id, reader.title)
        assertEquals(setOf("todo"), reading.changes)
        val all = reading.starting(todo.id, todo.title)
        assertTrue(all.changes.isEmpty())
        assertEquals(setOf("reader"), all.edited(setOf("reader")).changes)
    }

    @Test fun failedMigrationSurfacesAffectedGroupEvenWithOtherPendingChanges() {
        val blocked = todo.copy(success = 0, migrating = true, error = "云端同步目录的位置已变")
        val result = state.copy(rows = listOf(reader, blocked, meals.copy(error = "已停用")))
        assertTrue(result.changes.isEmpty())
        assertTrue(result.needsRetry)
        assertEquals("待办与积分同步未完成", result.syncSummary())
        assertEquals(result.syncSummary(), result.edited(setOf("reader")).syncSummary())
        assertEquals("同步暂停", result.copy(error = "请重新登录").syncSummary())
        assertFalse(state.needsRetry)
    }

    @Test fun repeatedEditsAndSlowRetryCannotPostponeDueSync() = runTest {
        val times = mutableListOf<Long>()
        val queue = CloudScheduler(this, { currentTime }) { times.add(currentTime) }
        queue.schedule(30_000)
        queue.schedule(2500)
        repeat(4) {
            advanceTimeBy(500)
            queue.schedule(2500)
        }
        queue.schedule(30_000)
        advanceUntilIdle()
        assertEquals(listOf(2500L), times)
    }

    @Test fun queuedPassIsConsumedAtStartAndOneFollowUpSurvivesLongSync() = runTest {
        val gate = CompletableDeferred<Unit>()
        val running = CompletableDeferred<Unit>()
        var runs = 0
        lateinit var queue: CloudScheduler
        queue = CloudScheduler(this, { currentTime }) {
            gate.await()
            queue.clear(currentCoroutineContext().job)
            runs++
            running.await()
        }
        queue.schedule(800)
        advanceTimeBy(1200)
        queue.schedule(2500)
        advanceTimeBy(5000)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, runs)
        queue.schedule(2500)
        queue.schedule(30_000)
        running.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, runs)
        queue.schedule(2500)
        queue.clear()
        advanceUntilIdle()
        assertEquals(2, runs)
    }
}
