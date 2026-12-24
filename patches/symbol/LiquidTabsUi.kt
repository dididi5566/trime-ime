// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.symbol

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.data.theme.model.LiquidKeyboard
import com.osfans.trime.ime.keyboard.GestureFrame
import com.osfans.trime.util.roundedRippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.gravityCenter
import splitties.views.horizontalPadding
import splitties.views.recyclerview.horizontalLayoutManager

class LiquidTabsUi(
    override val ctx: Context,
    private val scope: ThemeScope,
) : Ui {
    private val theme: Theme get() = scope.theme

    inner class TabUi : Ui {
        override val ctx = this@LiquidTabsUi.ctx
        private val cornerRadius = ctx.dp(theme.style.candidateCornerRadius)

        val text =
            textView {
                textSize = 15f
                typeface = theme.fonts.candidate
                setTextColor(scope.colors.candidateTextColor)
            }

        override val root =
            view(::GestureFrame) {
                minimumWidth = dp(40)
                add(
                    text,
                    lParams {
                        gravity = gravityCenter
                        horizontalPadding = dp(theme.style.candidatePadding)
                    },
                )
                background =
                    roundedRippleDrawable(scope.colors.hilitedCandidateBackColor, cornerRadius)
            }

        fun setText(str: String) {
            text.text = str
        }

        fun setActive(active: Boolean) {
            val color =
                if (active) scope.colors.hilitedCandidateTextColor else scope.colors.candidateTextColor
            val contentColor =
                if (active) scope.colors.hilitedCandidateBackColor else Color.TRANSPARENT
            text.setTextColor(color)
            root.background =
                roundedRippleDrawable(scope.colors.hilitedCandidateBackColor, cornerRadius, contentColor)
        }
    }

    private var onTabClick: ((Int) -> Unit)? = null

    private class TabUiHolder(
        val ui: TabUi,
    ) : RecyclerView.ViewHolder(ui.root)

    private val adapter by lazy {
        object : BaseQuickAdapter<LiquidKeyboard.Tag, TabUiHolder>() {
            private var selected = -1

            override fun onCreateViewHolder(
                context: Context,
                parent: ViewGroup,
                viewType: Int,
            ) = TabUiHolder(TabUi())

            override fun onBindViewHolder(
                holder: TabUiHolder,
                position: Int,
                item: LiquidKeyboard.Tag?,
            ) {
                holder.ui.apply {
                    setText(item!!.label)
                    setActive(position == selected)
                    root.run {
                        // 选中块高64px(27dp)居中，顶部不裁
                        layoutParams = ViewGroup.MarginLayoutParams(wrapContent, ctx.dp(27)).apply {
                            topMargin = ctx.dp(13)
                        }
                    }
                }
            }

            override fun submitList(list: List<LiquidKeyboard.Tag>?, commitCallback: Runnable?) {
                selected = -1
                super.submitList(list, commitCallback)
            }

            fun activateTab(position: Int) {
                if (position == selected) return
                notifyItemChanged(selected)
                selected = position
                notifyItemChanged(position)
            }
        }.apply {
            setOnItemClickListener { _, _, position ->
                onTabClick?.invoke(position)
            }
        }
    }

    private val tabs =
        recyclerView {
            layoutManager = horizontalLayoutManager()
            adapter = this@LiquidTabsUi.adapter
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = false
            setPadding(ctx.dp(16), 0, ctx.dp(16), 0)
            clipToPadding = true
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = updateFades()

                override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                    // 手滑停下后整格对齐，左缘不留半个标签
                    if (state == RecyclerView.SCROLL_STATE_IDLE) snapToWholeTab(smooth = true)
                }
            })
        }

    // 两端渐隐遮罩：右缘下一个标签只以渐隐露头，不露半字残切；到头一侧遮罩收起
    private fun fadeDrawable(left: Boolean): GradientDrawable {
        val bg = scope.colors.backColor
        val clear = Color.argb(0, Color.red(bg), Color.green(bg), Color.blue(bg))
        return GradientDrawable(
            if (left) GradientDrawable.Orientation.LEFT_RIGHT
            else GradientDrawable.Orientation.RIGHT_LEFT,
            intArrayOf(bg, clear),
        )
    }

    private val leftFade = View(ctx).apply {
        background = fadeDrawable(left = true)
        isClickable = false
        visibility = View.INVISIBLE
    }
    private val rightFade = View(ctx).apply {
        background = fadeDrawable(left = false)
        isClickable = false
        visibility = View.INVISIBLE
    }

    override val root = FrameLayout(ctx).apply {
        addView(
            tabs,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        addView(
            leftFade,
            FrameLayout.LayoutParams(ctx.dp(28), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START),
        )
        addView(
            rightFade,
            FrameLayout.LayoutParams(ctx.dp(28), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END),
        )
    }

    private fun updateFades() {
        // 渐隐只在边缘真切到字时出现：整格对齐后完整标签不被遮罩淡掉
        val lm = tabs.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val first = lm?.findFirstVisibleItemPosition() ?: -1
        val firstView = if (first >= 0) lm?.findViewByPosition(first) else null
        leftFade.visibility =
            if (firstView != null && firstView.left < tabs.paddingLeft - 2) {
                View.VISIBLE
            } else {
                View.INVISIBLE
            }
        val last = lm?.findLastVisibleItemPosition() ?: -1
        val lastView = if (last >= 0) lm?.findViewByPosition(last) else null
        val inset = ctx.dp(7) // 标签文字内缩，墨迹在此之内
        val visibleW = if (lastView != null) {
            tabs.width - tabs.paddingRight - lastView.left
        } else {
            0
        }
        val inkCut = lastView != null && tabs.canScrollHorizontally(1) &&
            visibleW > inset + ctx.dp(4) && visibleW < lastView.width - inset - ctx.dp(4)
        rightFade.visibility = if (inkCut) View.VISIBLE else View.INVISIBLE
    }

    /** 右缘切字程度：0=整字/无字，越大切得越难看（估算，标签宽近似等宽）。 */
    private fun rightInkCutScore(delta: Int): Int {
        val lm = tabs.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return 0
        val last = lm.findLastVisibleItemPosition()
        if (last < 0) return 0
        val v = lm.findViewByPosition(last) ?: return 0
        if (v.width <= 0) return 0
        val p = tabs.width - tabs.paddingRight - v.left - delta
        val mod = ((p % v.width) + v.width) % v.width
        val inset = ctx.dp(7)
        val inkW = (v.width - inset * 2).coerceAtLeast(1)
        val inkVisible = (mod - inset).coerceIn(0, inkW)
        return if (inkVisible <= ctx.dp(4) || inkVisible >= inkW - ctx.dp(4)) {
            0
        } else {
            minOf(inkVisible, inkW - inkVisible)
        }
    }

    /** 左缘整格对齐：半露的标签要么整格滚入、要么整格滚出，取近的一边。 */
    private fun snapToWholeTab(smooth: Boolean) {
        val lm = tabs.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
        val first = lm.findFirstVisibleItemPosition()
        if (first < 0) return
        val v = lm.findViewByPosition(first) ?: return
        val edge = tabs.paddingLeft
        if (v.left >= edge) {
            updateFades()
            return
        }
        val showDelta = v.left - edge // 负：左滚整格露出
        val hideDelta = v.right - edge // 正：右滚整格藏起
        // 两边都整格，选右缘也不切字的那一边；一样干净选滚得少的
        val showScore = rightInkCutScore(showDelta)
        val hideScore = rightInkCutScore(hideDelta)
        val delta = when {
            showScore < hideScore -> showDelta
            hideScore < showScore -> hideDelta
            else -> if (-showDelta <= hideDelta) showDelta else hideDelta
        }
        if (delta != 0) {
            if (smooth) tabs.smoothScrollBy(delta, 0) else tabs.scrollBy(delta, 0)
        }
        updateFades()
    }

    fun setTags(tags: List<LiquidKeyboard.Tag>) {
        adapter.submitList(tags)
        tabs.post { updateFades() }
    }

    fun activateTab(index: Int) {
        adapter.activateTab(index)
        tabs.post {
            val lm = tabs.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                ?: return@post
            // 选中丸完整滚入并尽量居中（拼音/列表在末尾也不硬切），再整格对齐左缘
            val v = lm.findViewByPosition(index)
            if (v == null) {
                lm.scrollToPositionWithOffset(index, ctx.dp(16))
                tabs.post {
                    val v2 = lm.findViewByPosition(index) ?: return@post
                    tabs.scrollBy(v2.left + v2.width / 2 - tabs.width / 2, 0)
                    snapToWholeTab(smooth = false)
                }
            } else {
                tabs.scrollBy(v.left + v.width / 2 - tabs.width / 2, 0)
                snapToWholeTab(smooth = false)
            }
        }
    }

    fun setOnTabClickListener(listener: ((Int) -> Unit)? = null) {
        onTabClick = listener
    }

    /** Restyles the tabs after a scheme switch; rows re-apply colors on rebind. */
    fun refreshColors() {
        leftFade.background = fadeDrawable(left = true)
        rightFade.background = fadeDrawable(left = false)
        adapter.notifyDataSetChanged()
    }
}
