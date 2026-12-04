package com.autobridge.emulator.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The glass look of the AutoBridge screens (navy, cyan accent), built in code: no XML layouts to drift from it. */
object Glass {
    val BG = Color.parseColor("#04070D")
    val TEXT = Color.parseColor("#EAF2FB")
    val TEXT2 = Color.parseColor("#D7E3F2")
    val MUTED = Color.parseColor("#9FB3C8")
    val ACCENT = Color.parseColor("#7DD3FC")
    val OK = Color.parseColor("#34D399")
    val WARN = Color.parseColor("#FBBF24")
    val BAD = Color.parseColor("#F87171")

    fun dp(c: Context, v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    fun bg(c: Context, radius: Float, fill: Int = 0x0EFFFFFF, stroke: Int = 0x1CFFFFFF): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(c, radius).toFloat()
            setColor(fill)
            setStroke(dp(c, 1f).coerceAtLeast(1), stroke)
        }

    fun card(c: Context, pad: Float = 22f): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = bg(c, 26f)
        val p = dp(c, pad)
        setPadding(p, p, p, p)
    }

    fun text(c: Context, s: CharSequence, sp: Float, color: Int = TEXT, bold: Boolean = false): TextView = TextView(c).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun button(c: Context, s: String, primary: Boolean, onClick: () -> Unit): TextView = text(c, s, if (primary) 17f else 16f,
        if (primary) Color.parseColor("#E0F2FE") else TEXT2, primary).apply {
        gravity = Gravity.CENTER
        minHeight = dp(c, 52f)
        val p = dp(c, 22f)
        setPadding(p, 0, p, 0)
        background = if (primary) bg(c, 16f, 0x1F7DD3FC, 0x737DD3FC) else bg(c, 16f, 0x0DFFFFFF, 0x24FFFFFF)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    fun chip(c: Context, s: String, selected: Boolean, onClick: () -> Unit): TextView = text(c, s, 15f, if (selected) TEXT else TEXT2, selected).apply {
        gravity = Gravity.CENTER
        minHeight = dp(c, 44f)
        val p = dp(c, 16f)
        setPadding(p, 0, p, 0)
        background = if (selected) bg(c, 22f, 0x297DD3FC, 0x8C7DD3FC.toInt()) else bg(c, 22f, 0x0DFFFFFF, 0x24FFFFFF)
        setOnClickListener { onClick() }
    }

    fun pill(c: Context): TextView = text(c, "", 14f, TEXT2).apply {
        val h = dp(c, 14f)
        setPadding(h, dp(c, 7f), h, dp(c, 7f))
        background = bg(c, 20f, 0x8C04070D.toInt(), 0x24FFFFFF)
    }

    fun dot(c: Context, color: Int): View = View(c).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(c, 10f), dp(c, 10f)).apply { marginEnd = dp(c, 8f); gravity = Gravity.CENTER_VERTICAL }
    }

    fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight)
}
