package com.self.phonetodo.model

enum class MainTab {
    TODOS,
    PLANS,
    MEALS,
    REFLECTIONS,
    THOUGHTS,
    REWARDS,
    ARTICLES,
    MORE;

    val dockTab: MainTab
        get() = when (this) {
            TODOS, THOUGHTS -> this
            MORE, PLANS, MEALS, REFLECTIONS, REWARDS, ARTICLES -> MORE
        }
}
