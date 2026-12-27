package com.self.phonetodo.ui.shell

import com.self.phonetodo.ui.components.AddGlyph
import com.self.phonetodo.ui.reward.RollingPoints
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import com.self.phonetodo.ui.meals.MealPageTabs
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.ui.components.StudioSlidingSegmentedBar
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.studioColors

internal data class TopBarState(
    val currentTab: MainTab,
    val todayPendingCount: Int,
    val thisWeekCount: Int,
    val allPendingCount: Int,
    val todoPagerProgress: Float,
    val leafPlanCount: Int,
    val canAddPlanLeaf: Boolean,
    val mealCounts: List<Int>,
    val mealsPagerProgress: Float,
    val todayFormatted: String,
    val rewardBalance: Int,
    val addingTodo: Boolean = false,
)

@Composable
internal fun TodoMainTopBar(
    state: TopBarState,
    pluginMenu: @Composable () -> Unit,
    onOpenPluginSwitcher: () -> Unit,
    onSelectTodoRange: (Int) -> Unit,
    onAddTodo: () -> Unit,
    onAddTheme: () -> Unit,
    onAddPlan: () -> Unit,
    onSelectMealsTab: (Int) -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = MaterialTheme.studioColors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (state.currentTab == MainTab.MEALS) Modifier.heightIn(min = 44.dp) else Modifier.height(44.dp))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = studio.surfaceSubtle,
                border = BorderStroke(0.5.dp, colors.outlineVariant),
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) {
                        TodoHaptics.tap(view)
                        onOpenPluginSwitcher()
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Menu,
                        contentDescription = "切换插件",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            pluginMenu()
        }

        when (state.currentTab) {
            MainTab.TODOS -> {
                StudioSlidingSegmentedBar(
                    progress = state.todoPagerProgress,
                    tabs = listOf(
                        "今日" to state.todayPendingCount,
                        "周任务" to state.thisWeekCount,
                        "所有" to state.allPendingCount,
                    ),
                    onSelectTab = { idx ->
                        TodoHaptics.tick(view)
                        onSelectTodoRange(idx)
                    },
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            TodoHaptics.confirm(view)
                            onAddTodo()
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AddGlyph(state.addingTodo, "新建待办")
                    }
                }
            }

            MainTab.PLANS -> {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "规划",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                        maxLines = 1,
                    )
                    Text(
                        text = "${state.leafPlanCount}项",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = studio.surfaceSubtle,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                TodoHaptics.tick(view)
                                onAddTheme()
                            },
                    ) {
                        Text(
                            text = "+主题",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = studio.terracotta,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    if (state.canAddPlanLeaf) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    TodoHaptics.confirm(view)
                                    onAddPlan()
                                },
                        ) {
                            Text(
                                text = "+规划",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            MainTab.MEALS -> {
                MealPageTabs(state.mealsPagerProgress, state.mealCounts, Modifier.weight(1f)) { idx ->
                    TodoHaptics.tick(view)
                    onSelectMealsTab(idx)
                }
            }

            MainTab.THOUGHTS, MainTab.ARTICLES, MainTab.MORE -> {
                Text(
                    text = when (state.currentTab) {
                        MainTab.THOUGHTS -> "思考"
                        MainTab.ARTICLES -> "文章"
                        else -> "更多"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBackground,
                    modifier = Modifier.weight(1f),
                )
            }

            MainTab.REFLECTIONS -> {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "反思",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                        maxLines = 1,
                    )
                    Text(
                        text = state.todayFormatted,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { TodoHaptics.tap(view); onOpenStats() },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Rounded.BarChart, contentDescription = "用机节律统计", tint = colors.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
            }

            MainTab.REWARDS -> {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "积分",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBackground,
                        maxLines = 1,
                    )
                    RollingPoints(
                        value = state.rewardBalance, prefix = "余额 ", suffix = " 分",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { TodoHaptics.tap(view); onOpenStats() },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Rounded.BarChart, contentDescription = "用机节律统计", tint = colors.onSurfaceVariant, modifier = Modifier.size(19.dp))
                }
            }
        }

        IconButton(
            onClick = {
                TodoHaptics.tap(view)
                onOpenSettings()
            },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "插件设置",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
