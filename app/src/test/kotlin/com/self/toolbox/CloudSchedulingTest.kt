package com.self.toolbox

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSchedulingTest {
    private val habits = CloudRow("habits", "习惯与反思", true, success = 10)
    private val todo = CloudRow("todo", "待办与积分", true, success = 10)
    private val meals = CloudRow("meals", "饮食", false)
    private val state = CloudState(connected = true, rows = listOf(habits, todo, meals))

    @Test fun identityLabelNeverPresentsVerificationCodeAsAnEmail() {
        val account = CloudState(connected = true, accountTag = "123456789a", accountEmail = "me@example.test")
        assertEquals("me@example.test", account.accountCaption())
        assertEquals("邮箱暂不可用", account.copy(accountEmail = null).accountCaption())
        assertEquals(null, account.copy(connected = false).accountCaption())
        assertEquals(null, account.authorizationExpired().accountCaption())
        assertEquals("未开启", account.shortStatus())
        assertEquals("待确认", account.copy(review = true).shortStatus())
        assertEquals("需登录", account.authorizationExpired().shortStatus())
    }

    @Test fun onlyEnabledEditsArePendingAndSeparateSyncDoesNotClearThem() {
        assertEquals(state, state.edited(setOf("meals")))
        val dirty = state.edited(setOf("habits", "todo", "retired"))
        assertEquals(setOf("habits", "todo"), dirty.changes)
        assertFalse(dirty.needsRetry)
        val started = dirty.starting(habits.id, habits.title)
        assertEquals(setOf("todo"), started.changes)
        val all = started.starting(todo.id, todo.title)
        assertTrue(all.changes.isEmpty())
        assertEquals(setOf("habits"), all.edited(setOf("habits")).changes)
    }

    @Test fun failedSyncSurfacesAffectedGroupEvenWithOtherPendingChanges() {
        val blocked = todo.copy(success = 0, error = "云端同步目录的位置已变")
        val result = state.copy(rows = listOf(habits, blocked, meals.copy(error = "已停用")))
        assertTrue(result.changes.isEmpty())
        assertTrue(result.needsRetry)
        assertEquals("待办与积分同步未完成", result.syncSummary())
        assertEquals(result.syncSummary(), result.edited(setOf("habits")).syncSummary())
        assertEquals("同步暂停", result.copy(error = "请重新登录").syncSummary())
        assertFalse(state.needsRetry)
    }

    @Test fun pendingDetailsDoNotReportBusinessDataFailureOrHideNewEdits() {
        val pending = todo.copy(detailsPending = true, detailError = "明细未更新")
        val result = state.copy(rows = listOf(habits, pending, meals.copy(detailsPending = true)))
        assertFalse(result.needsRetry)
        assertEquals(listOf(pending), result.pendingExports)
        assertEquals("数据已同步，云盘明细待更新", result.syncSummary())
        assertEquals("有更改待同步", result.edited(setOf("habits")).syncSummary())
    }

    @Test fun unavailableInboxAllowsCommittedBusinessDetailsToExport() {
        val pending = todo.copy(detailsPending = true, dotError = "收件箱读取失败")
        val result = state.copy(rows = listOf(habits, pending, meals))
        assertTrue(result.needsRetry)
        assertTrue(result.failed.isEmpty())
        assertEquals(listOf(pending), result.pendingExports)
        assertEquals("数据已同步，Dot 收件箱待重试", result.syncSummary())
        assertFalse(result.copy(rows = listOf(pending.copy(enabled = false))).needsRetry)
    }

    @Test fun connectedWithoutGroupsCanCheckIdentityAndExpirationClearsTheAddress() {
        assertFalse(CloudState().needsIdentity)
        val idle = CloudState(connected = true)
        assertTrue(idle.needsIdentity)
        val verified = idle.copy(accountEmail = "test@example.org")
        assertFalse(verified.needsIdentity)
        val expired = verified.authorizationExpired()
        assertNull(expired.accountEmail)
        assertFalse(expired.needsIdentity)
    }

    @Test fun anExpiredExportPausesRequestsWithoutLosingCommittedDataOrNewEdits() {
        val pending = todo.copy(detailsPending = true)
        val result = state.copy(rows = listOf(habits, pending)).edited(setOf("habits")).authorizationExpired()
        assertTrue(result.needsLogin)
        assertEquals("同步暂停", result.syncSummary())
        assertTrue(result.error!!.contains("重新连接"))
        assertEquals(listOf(pending), result.pendingExports)
        assertTrue(result.failed.isEmpty())
        assertEquals(setOf("habits"), result.changes)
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
