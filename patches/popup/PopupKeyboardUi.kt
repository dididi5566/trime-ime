/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.ime.popup

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.ViewOutlineProvider
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isVisible
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.AutoScaleTextView
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.keyboard.isIconFont
import com.osfans.trime.ime.keyboard.toIconName
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.gravityEnd
import splitties.views.gravityStart
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * @param ctx [Context]
 * @param scope [ThemeScope]
 * @param outerBounds bound [Rect] of [PopupDelegate] root view.
 * @param triggerBounds bound [Rect] of popup trigger view. Used to calculate free space of both sides and
 * determine column order. See [focusColumn] and [columnOrder].
 * @param onDismissSelf callback when popup keyboard wants to close
 * @param radius popup keyboard and key radius
 * @param keyWidth key width in popup keyboard
 * @param keyHeight key height in popup keyboard
 * @param popupHeight popup preview view height. Used to transform gesture coordinate from
 * trigger view to popup keyboard view. See [offsetX] and [offsetY].
 * @param keys character to commit when triggered
 * @param labels symbols to show on keys
 */
class PopupKeyboardUi(
    override val ctx: Context,
    scope: ThemeScope,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit = {},
    private val radius: Float,
    private val keyWidth: Int,
    private val keyHeight: Int,
    private val popupHeight: Int,
    private val keys: List<String>,
    private val labels: List<String>,
) : PopupContainerUi(ctx, scope, outerBounds, triggerBounds, onDismissSelf) {

    val theme: Theme get() = scope.theme

    inner class PopupKeyUi(val text: String) : Ui {
        override val ctx: Context = this@PopupKeyboardUi.ctx

        val textView = view(::AutoScaleTextView) {
            scaleMode = AutoScaleTextView.Mode.Proportional
            textSize = when {
                text in setOf("，", "。", "、", "；", "：", "·", ",", ".") ->
                    theme.style.popupTextSize * 1.7f // 高亮格标点放大居中
                text.length > 1 -> theme.style.popupTextSize * 0.95f // ……与?!同视觉中心
                else -> theme.style.popupTextSize
            }
            gravity = gravityCenter
            includeFontPadding = false
            setTextColor(scope.colors.popupTextColor)
            typeface = theme.fonts.popup
        }

        val imageView = view(::AppCompatImageView) {}

        override val root = frameLayout {
            add(
                textView,
                lParams {
                    gravity = gravityCenter
                },
            )
            add(
                imageView,
                lParams {
                    gravity = gravityCenter
                },
            )
        }

        init {
            if (text.isIconFont) {
                imageView.setImageDrawable(
                    IconicsDrawable(ctx, text.toIconName()).apply {
                        sizeDp = theme.style.popupTextSize.toInt()
                        colorFilter = PorterDuffColorFilter(scope.colors.popupTextColor, PorterDuff.Mode.SRC_IN)
                    },
                )
                imageView.isVisible = true
                textView.isVisible = false
            } else {
                textView.text = text
                // 逐字形对齐墨迹视觉中心（实测28图：·偏上、，偏下，；居中为基准）
                textView.translationY = if (text in setOf("……", "…")) {
                    -(ctx.dp(9) / 2).toFloat() // 视觉中心与?!对齐，不动
                } else {
                    -ctx.dp(
                        when (text) {
                            "·" -> 3 // 点墨迹偏上，少抬
                            "，", "," -> 11 // 逗号墨迹沉底，多抬
                            "、" -> 9
                            "：" -> 5
                            "。", "；", "." -> 7
                            else -> 0
                        },
                    ).toFloat()
                }
                textView.isVisible = true
                imageView.isVisible = false
            }
        }
    }

    private val inactiveBackground = GradientDrawable().apply {
        cornerRadius = radius
        setColor(popupSurfaceColor())
        setStroke(ctx.dp(1), scope.colors.keySymbolColor)
    }

    // 弹窗面与键面拉开一档：浅色纯白、深色比键面亮一档，靠阴影+描边分层
    private fun popupSurfaceColor(): Int {
        val bg = scope.colors.backColor
        val lum = 0.299 * android.graphics.Color.red(bg) +
            0.587 * android.graphics.Color.green(bg) +
            0.114 * android.graphics.Color.blue(bg)
        return if (lum > 128) 0xFFFFFFFF.toInt() else 0xFF3A3A42.toInt()
    }

    private val focusFill = GradientDrawable().apply {
        cornerRadius = radius
        setColor(scope.colors.hilitedPopupBackColor)
    }
    // 选中格内缩一圈再圆角，像小米版气泡里的小药丸，不整格糊满。
    private val focusBackground = InsetDrawable(focusFill, ctx.dp(3))

    private val rowCount: Int
    private val columnCount: Int

    // those 2 variables meas initial focus row/column during initialization
    private val focusRow: Int
    private val focusColumn: Int

    init {
        val keyCount: Float = keys.size.toFloat()
        rowCount = ceil(keyCount / 5).toInt()
        columnCount = (keyCount / rowCount).roundToInt()

        focusRow = 0
        focusColumn = calcInitialFocusedColumn(columnCount, keyWidth, outerBounds, triggerBounds)
    }

    /**
     * Offset on X axis made up of 2 parts:
     *  1. from trigger view bounds left to popup entry view left
     *  2. from left-most column to initial focused column
     *
     * Offset on Y axis made up of 2 parts as well:
     *  1. from trigger view top to popup entry view top
     *  2. from top-most row to initial focused row (bottom row)
     *
     * ```
     *                    c───┬───┬───┐
     *                    │   │ 4 │ 5 │
     *                 ┌─ ├───p───┼───┤ ─┐
     *   popupKeyHeight│  │ 3 │ 1 │ 2 │  │
     *                 └─ └───┼───┼───┘  │
     *                        │   │      │popupHeight
     *                 ┌───── │o─┐│      │
     *  bounds.height()│      ││a││      │
     *                 └───── └┴─┴┘ ─────┘
     * ```
     * o: trigger view top-left origin
     *
     * p: popup preview ([PopupEntryUi]) top-left origin
     *
     * c: container view top-left origin
     *
     * Applying only `1.` parts of both X and Y offset, the origin should transform from `o` to `p`.
     * `2.` parts of both offset transform it from `p` to `c`.
     */
    override val offsetX = ((triggerBounds.width() - keyWidth) / 2) - (keyWidth * focusColumn)
    override val offsetY = (triggerBounds.height() - popupHeight) - (keyHeight * (rowCount - 1))

    private val columnOrder = createColumnOrder(columnCount, focusColumn)

    /**
     * row with smaller index displays at bottom.
     * for example, keyOrders array:
     * ```
     * [[2, 0, 1, 3], [6, 4, 5, 7]]
     * ```
     * displays as
     * ```
     * | 6 | 4 | 5 | 7 |
     * | 2 | 0 | 1 | 3 |
     * ```
     * in which `0` indicates default focus
     */
    private val keyOrders = Array(rowCount) { row ->
        IntArray(columnCount) { col -> row * columnCount + columnOrder[col] }
    }

    private var focusedIndex = keyOrders[focusRow][focusColumn]

    private val keyUis = labels.map { label ->
        val displayLabel =
            if (label.length == 1 && label[0].code < 128) {
                label
            } else if (label.length > 1 && label.any { it.code >= 128 }) {
                label // ……/——等多字符号整串显示，不截成单个…
            } else {
                theme.resolveAction(label).getLabel(KeyboardWindow.currentKeyboard).let {
                    when {
                        it.isIconFont -> it
                        it.isNotEmpty() -> String(Character.toChars(it.codePointAt(0)))
                        else -> label
                    }
                }
            }

        PopupKeyUi(displayLabel)
    }

    init {
        markFocus(focusedIndex)
    }

    override val root = verticalLayout root@{
        background = inactiveBackground
        outlineProvider = ViewOutlineProvider.BACKGROUND
        elevation = dp(8f)
        // add rows in reverse order, because newly added view shows at bottom
        for (i in rowCount - 1 downTo 0) {
            val order = keyOrders[i]
            add(
                horizontalLayout row@{
                    for (j in 0 until columnCount) {
                        val keyUi = keyUis.getOrNull(order[j])
                        if (keyUi == null) {
                            // align columns to right (end) when first column is empty, eg.
                            // |   | 6 | 5 | 4 |(no free space)
                            // | 3 | 2 | 1 | 0 |(no free space)
                            gravity = if (j == 0) gravityEnd else gravityStart
                        } else {
                            add(keyUi.root, lParams(keyWidth, keyHeight))
                        }
                    }
                },
                lParams(width = matchParent),
            )
        }
    }

    private fun markFocus(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = focusBackground
            val color = scope.colors.hilitedPopupTextColor
            textView.setTextColor(color)
            imageView.drawable?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
    }

    private fun markInactive(index: Int) {
        keyUis.getOrNull(index)?.apply {
            root.background = null
            val color = scope.colors.popupTextColor
            textView.setTextColor(color)
            imageView.drawable?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
    }

    override fun refreshColors() {
        inactiveBackground.setColor(popupSurfaceColor())
        inactiveBackground.setStroke(ctx.dp(1), scope.colors.keySymbolColor)
        focusFill.setColor(scope.colors.hilitedPopupBackColor)
        keyUis.forEachIndexed { index, _ ->
            if (index == focusedIndex) markFocus(index) else markInactive(index)
        }
    }

    override fun onChangeFocus(x: Float, y: Float): Boolean {
        // move to next row when gesture moves above 30% from bottom of current row
        var newRow = rowCount - (y / keyHeight - 0.2).roundToInt()
        // move to next column when gesture moves out of current column
        var newColumn = floor(x / keyWidth).toInt()
        // retain focus when gesture moves between ±2 rows/columns of range
        if (newRow < -2 || newRow > rowCount + 1 || newColumn < -2 || newColumn > columnCount + 1) {
            onDismissSelf(this)
            return true
        }
        newRow = limitIndex(newRow, rowCount)
        newColumn = limitIndex(newColumn, columnCount)
        val newFocus = keyOrders[newRow][newColumn]
        if (newFocus < keyUis.size) {
            markInactive(focusedIndex)
            markFocus(newFocus)
            focusedIndex = newFocus
        }
        return false
    }

    override fun onTrigger(): String? = keys.getOrNull(focusedIndex)
}
