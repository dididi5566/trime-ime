package com.osfans.trime.ime.clipboard

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ThemeScope
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/**
 * 剪贴板/常用语页顶部：左下箭头圆钮返回、中间胶囊双标签、右加号圆钮。
 * 工具栏剪刀进来：剪贴板+常用语双标签；底栏右进来：只有常用语一个标签。
 */
class ClipboardTitleUi(override val ctx: Context, private val scope: ThemeScope) : Ui {
    val backButton = circleButton("⌄").apply { contentDescription = "返回键盘" }
    val addButton = circleButton("⊕").apply { contentDescription = "添加" }

    var onTabSelected: ((Int) -> Unit)? = null

    private fun circleButton(text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(scope.colors.keyTextColor)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(scope.colors.keyBackColor)
        }
        layoutParams = LinearLayout.LayoutParams(ctx.dp(36), ctx.dp(36))
    }

    private fun tabView(label: String, index: Int) = TextView(ctx).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setPadding(ctx.dp(18), ctx.dp(7), ctx.dp(18), ctx.dp(7))
        setOnClickListener { onTabSelected?.invoke(index) }
    }

    val clipboardTab = tabView("剪贴板", 0)
    val phrasesTab = tabView("常用语", 1)

    /** phrasesOnly=true 时胶囊里只有常用语（底栏右入口）。 */
    fun setTabs(phrasesOnly: Boolean, selected: Int) {
        clipboardTab.visibility = if (phrasesOnly) View.GONE else View.VISIBLE
        fun style(tab: TextView, on: Boolean) {
            tab.setTextColor(scope.colors.keyTextColor)
            tab.background = if (on) GradientDrawable().apply {
                cornerRadius = ctx.dp(20).toFloat()
                setColor(scope.colors.keyBackColor)
            } else null
            tab.alpha = if (on) 1f else 0.55f
        }
        style(clipboardTab, selected == 0)
        style(phrasesTab, selected == 1)
    }

    override val root = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(scope.colors.backColor)
        setPadding(ctx.dp(16), ctx.dp(4), ctx.dp(16), ctx.dp(4))
        addView(backButton)
        // 胶囊按内容宽居中：单标签时不再拉满整行只剩中间一小块白。
        addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        addView(
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = ctx.dp(24).toFloat()
                    setColor(scope.colors.offKeyBackColor)
                }
                setPadding(ctx.dp(6), ctx.dp(5), ctx.dp(6), ctx.dp(5))
                addView(clipboardTab)
                addView(phrasesTab)
            },
        )
        addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        addView(addButton)
    }
}
