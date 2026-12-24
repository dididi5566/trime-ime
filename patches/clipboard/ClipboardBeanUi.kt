/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.text.TextUtils
import android.view.View
import com.osfans.trime.R
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import splitties.views.setPaddingDp

class ClipboardBeanUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme

    val textView =
        textView {
            minLines = 1
            maxLines = 4
            textSize = 16f
            typeface = theme.fonts.key
            setPaddingDp(18, 8, 52, 8)
            includeFontPadding = false
            gravity = android.view.Gravity.CENTER_VERTICAL
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(scope.colors.keyTextColor)
        }

    val pin =
        imageView {
            imageDrawable =
                drawable(R.drawable.ic_baseline_push_pin_24)!!.apply {
                    setTint(scope.colors.commentTextColor)
                    setAlpha(1f) // 置顶针看得清
                }
        }

    // 每条可见的操作入口（编辑/置顶/删除），不用靠长按猜
    val moreButton = textView {
        text = "⋯"; textSize = 20f; gravity = android.view.Gravity.CENTER
        contentDescription = "更多操作"
        setTextColor(scope.colors.commentTextColor)
    }

    val layout =
        constraintLayout {
            add(
                textView,
                lParams(matchParent, wrapContent) {
                    centerVertically()
                },
            )
            add(
                pin,
                lParams(dp(17), dp(17)) {
                    centerVertically()
                    endToStartOf(moreButton, dp(2))
                },
            )
            add(
                moreButton,
                lParams(dp(34), dp(40)) {
                    centerVertically()
                    endOfParent(dp(4))
                },
            )
        }

    override val root =
        GestureFrame(ctx).apply {
            isClickable = true
            minimumHeight = dp(58) // 卡高135px（原图5047）
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat() // 圆角约28px
                setColor(scope.colors.keyBackColor)
            }
            add(layout, lParams(matchParent, matchParent))
            layoutParams = lParams(matchParent, wrapContent)
        }

    fun setBean(
        text: String,
        pinned: Boolean,
    ) {
        textView.text = text
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
    }

    /** Restyles the row after a scheme switch. */
    fun refreshColors() {
        textView.setTextColor(scope.colors.keyTextColor)
        pin.drawable?.setTint(scope.colors.commentTextColor)
        moreButton.setTextColor(scope.colors.commentTextColor)
        root.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = ctx.dp(12f).toFloat()
            setColor(scope.colors.keyBackColor)
        }
    }
}
