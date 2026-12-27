package com.self.phonetodo.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    AMOLED,
}

@Serializable
data class FocusTracker(
    val dayKey: String = "",
    val todaySeconds: Long = 0,
    val monthKey: String = "",
    val monthSeconds: Long = 0,
    val runningStartedAt: Long? = null,
    val pointsPerMinute: Int = 1,
    val settledDays: List<String> = emptyList(),
)

@Serializable
data class AppSettings(
    val version: Int = 2,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultTimeZone: String = "Asia/Shanghai",
    val showDone: Boolean = false,
    val plansExpandSubplansByDefault: Boolean = false,
    val thoughtsExpandByDefault: Boolean = false,
    val journalsExpandByDefault: Boolean = false,
    // Persistent foreground service
    val keepAliveServiceEnabled: Boolean = true,
    // Top unlock banner settings (default cooldown 0s so every unlock triggers reliably)
    val unlockBannerEnabled: Boolean = false,
    val unlockBannerCooldownSeconds: Int = 0,
    val unlockBannerAutoDismissSeconds: Int = 5,
    val unlockBannerOpacity: Float = 0.96f,
    // Quiet hours for unlock banner
    val quietHoursEnabled: Boolean = false,
    val quietStartMinutes: Int = 23 * 60 + 30,
    val quietEndMinutes: Int = 7 * 60,
    // Digital awareness soft thresholds
    val dailyUnlockWarningThreshold: Int = 40,
    val dailyScreenMinutesWarningThreshold: Int = 180,
    // Memo tidy reminders
    val memoTidyEnabled: Boolean = true,
    val memoTidyThreshold: Int = 20,
    val memoTidyMaxDays: Int = 7,
    val memoLastRemindedDay: String = "",
    val focusTracker: FocusTracker = FocusTracker(),
    val reflectionReminderTime: String? = null,
    val reflectionRemindedOn: String? = null,
    val reflectionSnoozedUntilMs: Long? = null,
    val reflectionSnoozedDay: String? = null,
    val habitRemindedOn: Map<String, String> = emptyMap(),
    // Local meal reminders
    val mealBreakfastTime: String? = "08:00",
    val mealLunchTime: String? = "12:00",
    val mealDinnerTime: String? = "18:30",
    val mealRemindedOn: Map<String, String> = emptyMap(),
    val mealCardsShown: Map<String, String> = emptyMap(),
    val mealSkippedOn: Map<String, String> = emptyMap(),
    // Local opt-in only. Drive scope selection stays with the host.
    val dotInboxEnabled: Boolean = false,
) {
    fun mealReminderTime(type: MealType): String? = when (type) {
        MealType.BREAKFAST -> mealBreakfastTime
        MealType.LUNCH -> mealLunchTime
        MealType.DINNER -> mealDinnerTime
        MealType.SNACK -> null
    }

    fun hasAnyMealReminder(): Boolean =
        !mealBreakfastTime.isNullOrBlank() || !mealLunchTime.isNullOrBlank() || !mealDinnerTime.isNullOrBlank()
}
