/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.bar.InputBarDelegate
import com.osfans.trime.ime.broadcast.EnterKeyDisplayDelegate
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.R
import com.osfans.trime.ime.broadcast.InputBroadcaster
import com.osfans.trime.ime.clipboard.ClipboardWindow
import com.osfans.trime.util.AppUtils
import com.osfans.trime.ime.candidates.compact.CompactCandidateDelegate
import com.osfans.trime.ime.candidates.popup.PopupCandidatesMode
import com.osfans.trime.ime.composition.PreeditDelegate
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.keyboard.KeyboardPrefs.isLandscapeMode
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.ime.symbol.LiquidWindow
import com.osfans.trime.ime.window.BoardWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.DI
import org.kodein.di.DIAware
import org.kodein.di.allInstances
import org.kodein.di.bindInstance
import org.kodein.di.bindSingleton
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.systemservices.inputMethodManager
import splitties.views.imageDrawable
import splitties.views.imageResource

/**
 * Successor of the old InputRoot
 */
@SuppressLint("ViewConstructor")
class InputView(
    service: TrimeInputMethodService,
    rime: RimeSession,
    scope: ThemeScope,
) : BaseInputView(service, rime, scope),
    DIAware {
    private val keyboardBackground =
        imageView {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
    private val placeholderListener = OnClickListener { }

    private val leftPaddingSpace =
        view(::View) {
            isFocusable = false
            setOnClickListener(placeholderListener)
        }

    private val rightPaddingSpace =
        view(::View) {
            isFocusable = false
            setOnClickListener(placeholderListener)
        }

    // Bottom bar (MIUI style): left switches IME (long-press opens
    // settings), right opens the clipboard / common-phrases panel.
    private val bottomLeftButton =
        imageView {
            imageResource = R.drawable.ic_bottom_keyboard_outline
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(15), dp(9), dp(15), dp(3)) // 左下58x52（原图）
            contentDescription = "切换输入法"
            setOnClickListener { inputMethodManager.showInputMethodPicker() }
            setOnLongClickListener {
                AppUtils.launchMainActivity(service)
                true
            }
        }

    private val bottomRightButton =
        imageView {
            imageResource = R.drawable.ic_bottom_clipboard_outline
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(16), dp(10), dp(16), dp(4)) // 右下57x57（原图）
            contentDescription = "常用语"
            setOnClickListener {
                // 已在常用语/剪贴板页再点右下角回键盘，不重复打开同一页
                if (windowManager.currentWindowClass() == ClipboardWindow::class.java) {
                    windowManager.attachWindow(KeyboardWindow)
                } else {
                    windowManager.attachWindow(ClipboardWindow(di, 1))
                }
            }
        }

    // 底栏中间滑动光标区：左右滑动移动光标（照她原输入法底栏中间手势）。
    // 淡淡的左右小箭头提示，不抢眼；每滑约 14dp 移一格。
    private val cursorSlideView =
        object : View(service) {
            private var lastX = 0f
            private var acc = 0f
            // MIUI 全面屏底栏中间是空白手势区，无任何图案（用户明确不要图案）
            override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        lastX = event.x; acc = 0f
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        acc += event.x - lastX
                        lastX = event.x
                        // 每滑约 12dp 移一格并轻震一下，手上有数（底栏无图案，靠震动计数）
                        val step = dp(12).toFloat()
                        while (acc >= step) {
                            acc -= step
                            service.sendDownUpKeyEvent(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        }
                        while (acc <= -step) {
                            acc += step
                            service.sendDownUpKeyEvent(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
                            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        }
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> return true
                }
                return super.onTouchEvent(event)
            }
        }.apply { contentDescription = "滑动移动光标" }

    private val bottomPaddingSpace =
        view(::FrameLayout) {
            isFocusable = false
            addView(
                bottomLeftButton,
                FrameLayout.LayoutParams(dp(56), dp(42)).apply {
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    marginStart = dp(3)
                },
            )
            addView(
                cursorSlideView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, dp(42),
                ).apply {
                    gravity = android.view.Gravity.CENTER
                    marginStart = dp(56)
                    marginEnd = dp(56)
                },
            )
            addView(
                bottomRightButton,
                FrameLayout.LayoutParams(dp(56), dp(42)).apply {
                    gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
                    marginEnd = dp(3)
                },
            )
        }

    // 顶部附加行（翻译条）：占在工具栏上方一行，键盘整体变高，
    // 工具栏照常显示，不被盖住。没内容时高度为 0。
    private val topExtraSlot = view(::FrameLayout) {
        isFocusable = false
    }

    private fun refreshBottomBarColors() {
        val tint = runCatching { scope.color("toolbar_icon_color") }
            .getOrDefault(scope.colors.candidateTextColor)
        bottomLeftButton.imageTintList = android.content.res.ColorStateList.valueOf(tint)
        bottomRightButton.imageTintList = android.content.res.ColorStateList.valueOf(tint)
    }

    private val updateWindowViewHeightJob: Job

    override val di = DI {
        bindInstance<InputView> { this@InputView }
        bindInstance<ContextThemeWrapper> { themedContext }
        bindInstance<ThemeScope> { scope }
        bindInstance<Theme> { scope.theme }
        bindInstance<TrimeInputMethodService> { service }
        bindInstance<RimeSession> { rime }
        bindSingleton { InputBroadcaster() }
        bindSingleton { PopupDelegate(di) }
        bindSingleton { EnterKeyDisplayDelegate(di) }
        bindSingleton { PreeditDelegate(di) }
        bindSingleton { CommonKeyboardActionListener(di) }
        bindSingleton { BoardWindowManager(di) }
        bindSingleton { InputBarDelegate(di) }
        bindSingleton { CompactCandidateDelegate(di) }
        bindSingleton { KeyboardWindow(di) }
        bindSingleton { LiquidWindow(di) }
    }

    private val broadcaster: InputBroadcaster by instance()
    private val popup: PopupDelegate by instance()
    private val enterKeyDisplay: EnterKeyDisplayDelegate by instance()
    private val preedit: PreeditDelegate by instance()
    private val windowManager: BoardWindowManager by instance()
    private val inputBar: InputBarDelegate by instance()
    private val keyboardWindow: KeyboardWindow by instance()
    private val liquidWindow: LiquidWindow by instance()

    private val candidatesMode by AppPrefs.defaultInstance().candidates.mode

    private val keyboardSidePadding = theme.style.keyboardPadding
    private val keyboardSidePaddingLandscape = theme.style.keyboardPaddingLand
    private val keyboardBottomPadding = theme.style.keyboardPaddingBottom
    private val keyboardBottomPaddingLandscape = theme.style.keyboardPaddingLandBottom

    private val keyboardSidePaddingPx: Int
        get() {
            val value =
                if (context.isLandscapeMode()) keyboardSidePaddingLandscape else keyboardSidePadding
            return kotlin.math.round(dp(value)).toInt()
        }

    private var lastAppearanceState = Triple(false, false, false)

    private fun broadcastKeyAppearanceUpdate() {
        val composing = rime.run { statusCached.isComposing }
        val hasMenu = rime.run { hasMenu }
        val paging = rime.run { paging }
        val current = Triple(composing, hasMenu, paging)
        if (current != lastAppearanceState) {
            lastAppearanceState = current
            broadcaster.onKeyAppearanceUpdate(current.first, current.second, current.third)
        }
    }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value =
                if (context.isLandscapeMode()) keyboardBottomPaddingLandscape else keyboardBottomPadding
            return dp(value)
        }

    val keyboardView: View

    /** Restyles colors after a scheme switch without rebuilding the view tree. */
    fun refreshColors() {
        keyboardBackground.imageDrawable = scope.drawable("keyboard_background")
        popup.refreshColors()
        keyboardWindow.refreshColors()
        inputBar.refreshColors()
        preedit.refreshColors()
        windowManager.refreshColors()
        refreshBottomBarColors()
    }

    init {
        // MUST call before any operation
        val receivers: List<InputBroadcastReceiver> by allInstances()
        receivers.forEach { broadcaster.addReceiver(it) }

        // 符号页（sym_mi_*）整块网格占满键盘区，工具栏行藏掉（照她截图：符号页无工具栏、格高129px）
        keyboardWindow.onAttachKeyboard = { id ->
            inputBar.view.visibility =
                if (id.startsWith("sym_mi_")) View.GONE else View.VISIBLE
        }
        windowManager.cacheResidentWindow(keyboardWindow, createView = true)
        windowManager.cacheResidentWindow(liquidWindow)
        // show KeyboardWindow by default
        windowManager.attachWindow(KeyboardWindow)

        keyboardBackground.imageDrawable = scope.drawable("keyboard_background")

        keyboardView =
            constraintLayout {
                isMotionEventSplittingEnabled = true
                add(
                    keyboardBackground,
                    lParams {
                        centerInParent()
                    },
                )
                add(
                    topExtraSlot,
                    lParams(matchParent, wrapContent) {
                        topOfParent()
                        centerHorizontally()
                    },
                )
                add(
                    inputBar.view,
                    lParams(matchParent, dp(inputBar.themedHeight)) {
                        below(topExtraSlot)
                        centerHorizontally()
                    },
                )
                add(
                    leftPaddingSpace,
                    lParams {
                        below(inputBar.view)
                        startOfParent()
                        bottomOfParent()
                    },
                )
                add(
                    rightPaddingSpace,
                    lParams {
                        below(inputBar.view)
                        endOfParent()
                        bottomOfParent()
                    },
                )
                add(
                    windowManager.view,
                    lParams {
                        below(inputBar.view)
                        above(bottomPaddingSpace)
                    },
                )
                add(
                    bottomPaddingSpace,
                    lParams {
                        startToEndOf(leftPaddingSpace)
                        endToStartOf(rightPaddingSpace)
                        bottomOfParent()
                    },
                )
            }

        updateWindowViewHeightJob =
            service.lifecycleScope.launch {
                keyboardWindow.currentKeyboardHeight.collect {
                    windowManager.view.updateLayoutParams {
                        height = it
                    }
                }
            }

        updateKeyboardSize()

        // 拼音行塞进候选栏顶部14dp：容器固定高，组字时键盘不跳高、拼音不裁。
        (keyboardView as ViewGroup).addView(
            preedit.ui.root,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.MATCH_PARENT, dp(14),
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            },
        )
        preedit.ui.root.bringToFront()

        add(
            keyboardView,
            lParams(matchParent, wrapContent) {
                centerHorizontally()
                bottomOfParent()
            },
        )

        add(
            popup.root,
            lParams(matchParent, matchParent) {
                centerInParent()
            },
        )
    }

    private fun updateKeyboardSize() {
        bottomPaddingSpace.updateLayoutParams {
            height = dp(42) + keyboardBottomPaddingPx
        }
        refreshBottomBarColors()
        val sidePadding = keyboardSidePaddingPx
        val unset = LayoutParams.UNSET
        if (sidePadding == 0) {
            // hide side padding space views when unnecessary
            leftPaddingSpace.visibility = View.GONE
            rightPaddingSpace.visibility = View.GONE
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToEnd = unset
                endToStart = unset
                startOfParent()
                endOfParent()
            }
        } else {
            leftPaddingSpace.visibility = View.VISIBLE
            rightPaddingSpace.visibility = View.VISIBLE
            leftPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            rightPaddingSpace.updateLayoutParams {
                width = sidePadding
            }
            windowManager.view.updateLayoutParams<LayoutParams> {
                startToStart = unset
                endToEnd = unset
                startToEndOf(leftPaddingSpace)
                endToStartOf(rightPaddingSpace)
            }
        }
        // 工具栏/候选栏边距固定20dp（图标中心109/812），不随键盘边距17.1dp走
        preedit.ui.root.setPadding(dp(24), 0, dp(20), 0)
        inputBar.view.setPadding(dp(20), 0, dp(20), 0)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        bottomPaddingSpace.updateLayoutParams<LayoutParams> {
            bottomMargin = getNavBarBottomInset(insets)
        }
        return insets
    }

    fun switchKeyboard(id: String) {
        windowManager.attachWindow(KeyboardWindow)
        keyboardWindow.switchKeyboard(id)
        // 符号/数字/编辑等页不残留组字拼音行，回主键盘恢复
        preedit.ui.root.visibility =
            if (id == "default" && preedit.ui.visible) View.VISIBLE else View.GONE
    }

    fun showClipboard(tab: Int) {
        windowManager.attachWindow(ClipboardWindow(di, tab))
    }

    /**
     * 面板只占键盘区：盖住工具栏+按键区，底部左右图标栏保留。
     * topOnly（翻译条）覆盖工具栏区，键盘总高不变。
     */
    fun attachOverlay(view: View, topOnly: Boolean, heightDp: Int? = null) {
        (view.parent as? ViewGroup)?.removeView(view)
        if (topOnly) {
            // 翻译条占工具栏上方自己的行（原图5021：翻译条+工具栏+四行键），
            // 面板向上长高，工具栏和Q行都不被盖；结果行再加一行。
            topExtraSlot.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    heightDp?.let { dp(it) } ?: dp(56),
                ),
            )
            view.bringToFront()
            preedit.ui.root.visibility = View.GONE
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) {
                    if (preedit.ui.visible) preedit.ui.root.visibility = View.VISIBLE
                    v.removeOnAttachStateChangeListener(this)
                }
            })
            return
        }
        val host = keyboardView as ViewGroup
        host.addView(
            view,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.MATCH_PARENT,
                heightDp?.let { dp(it) } ?: 0,
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToTop = bottomPaddingSpace.id
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            },
        )
        view.bringToFront()
        // 面板打开时藏组字拼音行（不清除组字），面板移除后恢复
        preedit.ui.root.visibility = View.GONE
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                if (preedit.ui.visible) preedit.ui.root.visibility = View.VISIBLE
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    /** 语音面板只占键盘区：盖住工具栏+按键区，底部左右图标栏保留。 */
    fun attachVoiceOverlay(view: View) {
        val host = keyboardView as ViewGroup
        (view.parent as? ViewGroup)?.removeView(view)
        host.addView(
            view,
            ConstraintLayout.LayoutParams(
                ConstraintLayout.LayoutParams.MATCH_PARENT, 0,
            ).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToTop = bottomPaddingSpace.id
                startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            },
        )
        view.bringToFront()
        preedit.ui.root.visibility = View.GONE
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                if (preedit.ui.visible) preedit.ui.root.visibility = View.VISIBLE
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    fun startInput(
        info: EditorInfo,
        restarting: Boolean = false,
    ) {
        updateEnterKeyLabel(info)
        broadcaster.onStartInput(info)
        if (!restarting) {
            windowManager.attachWindow(KeyboardWindow)
        }
    }

    fun updateEnterKeyLabel(info: EditorInfo) {
        enterKeyDisplay.updateLabelOnEditorInfo(info)
    }

    internal fun handleMessageForTest(it: RimeMessage<*>) = handleRimeMessage(it)

    override fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.SchemaMessage -> {
                broadcaster.onRimeSchemaUpdated(it.data)

                windowManager.attachWindow(KeyboardWindow)
            }

            is RimeMessage.OptionMessage -> {
                broadcaster.onRimeOptionUpdated(it.data)

                if (it.data.option == "_liquid_keyboard") {
                    ContextCompat.getMainExecutor(service).execute {
                        windowManager.attachWindow(LiquidWindow)
                        liquidWindow.setDataByIndex(0)
                    }
                }
            }

            is RimeMessage.CompositionMessage -> {
                val data = if (candidatesMode == PopupCandidatesMode.ALWAYS_SHOW) {
                    CompositionProto()
                } else {
                    it.data
                }
                broadcaster.onCompositionUpdate(data)
            }

            is RimeMessage.BulkCandidatesMessage -> {
                broadcaster.onCandidateListUpdate(it.data)
            }

            else -> {}
        }
        broadcastKeyAppearanceUpdate()
    }

    fun updateSelection(
        start: Int,
        end: Int,
    ) {
        broadcaster.onSelectionUpdate(start, end)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean = inputBar.handleInlineSuggestions(response)

    override fun onDetachedFromWindow() {
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        // cancel the notification job and clear all broadcast receivers,
        // implies that InputView should not be attached again after detached.
        updateWindowViewHeightJob.cancel()
        popup.root.removeAllViews()
        broadcaster.clear()
        super.onDetachedFromWindow()
    }
}
