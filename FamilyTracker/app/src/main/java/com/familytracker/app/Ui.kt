package com.familytracker.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Phone ki setting ke hisaab se dark/light colors */
class Pal(c: Context) {
    val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val bg = Color.parseColor(if (night) "#0F1115" else "#F4F6FA")
    val card = Color.parseColor(if (night) "#1A1D24" else "#FFFFFF")
    val text = Color.parseColor(if (night) "#EDEFF3" else "#14171C")
    val sub = Color.parseColor(if (night) "#9AA3B2" else "#5F6B7A")
    val field = Color.parseColor(if (night) "#242833" else "#EBEEF4")
    val accent = Color.parseColor("#3D7BFF")
    val ok = Color.parseColor("#22B573")
    val bad = Color.parseColor("#E5484D")
    val warn = Color.parseColor("#F5A524")
}

fun Context.rounded(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

fun Context.topRounded(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        val r = dp(radiusDp).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

fun Context.lpm(w: Int = -1, h: Int = -2, top: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

fun Context.label(t: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        text = t; textSize = sizeSp; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.pill(t: String, fill: Int, fg: Int, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = t; textSize = 15f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = rounded(fill, 14)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        isClickable = true
        setOnClickListener { onClick() }
    }

fun Context.cardBox(p: Pal): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(p.card, 18)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        elevation = dp(2).toFloat()
    }

fun Context.input(hintText: String, p: Pal, type: Int): EditText =
    EditText(this).apply {
        hint = hintText; inputType = type
        setTextColor(p.text); setHintTextColor(p.sub); textSize = 15f
        background = rounded(p.field, 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

fun Context.fab(emoji: String, p: Pal, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = emoji; textSize = 20f; gravity = Gravity.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.card) }
        elevation = dp(4).toFloat()
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { bottomMargin = dp(10) }
        isClickable = true
        setOnClickListener { onClick() }
    }
