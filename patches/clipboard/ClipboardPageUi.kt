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
        addItemDecoration(SpacesItemDecoration(dp(4)))
        setPadding(dp(0), dp(10), dp(0), dp(10)) // 外层已有键盘边距20dp，内层再加16会双重挤窄（原图卡片边距约42px）
        clipToPadding = false
        setBackgroundColor(scope.colors.backColor)
    }

    override val root = view(::FrameLayout) {
        add(recyclerView, lParams(matchParent, matchParent))
    }
}
