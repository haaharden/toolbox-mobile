package com.self.phonetodo.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.ui.components.AddGlyph
import com.self.phonetodo.ui.components.StudioSlidingSegmentedBar
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.meals.MealPageTabs
import com.self.phonetodo.ui.theme.studioColors

internal data class TopBarState(
    val currentTab: MainTab,
    val todayPendingCount: Int,
    val thisWeekCount: Int,
    val allPendingCount: Int,
    val todoPagerProgress: Float,
    val mealCounts: List<Int>,
    val mealsPagerProgress: Float,
    val addingTodo: Boolean = false,
)

@Composable
internal fun TodoMainTopBar(
    state: TopBarState,
    pluginMenu: @Composable () -> Unit,
    onOpenPluginSwitcher: () -> Unit,
    onSelectTodoRange: (Int) -> Unit,
    onAddTodo: () -> Unit,
    onAddPlan: () -> Unit,
    onSelectMealsTab: (Int) -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenArticles: () -> Unit,
    onOpenDot: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors
    val tab = state.currentTab

    fun tap(action: () -> Unit) {
        TodoHaptics.tap(view)
        action()
    }

    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            val target = if (maxWidth < 344.dp) 40.dp else 46.dp
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    IconButton({ tap(onOpenPluginSwitcher) }, Modifier.size(target)) {
                        Icon(Icons.Rounded.Menu, "切换插件", Modifier.size(20.dp), colors.onSurfaceVariant)
                    }
                    pluginMenu()
                }
                Text(
                    tab.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton({ tap(onOpenSearch) }, Modifier.size(target)) {
                    Icon(Icons.Rounded.Search, "全局搜索", Modifier.size(21.dp), colors.onSurfaceVariant)
                }
                if (tab != MainTab.ARTICLES) {
                    IconButton({ tap(onOpenArticles) }, Modifier.size(target)) {
                        Icon(Icons.Rounded.AutoStories, "文章", Modifier.size(20.dp), colors.onSurfaceVariant)
                    }
                }
                IconButton({ tap(onOpenDot) }, Modifier.size(target)) {
                    Text("Dot", style = MaterialTheme.typography.titleSmall, color = studio.terracotta,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (tab == MainTab.REFLECTIONS) {
                    IconButton({ tap(onOpenStats) }, Modifier.size(target)) {
                        Icon(Icons.Rounded.BarChart, "用机节律统计", Modifier.size(20.dp), colors.onSurfaceVariant)
                    }
                }
                IconButton({ tap(onOpenSettings) }, Modifier.size(target)) {
                    Icon(Icons.Rounded.Tune, "插件设置", Modifier.size(20.dp), colors.onSurfaceVariant)
                }
                if (tab == MainTab.TODOS || tab == MainTab.PLANS) {
                    val todo = tab == MainTab.TODOS
                    Surface(
                        onClick = {
                            TodoHaptics.confirm(view)
                            if (todo) onAddTodo() else onAddPlan()
                        },
                        modifier = Modifier.padding(end = 4.dp).size(36.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = colors.primary,
                        contentColor = colors.onPrimary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AddGlyph(todo && state.addingTodo, if (todo) "新建待办" else "新建规划")
                        }
                    }
                }
            }
        }
        when (tab) {
            MainTab.TODOS -> StudioSlidingSegmentedBar(
                progress = state.todoPagerProgress,
                tabs = listOf(
                    "今日" to state.todayPendingCount,
                    "周任务" to state.thisWeekCount,
                    "所有" to state.allPendingCount,
                ),
                onSelectTab = {
                    TodoHaptics.tick(view)
                    onSelectTodoRange(it)
                },
                compact = true,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            )
            MainTab.MEALS -> MealPageTabs(
                state.mealsPagerProgress, state.mealCounts, Modifier.padding(horizontal = 14.dp),
            ) {
                TodoHaptics.tick(view)
                onSelectMealsTab(it)
            }
            else -> Unit
        }
    }
}
