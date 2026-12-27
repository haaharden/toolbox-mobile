package com.self.phonetodo.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.self.phonetodo.model.MainTab
import com.self.phonetodo.ui.components.TodoMotion
import com.self.phonetodo.ui.theme.studioColors

@Composable
internal fun AppleFloatingDock(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    dockWidth: Dp = 360.dp,
    modifier: Modifier = Modifier,
) {
    val studio = MaterialTheme.studioColors
    val density = LocalDensity.current
    val tabs = remember {
        listOf(
            MainTab.TODOS to "今天",
            MainTab.THOUGHTS to "思考",
            MainTab.MORE to "更多",
        )
    }
    val selectedTab = currentTab.dockTab
    val selectedIdx = tabs.indexOfFirst { it.first == selectedTab }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, studio.hairlineStrong),
        shadowElevation = if (studio.isDark) 0.dp else 6.dp,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .padding(4.dp)
                .width((dockWidth - 8.dp).coerceAtLeast(264.dp))
                .height(44.dp),
        ) {
            val segmentWidth = maxWidth / tabs.size
            val segmentWidthPx = with(density) { segmentWidth.toPx() }
            val thumbTranslationX by animateFloatAsState(
                targetValue = selectedIdx.toFloat(),
                animationSpec = TodoMotion.Settle,
                label = "dockThumbTranslationX",
            )

            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = thumbTranslationX * segmentWidthPx }
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { (tab, label) ->
                    val selected = selectedTab == tab
                    val textColor by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "dockLabelColor",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(24.dp))
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelectTab(tab) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
