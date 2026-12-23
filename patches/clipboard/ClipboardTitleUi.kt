package com.osfans.trime.ime.clipboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ThemeScope
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/** 常用语页顶部：左下箭头圆钮、中间胶囊标签（只有常用语）、右加号圆钮。 */
class ClipboardTitleUi(override val ctx: Context, private val scope: ThemeScope) : Ui {
    val backButton = circleButton("⌄")
    val addButton = circleButton("⊕")

    private fun circleButton(text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(0xFF55565A.toInt())
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        layoutParams = LinearLayout.LayoutParams(ctx.dp(44), ctx.dp(44))
    }

    override val root = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0xFFEEEFF3.toInt())
        setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
        addView(backButton)
        addView(
            LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = ctx.dp(24).toFloat()
                    setColor(0xFFE2E4E9.toInt())
                }
                setPadding(ctx.dp(6), ctx.dp(5), ctx.dp(6), ctx.dp(5))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = ctx.dp(28)
                    marginEnd = ctx.dp(28)
                }
                addView(
                    TextView(ctx).apply {
                        text = "常用语"
                        textSize = 17f
                        gravity = Gravity.CENTER
                        setTextColor(0xFF333338.toInt())
                        background = GradientDrawable().apply {
                            cornerRadius = ctx.dp(20).toFloat()
                            setColor(Color.WHITE)
                        }
                        setPadding(ctx.dp(36), ctx.dp(8), ctx.dp(36), ctx.dp(8))
                    },
                )
            },
        )
        addView(addButton)
    }
}
