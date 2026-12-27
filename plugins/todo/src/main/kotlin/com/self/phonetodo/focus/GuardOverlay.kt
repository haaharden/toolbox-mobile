package com.self.phonetodo.focus

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.view.WindowManager
import android.widget.*
import com.self.phonetodo.data.label
import com.self.phonetodo.domain.MealRequest
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.ThemeMode

internal class GuardOverlay(
    private val repo: FocusRepository, val pkg: String, val surface: Surface,
    val meal: MealRequest?, private val gate: Gate?, private val round: Round?,
    private val mode: ThemeMode, private val valid: () -> Boolean,
    private val finish: () -> Unit, private val photo: (MealRequest) -> Unit,
    private val skip: (MealRequest) -> Unit, private val drawn: () -> Unit,
) {
    private val app = repo.app
    private val windows = app.getSystemService(WindowManager::class.java)
    private val dark = when (mode) {
        ThemeMode.SYSTEM -> app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        ThemeMode.LIGHT -> false
        else -> true
    }
    private val paper = if (dark) "#242120" else "#FFFAF5"
    private val ink = if (dark) "#FFF5EE" else "#30231D"
    private val secondary = if (dark) "#D0BFB4" else "#705C50"
    private val soft = if (dark) "#423731" else "#F4E9E1"
    private val accent = if (dark) "#FFAB88" else "#A5472C"
    private val onAccent = if (dark) "#422012" else "#FFFFFF"
    private val root = FrameLayout(app)
    private val card = column()
    private var mealBlock: LinearLayout? = null
    private var detail: TextView? = null
    private var opened = 0L
    private var attached = false
    private val isApp get() = surface == Surface.APP
    private fun dp(v: Int) = (v * app.resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL }
    private fun rounded(color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(radius).toFloat()
    }

    private fun line(text: String, size: Int, color: String = ink, bold: Boolean = false) = TextView(app).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(dp(2), dp(2), dp(2), dp(5))
    }

    private fun active() = attached && opened > 0 && System.currentTimeMillis() - opened >= 200 && valid()

    private fun LinearLayout.button(
        title: String, bg: String = soft, fg: String = ink, action: () -> Unit,
    ) = Button(app).also { btn ->
        btn.isAllCaps = false
        btn.textSize = 15f
        btn.text = title
        btn.setTextColor(Color.parseColor(fg))
        btn.minHeight = dp(46)
        btn.minimumHeight = dp(46)
        btn.setPadding(dp(8), dp(9), dp(8), dp(9))
        btn.background = rounded(bg, 13)
        btn.stateListAnimator = null
        btn.setOnClickListener { if (active()) action() }
        addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    fun show() {
        val metrics = app.resources.displayMetrics
        card.setPadding(dp(18), dp(18), dp(18), dp(18))
        card.background = rounded(paper, 24)
        card.isClickable = true
        val head = column()
        val actions = column()
        if (meal != null) {
            head.addView(line(meal.slot.type.label + if (isApp) "  ·  应用已暂停" else "", 14, accent, true))
            head.addView(line(if (meal.cards.isEmpty()) "吃饭前，拍张照吧" else "已记下这餐，补张照片？", 21, bold = true))
            if (meal.notes.isNotEmpty()) {
                val list = column()
                meal.notes.forEach { list.addView(line("•  $it", 16)) }
                head.addView(ScrollView(app).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            }
            head.button(meal.action, accent, onAccent) { photo(meal) }
            card.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            mealBlock = head
        }
        if (surface == Surface.MEAL) {
            actions.button("先不拍") { skip(requireNotNull(meal)) }
        } else {
            val appName = app.label(pkg) ?: pkg.substringAfterLast('.')
            val protection = requireNotNull(gate)
            val title = if (protection.mode == "schedule") "定时保护中" else "专注进行中"
            actions.addView(line("$title ·「$appName」", if (meal == null) 21 else 16, bold = true).apply {
                if (meal != null) setPadding(0, dp(14), 0, dp(4))
            })
            if (round != null && protection.mode == round.id) {
                detail = line("", 13, secondary).also { actions.addView(it) }
            }
            actions.button(
                "返回桌面",
                if (meal == null) accent else soft,
                if (meal == null) onAccent else ink,
            ) {
                val service = GuardService.instance ?: return@button
                finish()
                if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) repo.decision(pkg, true)
            }
            actions.button("临时使用 $GUARD_PASS_MINUTES 分钟") {
                finish()
                repo.decision(pkg, false)
                repo.pass(pkg, protection)
            }
            if (round != null && protection.mode == round.id) {
                actions.button("结束本轮专注") {
                    finish()
                    repo.decision(pkg, false)
                    repo.end(round.id)
                    repo.recordFocusReturn()
                }
            } else {
                actions.button("暂停应用保护 30 分钟") {
                    finish()
                    repo.preferences { it.copy(pausedUntil = System.currentTimeMillis() + 30 * MINUTE) }
                }
            }
        }
        card.addView(actions)
        val width = minOf(dp(380), metrics.widthPixels - dp(24))
        root.apply {
            setBackgroundColor(Color.parseColor("#A618120E"))
            isClickable = true
            setPadding(dp(12), dp(26), dp(12), dp(26))
            val body = if (metrics.heightPixels < dp(540) || app.resources.configuration.fontScale > 1.2f) {
                mealBlock?.let { it.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(226)) }
                ScrollView(app).apply { addView(card) }
            } else card
            addView(body, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.CENTER))
        }
        val params = WindowManager.LayoutParams(
            MATCH_PARENT, MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER; title = "Toolbox · ${surface.name}" }
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                if (!attached || !valid()) {
                    root.post { if (attached) finish() }
                    return false
                }
                opened = System.currentTimeMillis()
                tick(opened)
                root.postOnAnimation { if (attached && root.isShown && valid()) drawn() }
                return true
            }
        })
        windows.addView(root, params)
        attached = true
    }

    fun expireMeal() {
        mealBlock?.visibility = View.INVISIBLE
    }

    fun tick(now: Long) {
        if (opened == 0L) return
        if (round != null && gate?.mode == round.id) {
            val label = if (round.countingUp) "本轮限制还剩" else "剩余"
            val value = "已用 ${duration(now - round.startedAt)} · $label ${duration(round.endsAt - now)}"
            if (detail?.text != value) detail?.text = value
        }
    }

    fun hide() {
        if (attached) {
            attached = false
            runCatching { windows.removeViewImmediate(root) }
        }
    }
}
