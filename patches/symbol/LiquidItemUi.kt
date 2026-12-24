/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Context
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.GestureFrame
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.setPaddingDp

class LiquidItemUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme

    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        textSize = 24f // 表情字形放大（固定栏另设16）
        typeface = theme.fonts.key
        setPaddingDp(6, 5, 6, 5)
        setTextColor(scope.colors.keyTextColor)
    }

    private val content = constraintLayout {
        background = null // 表情格不套白卡，照常用输入法平铺

        add(
            mainText,
            lParams(wrapContent, wrapContent) {
                centerInParent()
            },
        )
    }

    override val root = view(::GestureFrame) {
        minimumHeight = dp(47) // 4行整除网格区(201dp)，底部不露半行
        add(content, lParams(matchParent, matchParent))
    }

    var asKey: Boolean = false
        set(value) {
            field = value
            if (value) root.minimumHeight = 0 // 固定栏高46dp，不能被行高撑破
            refreshColors()
        }

    /** Restyles the item after a scheme switch. */
    fun refreshColors() {
        mainText.setTextColor(scope.colors.keyTextColor)
        content.background = if (asKey) {
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = ctx.dp(8).toFloat()
                setColor(scope.colors.keyBackColor)
            }
        } else {
            null
        }
    }
}
