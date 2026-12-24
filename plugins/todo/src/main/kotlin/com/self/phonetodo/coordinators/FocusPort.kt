package com.self.phonetodo.coordinators

import android.app.Application
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.FocusTracker
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.UsageOverview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

internal interface FocusPort {
    val app: Application
    val state: StateFlow<FocusBook>
    val permissions: StateFlow<Permissions>
    val rewardData: StateFlow<RewardData>
    val localOverview: StateFlow<UsageOverview>
    val legacy: FocusTracker
    fun syncLabel(now: Long): String
    fun appLabel(pkg: String): String?
    fun protectedHandlers(): Set<String>
    fun eligible(pkg: String, protected: Set<String> = protectedHandlers()): Boolean

    fun registerFocusSurface(canAct: Boolean): () -> Unit
    fun refresh(collect: Boolean = false): Job
    fun tick()
    fun renewReminders()
    fun start(minutes: Int?, restrict: Boolean, rest: Boolean = false)
    fun extend(id: String, opId: String, minutes: Int)
    fun end(id: String)
    fun dismiss()

    fun setGlobalGuard(enabled: Boolean)
    fun preferences(edit: (Preferences) -> Preferences)
    fun goals(edit: (Goals) -> Goals)
    fun enterEntertainmentMode()
    fun exitEntertainmentMode()
    fun redeemPeacePlay(
        minutes: Int = DEFAULT_PEACE_MINUTES,
        nowMs: Long = System.currentTimeMillis(),
        enterImmediately: Boolean = true,
    ): Result<Long>
}
