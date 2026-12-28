package com.self.toolbox.editor

import androidx.compose.ui.draw.drawBehind
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Controller exposed by [EditorSheetContainer] so child editors can trigger keyboard dismissal
 * or animated close (discard/delete/save) using the exact same lifecycle without duplicating
 * scrim, drag-handle, or animation plumbing.
 */
class EditorSheetController internal constructor(
    private val hideKeyboardAction: () -> Unit,
    private val closeAnimatedAction: (afterClose: () -> Unit) -> Unit,
    private val isClosingProvider: () -> Boolean,
    private val sheetHeightProvider: () -> Float,
) {
    val isClosing: Boolean get() = isClosingProvider()
    val sheetHeightPx: Float get() = sheetHeightProvider()

    fun hideKeyboard() = hideKeyboardAction()

    /** Runs the exit slide animation once, then invokes [afterClose] to unmount the sheet. */
    fun closeWithAnimation(afterClose: () -> Unit) = closeAnimatedAction(afterClose)
}

/**
 * Single shared in-window bottom editor sheet container used across Todo, Plan, Thought, Journal & Reward editors.
 *
 * Key guarantees:
 * 1. Tapping the dimmed backdrop uses standard [Modifier.clickable] (never stale `pointerInput(Unit)`).
 * 2. [onAutoSaveAndClose] is invoked synchronously on tap-outside, swipe-down, or Back so edits
 *    can be persisted BEFORE the exit animation finishes.
 * 3. Smooth synchronous drag offset with zero coroutine-snap race and zero dismiss overshoot.
 * 4. Taps on empty whitespace inside the sheet hide the keyboard via `detectTapGestures` without
 *    polluting accessibility semantics on the whole sheet container.
 */
@Composable
fun EditorSheetContainer(
    topInsetPadding: Dp = 80.dp,
    initialHeightDp: Dp = 600.dp,
    extraTranslationYPx: Float = 0f,
    surfaceModifier: Modifier = Modifier,
    onSheetHeightChanged: (Float) -> Unit = {},
    onBack: (() -> Unit)? = null,
    onAutoSaveAndClose: (EditorSheetController) -> Unit,
    headerContent: @Composable ColumnScope.(EditorSheetController) -> Unit,
    bodyContent: @Composable ColumnScope.(EditorSheetController) -> Unit,
    footerContent: (@Composable ColumnScope.(EditorSheetController) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val rootView = LocalView.current
    val isPreview = LocalInspectionMode.current
    val studio = MaterialTheme.studioColors

    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val imm = rootView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
    }

    val enterProgress = remember { Animatable(if (isPreview) 1f else 0f) }
    var currentDragPx by remember { mutableFloatStateOf(0f) }
    var bounceJob by remember { mutableStateOf<Job?>(null) }
    var sheetHeightPx by remember { mutableFloatStateOf(with(density) { initialHeightDp.toPx() }) }
    var isClosing by remember { mutableStateOf(false) }

    LaunchedEffect(isPreview) {
        if (!isPreview) {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 185, easing = FastOutSlowInEasing),
            )
        }
    }

    fun closeWithAnimation(afterClose: () -> Unit) {
        if (isClosing) return
        isClosing = true
        bounceJob?.cancel()
        hideKeyboard()
        val h = sheetHeightPx.coerceAtLeast(1f)
        val remainingFrac = (enterProgress.value - currentDragPx / h).coerceIn(0f, 1f)
        val durationMs = (130f * remainingFrac).toInt().coerceIn(70, 130)
        scope.launch {
            // Keep the released drag offset. Only fade and settle the last few dp.
            enterProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
            )
            afterClose()
        }
    }

    val controller = remember {
        EditorSheetController(
            hideKeyboardAction = { hideKeyboard() },
            closeAnimatedAction = { after -> closeWithAnimation(after) },
            isClosingProvider = { isClosing },
            sheetHeightProvider = { sheetHeightPx },
        )
    }

    val latestAutoSave by rememberUpdatedState(onAutoSaveAndClose)
    val latestBack by rememberUpdatedState(onBack)
    var saveFailed by remember { mutableStateOf(false) }
    fun tryDismiss(back: Boolean = false) {
        if (isClosing) return
        try {
            if (back && latestBack != null) latestBack?.invoke() else latestAutoSave(controller)
        } catch (_: Exception) {
            currentDragPx = 0f
            saveFailed = true
        }
    }
    BackHandler(enabled = !isClosing) { tryDismiss(back = true) }

    val dismissThresholdPx = with(density) { 105.dp.toPx() }
    val handleDragState = rememberDraggableState { delta ->
        if (!isClosing) {
            bounceJob?.cancel()
            currentDragPx = (currentDragPx + delta).coerceAtLeast(0f)
        }
    }

    val maxScrim = if (studio.isDark) 0.56f else 0.36f

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-screen warm dimmed backdrop — standard clickable guarantees fresh onClick on every recomposition
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val dragFade = 1f - (currentDragPx / sheetHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    drawRect(studio.scrimBase, alpha = maxScrim * enterProgress.value * dragFade)
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = !isClosing,
                    onClick = { tryDismiss() },
                ),
        )

        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.5.dp, studio.hairlineStrong),
            tonalElevation = 0.dp,
            shadowElevation = if (studio.isDark) 0.dp else 12.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .statusBarsPadding()
                .padding(top = topInsetPadding)
                .fillMaxWidth()
                .then(surfaceModifier)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        val h = size.height.toFloat()
                        sheetHeightPx = h
                        onSheetHeightChanged(h)
                    }
                }
                .graphicsLayer {
                    alpha = enterProgress.value
                    translationY = (1f - enterProgress.value) * 10.dp.toPx() + currentDragPx + extraTranslationYPx
                }
                // Absorb unhandled taps on empty sheet whitespace & dismiss keyboard cleanly without a11y clickable role
                .pointerInput(Unit) {
                    detectTapGestures { hideKeyboard() }
                },
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Drag handle + swipe-down-to-auto-save header zone
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = handleDragState,
                            orientation = Orientation.Vertical,
                            onDragStarted = {
                                bounceJob?.cancel()
                                hideKeyboard()
                            },
                            onDragStopped = { velocity ->
                                if (currentDragPx > dismissThresholdPx || velocity > 900f) {
                                    tryDismiss()
                                } else if (currentDragPx > 0f) {
                                    val start = currentDragPx
                                    bounceJob?.cancel()
                                    bounceJob = scope.launch {
                                        animate(
                                            initialValue = start,
                                            targetValue = 0f,
                                            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
                                        ) { value, _ ->
                                            currentDragPx = value
                                        }
                                    }
                                }
                            },
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)),
                        )
                    }
                    headerContent(controller)
                }

                if (saveFailed) {
                    androidx.compose.material3.TextButton(onClick = { tryDismiss() }) {
                        androidx.compose.material3.Text("未保存，草稿已保留 · 重试", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (footerContent != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                    ) {
                        bodyContent(controller)
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .windowInsetsPadding(WindowInsets.navigationBars.exclude(WindowInsets.ime))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        footerContent(controller)
                    }
                } else {
                    bodyContent(controller)
                }
            }
        }
    }
}
