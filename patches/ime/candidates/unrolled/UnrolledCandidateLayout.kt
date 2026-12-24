// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.candidates.unrolled

import android.annotation.SuppressLint
import android.content.Context
import androidx.constraintlayout.widget.ConstraintLayout
import com.osfans.trime.R
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView

@SuppressLint("ViewConstructor")
class UnrolledCandidateLayout(
    context: Context,
    private val scope: ThemeScope,
) : ConstraintLayout(context) {
    private val theme: Theme
        get() = scope.theme

    val recyclerView =
        recyclerView {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarStyle = android.view.View.SCROLLBARS_INSIDE_OVERLAY
            // 细滚动条：2dp宽圆角thumb
            verticalScrollbarThumbDrawable = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(1).toFloat()
                // 深色浅灰滚动条，不再近黑隐形
                val bg = scope.colors.backColor
                val dark = (0.299 * android.graphics.Color.red(bg) +
                    0.587 * android.graphics.Color.green(bg) +
                    0.114 * android.graphics.Color.blue(bg)) < 128
                setColor(if (dark) 0x99C9CDD4.toInt() else 0x66000000)
                setSize(dp(2), dp(40))
            }
            isVerticalFadingEdgeEnabled = false // 末行不淡出悬空、顶部不透幽灵行
        }

    init {
        id = R.id.unrolled_candidate_view
        background =
            scope.decorDrawable(
                "candidate_background",
                "candidate_border_color",
                dp(theme.style.candidateBorder),
                dp(theme.style.candidateBorderRound),
            )

        // 高度占满键盘区：wrap 时列表超出容器、最后一行被底栏截断且滚不动。
        recyclerView.setPadding(dp(10), dp(8), dp(10), dp(8)) // 顶部留白，滚到底不透幽灵行 // 展开面板占满键盘区，不留160px空白
        recyclerView.clipToPadding = true
        add(
            recyclerView,
            lParams(matchParent, matchParent) {
                topOfParent()
                centerHorizontally()
            },
        )
    }

    fun resetPosition() {
        recyclerView.scrollToPosition(0)
    }

    /** Restyles the container background after a scheme switch. */
    fun refreshColors() {
        val bg = scope.colors.backColor
        val dark = (0.299 * android.graphics.Color.red(bg) +
            0.587 * android.graphics.Color.green(bg) +
            0.114 * android.graphics.Color.blue(bg)) < 128
        recyclerView.verticalScrollbarThumbDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(1).toFloat()
                setColor(if (dark) 0x99C9CDD4.toInt() else 0x66000000)
                setSize(dp(2), dp(40))
            }
        background =
            scope.decorDrawable(
                "candidate_background",
                "candidate_border_color",
                dp(theme.style.candidateBorder),
                dp(theme.style.candidateBorderRound),
            )
    }
}
