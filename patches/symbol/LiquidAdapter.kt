/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Context
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.data.theme.model.LiquidKeyboard
import com.osfans.trime.ime.core.AutoScaleTextView
import splitties.dimensions.dp
import splitties.views.gravityCenter

class LiquidAdapter(
    private val scope: ThemeScope,
    private val onItemClick: LiquidKeyboard.KeyItem.(Int) -> Unit,
) : BaseQuickAdapter<LiquidKeyboard.KeyItem, LiquidAdapter.ViewHolder>() {
    /** 最近页定宽格，间距均匀。 */
    var fixedWidthCells: Boolean = false
    inner class ViewHolder(
        val ui: LiquidItemUi,
    ) : RecyclerView.ViewHolder(ui.root)

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder {
        val ui = LiquidItemUi(context, scope)
        ui.mainText.apply {
            scaleMode = AutoScaleTextView.Mode.Proportional
            gravity = gravityCenter
            updateLayoutParams {
                width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
            }
        }
        return ViewHolder(ui)
    }

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
        item: LiquidKeyboard.KeyItem?,
    ) {
        item ?: return
        holder.ui.refreshColors()
        val txt = item.text
        // 显示 label（altText）：数学/英文括号显示全角（），上屏仍是半角()，左右同高同基线
        val display = item.altText.ifEmpty { txt }
        val isYwz = txt.startsWith("(") && txt.length > 2
        val isWord = display.length > 1 && display.all { it.code < 128 }
        val core = display.replace("\uFE0F", "")
        val isSingle = core.codePointCount(0, core.length) == 1
        val isPinyin = core.length == 1 && core[0] in "āáǎàōóǒòēéěèīíǐìūúǔùǖǘǚǜêüńňㄚㄛㄜㄧㄨㄩㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ"
        val isUnitWord = txt in setOf("km", "cm", "mm", "kg", "mg", "mL", "㎡", "㎥")
        val isBracket = display in setOf("(", ")", "[", "]", "{", "}", "【", "】", "『", "』", "「", "」", "（", "）", "［", "］", "｛", "｝", "《", "》")
        val isQuote = display in setOf("“", "”", "‘", "’")
        val isSmallSign = display in setOf("°", "′", "″", "≌", "¹", "²", "³", "⁴", "⁵", "⁶", "⁷", "⁸", "⁹", "⁰",
            "₁", "₂", "₃", "₄", "₅", "₆", "₇", "₈", "₉", "₀")
        val isListNum = display.length == 1 && display[0].code in 0x2488..0x24B5 // ⒈-⒛ 与①同档
        val isEmoji = core.isNotEmpty() && core.codePointAt(0) > 0x2000 && !isPinyin &&
            core.codePointAt(0) !in 0x3000..0x30FF && core.codePointAt(0) !in 0x2400..0x24FF
        holder.ui.mainText.textSize = when {
            fixedWidthCells && isYwz -> 15f // 最近颜文字不再小一圈
            isYwz -> 14.5f
            isQuote -> 40f // 引号字形天生小要放大，但46太粗，收一档
            display in setOf("【", "】") -> 17f // 粗大收一档，与引号同收
            display == "破折" -> 16.5f // 双字标签收小，不贴右缘
            isBracket -> 25f
            display in setOf("¹","²","³") -> 23f // 上标不过大
            isSmallSign -> 30f // °′″≌上下标放大统一视觉
            isListNum -> 20f
            isUnitWord -> 19f
            display.length >= 7 && isWord -> 13f // https://不溢格
            isWord -> 16f
            txt == "@" -> 21f
            display in setOf("ㄚ","ㄛ","ㄜ","ㄧ") -> 19f // 末行大字收一档
            isPinyin -> 23f // 末行注音与声调同字号基线
            display.contains("\uFE0F") -> 25f
            isEmoji -> 26f
            !isSingle && display.all { it.code > 0x4E00 } -> 19f // 破折等双字词
            !isSingle -> 16f
            else -> 24f
        }
        // 基线补偿：『靠上、』靠下、引号靠上，拉回格中心
        holder.ui.mainText.translationY = holder.ui.ctx.dp(
            when (display) {
                "『", "「" -> 5
                "』", "」" -> -5
                "“", "”", "‘", "’" -> 6
                else -> 0
            },
        ).toFloat()
        // 颜文字格内留边：长串自动缩放进内边距，不贴格缘（末行最明显）
        val hPad = holder.ui.ctx.dp(if (isYwz) 7 else 2)
        holder.ui.mainText.setPadding(hPad, 0, hPad, 0)
        holder.ui.mainText.updateLayoutParams {
            width = android.view.ViewGroup.LayoutParams.MATCH_PARENT // 格宽由网格定列占满
        }
        holder.ui.mainText.text = display
        holder.ui.root.setOnClickListener {
            onItemClick.invoke(item, position)
        }
    }
}
