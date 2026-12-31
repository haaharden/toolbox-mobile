package com.self.toolbox

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Floating top alarm card shown over other apps when the screen is unlocked and the user has
 * granted optional overlay permission (SYSTEM_ALERT_WINDOW). Eliminates pulling down the
 * notification shade even on OEM ROMs that suppress Heads-Up banners.
 */
internal class StrongAlarmOverlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: View? = null

    fun canShowUnlocked(app: ToolboxApplication): Boolean {
        if (app.appInForeground) return false
        if (!app.alarms.overlayPopupEnabled || !Settings.canDrawOverlays(context)) return false
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isKeyguardLocked
    }

    fun showOrUpdate(
        batch: RingBatch,
        onCompleteAll: () -> Unit,
        onSnooze: () -> Unit,
        onStop: () -> Unit,
        onOpenFull: () -> Unit,
    ) {
        dismiss()
        val view = buildCard(batch, onCompleteAll, onSnooze, onStop, onOpenFull)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }
        runCatching {
            wm.addView(view, params)
            view.alpha = 0f
            view.translationY = -dp(24).toFloat()
            view.animate().alpha(1f).translationY(0f).setDuration(180L).start()
            root = view
        }
    }

    fun dismiss() {
        val current = root ?: return
        root = null
        runCatching { wm.removeViewImmediate(current) }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun buildCard(
        batch: RingBatch,
        onCompleteAll: () -> Unit,
        onSnooze: () -> Unit,
        onStop: () -> Unit,
        onOpenFull: () -> Unit,
    ): View {
        val outer = FrameLayout(context).apply {
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#F51C1B19"))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(2), Color.parseColor("#E18767"))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = dp(12).toFloat()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        // Top badge row (tappable to expand full alarm screen)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { onOpenFull() }
        }
        val single = batch.tasks.singleOrNull()
        val subtitle = buildString {
            append("⏰ ")
            append(batch.title)
            if (single != null) {
                val meta = listOfNotNull(single.repeatLabel, single.clockText.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (meta.isNotBlank()) append(" · ").append(meta)
            }
        }
        val badgeText = TextView(context).apply {
            text = subtitle
            setTextColor(Color.parseColor("#E18767"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val expandHint = TextView(context).apply {
            text = if (batch.tasks.size > 1) "逐项处理 ↗" else "展开 ↗"
            setTextColor(Color.parseColor("#A8A298"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(8), dp(2), 0, dp(2))
        }
        header.addView(badgeText)
        header.addView(expandHint)
        card.addView(header)

        // Task title(s)
        val summaryText = if (single != null) {
            single.text
        } else {
            batch.tasks.take(3).joinToString("\n") { "• " + it.text.take(40) } +
                if (batch.tasks.size > 3) "\n… 等 ${batch.tasks.size} 项" else ""
        }
        val titleView = TextView(context).apply {
            text = summaryText
            setTextColor(Color.parseColor("#F4F1EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (single != null) 16.5f else 14.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = if (single != null) 2 else 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, dp(12))
            setOnClickListener { onOpenFull() }
        }
        card.addView(titleView)

        // Primary action button: Complete & auto-schedule next
        val primaryBtn = makeButton(
            label = batch.primaryCompleteLabel,
            bgColor = Color.parseColor("#E18767"),
            textColor = Color.parseColor("#181310"),
            bold = true,
            strokeColor = null,
            onClick = onCompleteAll,
        )
        card.addView(primaryBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // Secondary row: Snooze 10m + Stop only
        val subRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val snoozeBtn = makeButton(
            label = "推迟 10 分钟",
            bgColor = Color.parseColor("#2A2825"),
            textColor = Color.parseColor("#F4F1EA"),
            bold = false,
            strokeColor = Color.parseColor("#3D3A35"),
            onClick = onSnooze,
        )
        val stopBtn = makeButton(
            label = "仅停响",
            bgColor = Color.TRANSPARENT,
            textColor = Color.parseColor("#B5AFA5"),
            bold = false,
            strokeColor = Color.parseColor("#35322E"),
            onClick = onStop,
        )
        val snoozeLp = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) }
        val stopLp = LinearLayout.LayoutParams(0, dp(38), 1f)
        subRow.addView(snoozeBtn, snoozeLp)
        subRow.addView(stopBtn, stopLp)
        card.addView(subRow)

        outer.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        return outer
    }

    private fun makeButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        bold: Boolean,
        strokeColor: Int?,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(null, if (bold) Typeface.BOLD else Typeface.NORMAL)
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(12), 0, dp(12), 0)
        stateListAnimator = null
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(12).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
        setOnClickListener { onClick() }
    }
}
