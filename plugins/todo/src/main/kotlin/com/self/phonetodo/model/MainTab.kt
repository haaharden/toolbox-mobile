package com.self.phonetodo.model

enum class MainTab(val label: String) {
    TODOS("待办"),
    PLANS("规划"),
    THOUGHTS("思考"),
    FOCUS("专注"),
    REFLECTIONS("回顾"),
    MEALS("SIBO"),
    ARTICLES("文章");

    companion object {
        val dockTabs = listOf(TODOS, PLANS, THOUGHTS, FOCUS, REFLECTIONS, MEALS)
    }
}
