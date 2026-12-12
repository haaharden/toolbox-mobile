package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

class SettingsRepository internal constructor(dataDir: File) {
    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val store = DurableJsonFile(File(dataDir.apply { mkdirs() }, "settings.json"), json, AppSettings.serializer())

    private val _settings = MutableStateFlow(store.load() ?: AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        synchronized(lock) {
            val current = _settings.value
            val next = transform(current)
            if (next == _settings.value) return next
            store.write(next)
            _settings.value = next
            return next
        }
    }

    fun setReflectionReminder(
        time: String?,
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    ) = update { current ->
        val future = time?.let { runCatching { java.time.LocalTime.parse(it) > now.toLocalTime() }.getOrDefault(false) } ?: false
        val rearm =
            current.reflectionReminderTime != time &&
                future &&
                current.reflectionRemindedOn == now.toLocalDate().toString()
        current.copy(
            reflectionReminderTime = time,
            reflectionRemindedOn = if (rearm) null else current.reflectionRemindedOn,
        )
    }

    /**
     * Rearms device-local `reflectionRemindedOn` when `journals.reflectionReminderTime` changes
     * (either locally or via Drive sync) to a new, still-future time today.
     */
    fun rearmReflectionIfFuture(
        previousTime: String?,
        nextTime: String?,
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    ) = update { current ->
        val today = now.toLocalDate().toString()
        val future = nextTime?.let {
            runCatching { java.time.LocalTime.parse(it) > now.toLocalTime() }.getOrDefault(false)
        } ?: false
        val rearm = previousTime != nextTime && future && current.reflectionRemindedOn == today
        if (rearm) current.copy(reflectionRemindedOn = null) else current
    }

    fun setMealReminder(
        mealType: com.self.phonetodo.model.MealType,
        time: String?,
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    ): AppSettings {
        if (mealType == com.self.phonetodo.model.MealType.SNACK) return _settings.value
        val normalized = time?.trim()?.takeIf { it.isNotEmpty() }
        return update { current ->
            val previousTime = current.mealReminderTime(mealType)
            val future = normalized?.let {
                runCatching { java.time.LocalTime.parse(it) > now.toLocalTime() }.getOrDefault(false)
            } ?: false
            val today = now.toLocalDate().toString()
            val remindedToday = current.mealRemindedOn[mealType.key]?.substringBefore('@') == today
            val rearm = previousTime != normalized && future && remindedToday
            val nextRemindedOn = if (rearm) current.mealRemindedOn - mealType.key else current.mealRemindedOn
            when (mealType) {
                com.self.phonetodo.model.MealType.BREAKFAST -> current.copy(
                    mealBreakfastTime = normalized,
                    mealRemindedOn = nextRemindedOn,
                )
                com.self.phonetodo.model.MealType.LUNCH -> current.copy(
                    mealLunchTime = normalized,
                    mealRemindedOn = nextRemindedOn,
                )
                com.self.phonetodo.model.MealType.DINNER -> current.copy(
                    mealDinnerTime = normalized,
                    mealRemindedOn = nextRemindedOn,
                )
                com.self.phonetodo.model.MealType.SNACK -> current
            }
        }
    }

    fun updateFocus(
        rewards: RewardRepository,
        now: Long = System.currentTimeMillis(),
        edit: (com.self.phonetodo.model.FocusTracker) -> com.self.phonetodo.model.FocusTracker = {
            it
        },
    ) {
        update { settings ->
            val tracker =
                com.self.phonetodo.domain.FocusClock.rollover(
                    settings.focusTracker,
                    now,
                    java.time.ZoneId.systemDefault(),
                ) { day, points ->
                    rewards.applyEvents(
                        listOf(
                            PointEvent(
                                "",
                                day,
                                "每日专注兑换",
                                points,
                                true,
                                source = "focus-daily:$day",
                                onceIncludingRevoked = true,
                            )
                        ),
                        now,
                    )
                }
            settings.copy(focusTracker = edit(tracker))
        }
    }
}
