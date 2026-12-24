// SPDX-FileCopyrightText: 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.bar.ui

import android.content.Context
import android.view.View
import com.osfans.trime.R
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add

class CandidateUi(
    override val ctx: Context,
    private val scope: ThemeScope,
    private val compatView: View,
) : Ui {
    private val theme: Theme get() = scope.theme

    val unrollButton =
        ToolButton(ctx, R.drawable.ic_baseline_expand_more_24, scope).apply {
            visibility = View.INVISIBLE
            contentDescription = "展开候选"
        }

    override val root =
        ctx.constraintLayout {
            add(
                unrollButton,
                lParams(dp(26)) { // 展开箭头窄，候选填满到箭头边
                    centerVertically()
                    verticalBias = 0.85f // 箭头中心与候选中心y74对齐
                    endOfParent()
                },
            )
            add(
                compatView,
                lParams(0, dp(theme.style.candidateViewHeight - 10)) {
                    // 顶部14dp留给拼音行，候选下移，栏总高不变；高度必须给死，
                    // 只给 top 约束时 ConstraintLayout 把高度测成 0，候选全消失。
                    topOfParent(dp(12)) // 拼音标签与选中丸错开，不压丸上沿
                    startOfParent(dp(theme.style.candidatePadding / 2))
                    before(unrollButton)
                },
            )
        }

    /** Restyles the candidate bar after a scheme switch. */
    fun refreshColors() {
        unrollButton.refreshColors()
    }
}
