package com.self.phonetodo.ui.reward

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.abs

// The shell suppresses animation for ledger snapshots originating outside its UI.
internal val LocalScoreMotion = compositionLocalOf { true }
internal val LocalAutoPointsEnabled = compositionLocalOf { false }

private data class Roll(val from: Int, val to: Int, val exitStart: Float = 0f) {
    val direction = to.compareTo(from).toFloat()
}

/** One clipped numeric slot. The labels stay still and accessibility gets only the actual value. */
@Composable
internal fun RollingPoints(
    value: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    prefix: String = "",
    suffix: String = "",
    signed: Boolean = false,
) {
    val measure = rememberTextMeasurer()
    val font = style.copy(fontFeatureSettings = "tnum")
    fun number(n: Int) = if (signed && n > 0) "+$n" else n.toString()
    fun layout(string: String) = measure.measure(string, style = font, softWrap = false, maxLines = 1)

    val animate = LocalScoreMotion.current
    var roll by remember { mutableStateOf(Roll(value, value)) }
    val phase = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value == roll.to) return@LaunchedEffect
        if (!animate) {
            roll = Roll(value, value)
            phase.snapTo(1f)
            return@LaunchedEffect
        }
        // Carry the closest visible figure through an interruption, never queue intermediate scores.
        val p = phase.value
        if (value == roll.from) {
            roll = Roll(roll.to, value)
            phase.snapTo(1f - p)
            phase.animateTo(1f, tween((185 * p).toInt().coerceAtLeast(1)))
            return@LaunchedEffect
        }
        val incoming = roll.direction * (1f - p)
        val outgoing = roll.exitStart * (1f - p) - roll.direction * p
        val next = if (abs(incoming) <= abs(outgoing)) Roll(roll.to, value, incoming)
            else Roll(roll.from, value, outgoing)
        phase.snapTo(0f)
        roll = next
        phase.animateTo(1f, tween(185))
    }
    val before = layout(number(roll.from))
    val after = layout(number(roll.to))
    val start = layout(prefix)
    val end = layout(suffix)
    val reference = layout(prefix + number(roll.to) + suffix)
    val digits = maxOf(layout("000").size.width, before.size.width, after.size.width)
    val width = start.size.width + digits + end.size.width
    val alignment = if (prefix.isEmpty() && suffix.isNotEmpty()) .85f else if (suffix.isEmpty()) 0f else .5f
    val height = reference.size.height
    val baseline = reference.firstBaseline
    val description = AnnotatedString(prefix + number(value) + suffix)
    val bounds = with(LocalDensity.current) { Modifier.size(width.toDp(), height.toDp()) }
    Canvas(modifier.then(bounds).semantics { text = description }) {
        if (size.width <= 0f || width == 0) return@Canvas
        val p = phase.value
        scale(minOf(1f, size.width / width), 1f, Offset.Zero) {
            if (prefix.isNotEmpty()) drawText(start, color, Offset(0f, baseline - start.firstBaseline))
            if (suffix.isNotEmpty()) drawText(end, color, Offset((width - end.size.width).toFloat(), baseline - end.firstBaseline))
            translate(left = start.size.width.toFloat()) {
                clipRect(0f, 0f, digits.toFloat(), height.toFloat()) {
                    if (p < 1f) {
                        val dy = roll.exitStart * (1f - p) - p * roll.direction
                        drawText(before, color, Offset((digits - before.size.width) * alignment, baseline - before.firstBaseline + dy * height))
                    }
                    val dy = roll.direction * (1f - p)
                    drawText(after, color, Offset((digits - after.size.width) * alignment, baseline - after.firstBaseline + dy * height))
                }
            }
        }
    }
}
