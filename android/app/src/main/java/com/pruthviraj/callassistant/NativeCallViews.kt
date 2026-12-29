package com.pruthviraj.callassistant

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

internal object NativeCallViews {
    val background = Color.rgb(20, 21, 22)
    val text = Color.rgb(242, 241, 237)
    val secondary = Color.rgb(180, 181, 177)
    val surface = Color.rgb(43, 45, 46)
    val positive = Color.rgb(47, 92, 63)
    val negative = Color.rgb(122, 49, 49)

    fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    fun Activity.callPage(): LinearLayout {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(NativeCallViews.background)
            isFillViewport = true
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
        }
        scroll.addView(content)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
        setContentView(scroll)
        ViewCompat.requestApplyInsets(scroll)
        return content
    }

    fun LinearLayout.label(value: CharSequence, size: Float, prominent: Boolean = false): TextView {
        return TextView(context).apply {
            text = value
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(if (prominent) NativeCallViews.text else secondary)
            if (prominent) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(10) })
        }
    }

    fun LinearLayout.row(): LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        orientation = LinearLayout.HORIZONTAL
        this@row.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    fun LinearLayout.control(
        value: String,
        tone: Int = surface,
        action: (View) -> Unit,
    ): Button {
        return Button(context).apply {
            text = value
            isAllCaps = false
            textSize = 16f
            minHeight = context.dp(52)
            setTextColor(NativeCallViews.text)
            backgroundTintList = ColorStateList.valueOf(tone)
            setOnClickListener { action(it) }
            val params = if (this@control.orientation == LinearLayout.HORIZONTAL) {
                LinearLayout.LayoutParams(0, -2, 1f)
            } else {
                LinearLayout.LayoutParams(-1, -2)
            }
            params.setMargins(context.dp(3), context.dp(3), context.dp(3), context.dp(3))
            addView(this, params)
        }
    }

    fun LinearLayout.keypad(onKey: (Char) -> Unit) {
        listOf("123", "456", "789", "*0#").forEach { keys ->
            val row = row()
            keys.forEach { key -> row.control(key.toString()) { onKey(key) } }
        }
    }

    fun Context.fieldBackground(): GradientDrawable = GradientDrawable().apply {
        setColor(surface)
        cornerRadius = dp(12).toFloat()
    }

}
