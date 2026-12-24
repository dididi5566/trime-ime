/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.widget.FrameLayout
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.symbol.SpacesItemDecoration
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.recyclerview.recyclerView

class ClipboardPageUi(override val ctx: Context, private val scope: ThemeScope) : Ui {
    val recyclerView = recyclerView {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = false // 末卡底不加白色渐变
        addItemDecoration(SpacesItemDecoration(dp(5))) // 卡间距约25px（上下各5dp+...）
        setPadding(dp(2), dp(6), dp(2), dp(6))
        clipToPadding = true // 第四卡顶边缝切干净，不画到底栏上
        setBackgroundColor(scope.colors.backColor)
    }

    override val root = view(::FrameLayout) {
        add(recyclerView, lParams(matchParent, matchParent))
    }
}
