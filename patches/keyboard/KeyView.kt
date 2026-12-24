/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizeDp
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.popup.PopupAction
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.util.sp
import splitties.dimensions.dp
import timber.log.Timber

@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class KeyView(
    context: Context,
    private val theme: Theme,
    private val key: Key,
    private val keyboard: Keyboard,
    private val keyboardView: KeyboardView,
    private val keyboardActionListener: KeyboardActionListener,
) : GestureFrame(context) {

    private val service: TrimeInputMethodService
        get() = keyboardView.service

    private val popup: PopupDelegate
        get() = keyboardView.popup

    private val deletedTextBuffer = ArrayDeque<String>()

    private var keyPressed = false
    override fun isPressed(): Boolean = keyPressed

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private var cachedIcon: IconicsDrawable? = null
    private var cachedIconName: String? = null

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    private var boundsValid = false

    val bounds: Rect
        get() = cachedBounds.also {
            if (!boundsValid) updateBounds()
        }

    fun updateBounds() {
        val (x, y) = cachedLocation.also { getLocationInWindow(it) }
        cachedBounds.set(x + key.extraWidthLeft, y, x + width - key.extraWidthRight, y + height)
        boundsValid = true
    }

    init {
        setWillNotDraw(false)
        isRepeatable = key.click?.isRepeatable ?: false
        isSlideCursor = key.click?.isSlideCursor ?: false
        isSlideDelete = key.click?.isSlideDelete ?: false
        hasLongPress = key.hasAction(KeyBehavior.LONG_CLICK)
        hasDouble = key.hasAction(KeyBehavior.DOUBLE_CLICK)
        hasLazyDouble = key.hasAction(KeyBehavior.LAZY_DOUBLE_CLICK)
        hasPopup = key.popup.isNotEmpty()

        onPress = {
            if (keyboard.firstPressedKeyIndex == -1) keyboard.firstPressedKeyIndex = id
            setPressedState(true)
            key.getCode(KeyBehavior.CLICK).let { keyboardActionListener.onPress(it) }
            showPopupPreview()
        }

        onRelease = { behavior, isFromLongPress ->
            Timber.d("KeyView release: label=${key.getLabel()}, behavior=$behavior, fromLongPress=$isFromLongPress")
            // 按住语音：松手结束录音定稿
            if (isFromLongPress && key.getAction(KeyBehavior.LONG_CLICK)?.code == KeyEvent.KEYCODE_VOICE_ASSIST) {
                com.osfans.trime.util.VoiceInput.stop()
            }
            if (isFromLongPress) {
                if (hasPopup) {
                    val triggerAction = PopupAction.TriggerAction(id)
                    popup.listener.onPopupAction(triggerAction)
                    triggerAction.outAction?.let { action ->
                        keyboardActionListener.onAction(theme.resolveAction(action))
                        dismissPopupPreview()
                    }
                    setPressedState(false)
                } else if (isRepeatable) {
                    key.getAction(KeyBehavior.CLICK)?.let { processKeyAction(it, KeyBehavior.CLICK) }
                }
            } else {
                when (behavior) {
                    KeyBehavior.CLICK -> {
                        val pressedIdx = keyboard.firstPressedKeyIndex
                        val actionBehavior = if (pressedIdx != -1 && pressedIdx != id) KeyBehavior.COMBO else behavior
                        key.getAction(actionBehavior)?.let { processKeyAction(it, actionBehavior) }
                    }

                    KeyBehavior.DOUBLE_CLICK, KeyBehavior.LAZY_DOUBLE_CLICK,
                    KeyBehavior.SWIPE_UP, KeyBehavior.SWIPE_DOWN, KeyBehavior.SWIPE_LEFT, KeyBehavior.SWIPE_RIGHT,
                    ->
                        key.getAction(behavior)?.let { processKeyAction(it, behavior) }

                    else -> {}
                }

                setPressedState(false)
                dismissPopupPreview()
            }
            if (keyboard.firstPressedKeyIndex == id) keyboard.firstPressedKeyIndex = -1
        }

        onSwipe = { direction ->
            setPressedState(true)
            showPopupPreview(direction)
        }

        onSlide = { delta, _, _ ->
            if (isSlideCursor) {
                when {
                    delta > 0 -> keyboardActionListener.onAction(theme.resolveAction("Right"))
                    delta < 0 -> keyboardActionListener.onAction(theme.resolveAction("Left"))
                }
            } else if (isSlideDelete) {
                val ic = service.currentInputConnection
                when {
                    delta < 0 -> {
                        val beforeText = ic.getTextBeforeCursor(1, 0) ?: ""
                        if (beforeText.isNotEmpty()) {
                            deletedTextBuffer.addFirst(beforeText.toString())
                            ic.deleteSurroundingText(1, 0)
                        }
                    }

                    delta > 0 -> {
                        if (deletedTextBuffer.isNotEmpty()) {
                            ic.commitText(deletedTextBuffer.removeFirst(), 1)
                        }
                    }
                }
            }
        }

        onLongClick = {
            if (key.popup.isNotEmpty()) {
                dismissPopupPreview()
                showPopupKeyboard()
            } else if (hasLongPress) {
                key.getAction(KeyBehavior.LONG_CLICK)?.let {
                    processKeyAction(it, KeyBehavior.LONG_CLICK)
                    setPressedState(false)
                    dismissPopupPreview()
                }
            }
        }

        onMove = { x, y, isLongPress ->
            // 按住语音上滑取消
            if (isLongPress && key.getAction(KeyBehavior.LONG_CLICK)?.code == KeyEvent.KEYCODE_VOICE_ASSIST) {
                com.osfans.trime.util.VoiceInput.onTouchMove(y, resources.displayMetrics.density)
            }
            if (isLongPress && hasPopup) {
                popup.listener.onPopupAction(PopupAction.ChangeFocusAction(id, x, y))
            }
        }

        onCancel = {
            com.osfans.trime.util.VoiceInput.stop()
            deletedTextBuffer.clear()
            setPressedState(false)
            dismissPopupPreview()
        }
    }

    fun setPressedState(pressed: Boolean) {
        if (keyPressed != pressed) {
            keyPressed = pressed
            if (pressed) {
                key.onPressed()
            } else {
                key.onReleased()
            }
            invalidate()
        }
    }

    private fun processKeyAction(action: KeyAction, behavior: KeyBehavior) {
        Timber.d("processKeyAction: label=${key.getLabel()}, code=${action.code}, type=$behavior")

        if (action.isModifierKey) {
            keyboard.clickModifierKey(
                action.isShiftLock xor (behavior == KeyBehavior.LONG_CLICK),
                action.modifierKeyOnMask,
            )
            keyboardView.invalidateAllKeys()
            return
        }

        keyboardActionListener.onAction(action)

        val hookArrow = if (keyboardView.hookShiftArrow) {
            when (action.code) {
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END -> true
                else -> false
            }
        } else {
            false
        }

        if (!hookArrow) {
            if (keyboard.refreshModifier()) {
                keyboardView.invalidateAllKeys()
            }
        }
    }

    private fun showPopupKeyboard() {
        val popupKeys = key.popup
        if (popupKeys.isEmpty()) return

        popup.listener.onPopupAction(
            PopupAction.ShowKeyboardAction(id, popupKeys, bounds),
        )
    }

    private fun showPopupPreview(behavior: KeyBehavior = KeyBehavior.CLICK) {
        if (!keyboardView.popupOnKeyPress) return
        key.getPreviewText(behavior).takeIf { it.isNotEmpty() }?.let { previewText ->
            val context = if (previewText.isIconFont) {
                previewText
            } else {
                String(Character.toChars(previewText.codePointAt(0)))
            }
            popup.listener.onPopupAction(PopupAction.PreviewAction(id, context, bounds))
        }
    }

    private fun dismissPopupPreview() {
        popup.listener.onPopupAction(
            PopupAction.DismissAction(id),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val totalWidth = key.width + key.extraWidthLeft + key.extraWidthRight
        val desiredWidth = totalWidth + paddingLeft + paddingRight
        val desiredHeight = key.height + paddingTop + paddingBottom

        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        boundsValid = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        drawBackground(canvas, key)

        val label = key.getLabel().let {
            if (it == "enter_labels") keyboardView.labelEnter else it
        }

        if (label.isNotEmpty()) {
            drawLabel(canvas, label)
        }

        val symbol = key.symbolLabel
        if (symbol.isNotEmpty()) {
            drawSymbol(canvas, symbol)
        }

        val hint = key.hint
        if (hint.isNotEmpty()) {
            drawSymbol(canvas, hint, isTop = false)
        }
    }

    /**
     * 符号页网格格子：整块白底+1px细线分隔，只有网格四外角圆角
     * （照她截图量：格172x129px、分隔线1px #EEE、整块外角约14px）。
     * 主题每行 = 左空列+4格，顶部另有一行留白；index 只数可点键，格子为 0..19。
     */
    private fun drawSymbolCell(canvas: Canvas, k: Key): Boolean {
        if (!keyboard.keyboardId.startsWith("sym_mi_")) return false
        val idx = k.index
        if (idx !in 0..19) return true // 左空列/留白不画底
        val scope = runCatching {
            com.osfans.trime.data.theme.ColorManager.currentScope()
        }.getOrNull()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                k.isPressed -> scope?.colors?.hilitedKeyBackColor ?: 0xFFDDE2E8.toInt()
                else -> scope?.colors?.keyBackColor ?: 0xFFFFFFFF.toInt()
            }
        }
        val r = dp(6f).toFloat()
        val radii = FloatArray(8)
        when (idx) {
            0 -> { radii[0] = r; radii[1] = r } // 左上
            3 -> { radii[2] = r; radii[3] = r } // 右上
            16 -> { radii[6] = r; radii[7] = r } // 左下
            19 -> { radii[4] = r; radii[5] = r } // 右下
        }
        val path = Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radii, Path.Direction.CW)
        }
        canvas.drawPath(path, fill)
        // 右/下细线（最右列/最下行不画，贴整块边缘）
        val line = Paint().apply {
            color = scope?.colors?.candidateSeparatorColor ?: 0xFFEEEEEE.toInt()
            strokeWidth = 1f
        }
        if (idx % 4 != 3) {
            canvas.drawLine(width - 0.5f, 0f, width - 0.5f, height.toFloat(), line)
        }
        if (idx < 16) {
            canvas.drawLine(0f, height - 0.5f, width.toFloat(), height - 0.5f, line)
        }
        return true
    }

    private fun drawBackground(canvas: Canvas, k: Key) {
        if (drawSymbolCell(canvas, k)) return
        val bg = k.getBackgroundDrawable() ?: return

        if (bg is GradientDrawable) {
            k.roundCorner.takeIf { it > 0f }?.let { bg.cornerRadius = dp(it) }
            k.keyBorder.takeIf { it > 0 }?.let { bg.setStroke(dp(it), k.getBorderColor()) }
        }

        bg.setBounds(
            paddingLeft,
            paddingTop,
            width - paddingRight,
            height - paddingBottom,
        )
        bg.draw(canvas)
    }

    private fun drawLabel(canvas: Canvas, label: String) {
        val textColor = key.getTextColor()
        val textSize = sp(key.keyTextSize.takeIf { it > 0 } ?: if (label.length > 1 && !label.isIconFont) keyboardView.keyLongTextSize else keyboardView.keyTextSize)

        if (label.startsWith("img@") && drawVectorIcon(canvas, label.removePrefix("img@"), textColor)) {
            // 代码矢量绘制（shift/退格/回车/麦克风）：不依赖 PNG，
            // 热更新不用传图，深色模式颜色跟键字走。
        } else if (label.startsWith("img@")) {
            drawImageLabel(canvas, label.removePrefix("img@"))
        } else if (label == "ic@lock-outline" || label == "ic@lock-open-outline") {
            drawLockIcon(canvas, textColor, locked = key.isOn)
        } else if (label.isIconFont) {
            drawIcon(canvas, label, textSize.toInt(), textColor, key.keyTextOffsetX, key.keyTextOffsetY)
        } else {
            textPaint.apply {
                color = textColor
                this.textSize = textSize
                typeface = theme.fonts.key
                clearShadowLayer()
            }

            val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft
            val centerY = (height - paddingTop - paddingBottom) / 2f + paddingTop
            val fontMetrics = textPaint.fontMetrics
            val adjustmentY = -(fontMetrics.ascent + fontMetrics.descent) / 2f

            // 字母字形中心下移约3.5px（原图）；数字基线上移4px
            val letterDrop = when {
                label.length == 1 && label[0].isLetter() -> dp(1.5f)
                label.length == 1 && label[0].isDigit() -> -dp(1.7f)
                else -> 0f
            }
            // 全角逗号/句号字形天生靠左下，墨迹居中；句号缩小
            var punctX = 0f; var punctY = 0f
            if (label == "，" || label == ",") { punctX = dp(5.5f); punctY = -dp(4.2f) }
            if (label == "。" || label == ".") {
                punctX = dp(6.4f); punctY = -dp(3.4f)
                if (label == "。") textPaint.textSize = textSize * 0.72f
            }
            canvas.drawText(label, centerX + sp(key.keyTextOffsetX) + punctX, centerY + adjustmentY + sp(key.keyTextOffsetY) + letterDrop + punctY, textPaint)
        }
    }

    private val vectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** 24 单位画布矢量图标，居中绘制；返回 false 表示不是矢量图标、走图片。 */
    private fun drawVectorIcon(canvas: Canvas, path: String, color: Int): Boolean {
        val name = path.substringAfterLast('/').removeSuffix(".png")
        if (name in setOf("zhongying", "zhong", "ying")) {
            // 中/英顺序固定，只换黑灰：中文态中黑英灰，英文态英黑中灰。
            // 副字小一号并上移（上标感），斜杠灰。
            val cx = width / 2f
            val cy = height / 2f
            val english = name == "ying"
            val grey = runCatching {
                val bg = com.osfans.trime.data.theme.ColorManager.currentScope()?.colors?.backColor ?: 0
                if (android.graphics.Color.red(bg) > 200) 0xFF8E929A.toInt() else 0xFFB9BCC4.toInt()
            }.getOrNull() ?: key.getSymbolColor() // 副字加深，不太淡
            textPaint.typeface = theme.fonts.key
            textPaint.textAlign = Paint.Align.LEFT
            // 主字16sp，副字约六成10sp、与主字同基线靠下，斜杠小号不压字
            textPaint.textSize = sp(16f)
            var fm = textPaint.fontMetrics
            val mainY = cy - (fm.ascent + fm.descent) / 2f
            val zhongW = textPaint.measureText("中")
            val yingW = textPaint.measureText("英")
            textPaint.textSize = sp(12f)
            val zhongSubW = textPaint.measureText("中")
            val yingSubW = textPaint.measureText("英")
            val slashW = textPaint.measureText("/") + dp(1f)
            val totalW = (if (english) zhongSubW else zhongW) + slashW +
                (if (english) yingW else yingSubW)
            var x = cx - totalW / 2f + dp(5f) // 中/英簇x678-743（原图），不贴键外
            textPaint.textSize = sp(if (english) 12f else 16f)
            textPaint.color = if (english) grey else color
            canvas.drawText("中", x, mainY, textPaint)
            x += if (english) zhongSubW else zhongW
            textPaint.textSize = sp(12f)
            textPaint.color = grey
            canvas.drawText("/", x + dp(0.5f), mainY, textPaint); x += slashW
            textPaint.textSize = sp(if (english) 16f else 12f)
            textPaint.color = if (english) color else grey
            canvas.drawText("英", x, mainY, textPaint)
            textPaint.textAlign = Paint.Align.CENTER
            return true
        }
        if (name !in setOf("shift", "backspace", "enter", "mic", "spacebar")) return false
        val cx = (width - paddingLeft - paddingRight) / 2f + paddingLeft
        val cy = (height - paddingTop - paddingBottom) / 2f + paddingTop
        // 字形尺寸照原 PNG 在截图里的大小（dp）：shift 约 23 宽，退格 27， 回车 25，麦克风 24
        val sizeDp = when (name) {
            "backspace" -> 26f
            "enter" -> 25f // 回车高25px、竖杆缩短（原图）
            "mic" -> 21f // 麦克风小一号
            "spacebar" -> 32f // 数字键盘空格括号宽约74px
            else -> 22.5f // shift宽42px（原图）
        }
        val scale = dp(sizeDp) / 24f
        canvas.save()
        val iconShiftX = when (name) { "shift" -> dp(-2.3f); "backspace" -> dp(4f); else -> 0f } // Shift x78-118（原图）
        canvas.translate(cx + iconShiftX - 12f * scale, cy - 12f * scale)
        canvas.scale(scale, scale)
        vectorPaint.color = color
        vectorPaint.strokeWidth = 1.55f
        when (name) {
            "shift" -> {
                val p = Path()
                p.moveTo(12f, 4.6f); p.lineTo(20.6f, 12.2f); p.lineTo(15.8f, 12.2f)
                p.lineTo(15.8f, 19.4f); p.lineTo(8.2f, 19.4f); p.lineTo(8.2f, 12.2f)
                p.lineTo(3.4f, 12.2f); p.close()
                canvas.drawPath(p, vectorPaint)
            }
            "backspace" -> {
                val p = Path()
                p.moveTo(8.5f, 6f); p.lineTo(19.5f, 6f)
                p.quadTo(21f, 6f, 21f, 7.5f); p.lineTo(21f, 16.5f)
                p.quadTo(21f, 18f, 19.5f, 18f); p.lineTo(8.5f, 18f)
                p.quadTo(7f, 18f, 5.8f, 16.8f); p.lineTo(3.2f, 13.2f)
                p.quadTo(2.4f, 12f, 3.2f, 10.8f); p.lineTo(5.8f, 7.2f)
                p.quadTo(7f, 6f, 8.5f, 6f); p.close()
                canvas.drawPath(p, vectorPaint)
                canvas.drawLine(11.5f, 9.8f, 16.5f, 14.2f, vectorPaint)
                canvas.drawLine(16.5f, 9.8f, 11.5f, 14.2f, vectorPaint)
            }
            "enter" -> {
                val p = Path()
                p.moveTo(21.5f, 7.6f); p.quadTo(21.5f, 15f, 17.8f, 15f); p.lineTo(4f, 15f) // 右端上弯
                canvas.drawPath(p, vectorPaint)
                val head = Path()
                head.moveTo(8.5f, 10.8f); head.lineTo(3.8f, 15f); head.lineTo(8.5f, 19.2f)
                canvas.drawPath(head, vectorPaint)
            }
            "spacebar" -> {
                // 数字键盘空格：宽括号 ⎵（原图宽74px、高13px、线约3px）
                vectorPaint.strokeWidth = 1.1f
                val p = Path()
                p.moveTo(1.5f, 9f); p.lineTo(1.5f, 14.5f)
                p.quadTo(1.5f, 16f, 3f, 16f); p.lineTo(21f, 16f)
                p.quadTo(22.5f, 16f, 22.5f, 14.5f); p.lineTo(22.5f, 9f)
                canvas.drawPath(p, vectorPaint)
            }
            "mic" -> {
                // 麦克风本体小一号、浅灰；下方是空格括号底线（黑、两端上翘），照原图
                vectorPaint.color = 0xFFB9BCC4.toInt() // 浅灰小麦克风
                vectorPaint.strokeWidth = 1.2f
                canvas.drawRoundRect(RectF(10.1f, 1.8f, 13.9f, 9.2f), 1.9f, 1.9f, vectorPaint)
                canvas.drawArc(RectF(8f, 4.8f, 16f, 12.8f), 0f, 180f, false, vectorPaint)
                canvas.drawLine(12f, 12.8f, 12f, 14.6f, vectorPaint)
                vectorPaint.color = color
                vectorPaint.strokeWidth = 1.25f
                val p = Path()
                // 底托总宽约69px、细线圆角，原图托底在键面下三分之一
                p.moveTo(-2f, 18.6f); p.lineTo(-2f, 20.2f)
                p.quadTo(12f, 22.2f, 26f, 20.2f); p.lineTo(26f, 18.6f) // 平线小弯，不再U形
                canvas.drawPath(p, vectorPaint)
            }
        }
        canvas.restore()
        return true
    }

    /** 符号页锁：开锁=点符号后回主键盘，闭锁=留在符号页。 */
    private fun drawLockIcon(canvas: Canvas, color: Int, locked: Boolean) {
        val cx = (width - paddingLeft - paddingRight) / 2f + paddingLeft
        val cy = (height - paddingTop - paddingBottom) / 2f + paddingTop
        val scale = dp(28f) / 24f // 锁图标加宽
        canvas.save()
        canvas.translate(cx - 12f * scale, cy - 12f * scale)
        canvas.scale(scale, scale)
        vectorPaint.color = color
        vectorPaint.strokeWidth = 1.9f
        canvas.drawRoundRect(RectF(4.2f, 11f, 19.8f, 20.5f), 2.5f, 2.5f, vectorPaint)
        val shackle = Path()
        if (locked) {
            shackle.addArc(RectF(8f, 4f, 16f, 13f), 180f, 180f)
            shackle.lineTo(16f, 11f)
            shackle.moveTo(8f, 9.5f); shackle.lineTo(8f, 11f)
        } else {
            // 开锁：锁梁右端抬起离开锁体
            shackle.addArc(RectF(8f, 3.5f, 16f, 12.5f), 180f, 235f)
            shackle.moveTo(8f, 8f); shackle.lineTo(8f, 11f)
        }
        canvas.drawPath(shackle, vectorPaint)
        canvas.restore()
    }

    private var cachedBitmap: android.graphics.Bitmap? = null
    private var cachedBitmapName: String? = null
    private fun drawImageLabel(canvas: Canvas, path: String) {
        val bmp = if (cachedBitmapName == path) cachedBitmap else {
            val f = listOf(
                DataManager.userDataDir.resolve("backgrounds/$path"),
                DataManager.sharedDataDir.resolve("backgrounds/$path"),
            ).firstOrNull { it.exists() }
            f?.let { BitmapFactory.decodeFile(it.absolutePath) }.also { cachedBitmap = it; cachedBitmapName = path }
        } ?: return
        val availW = width - paddingLeft - paddingRight
        val availH = height - paddingTop - paddingBottom
        val scale = minOf(availW.toFloat() / bmp.width, availH.toFloat() / bmp.height, 1.2f)
        val dw = (bmp.width * scale).toInt(); val dh = (bmp.height * scale).toInt()
        val left = paddingLeft + (availW - dw) / 2; val top = paddingTop + (availH - dh) / 2
        canvas.drawBitmap(bmp, null, Rect(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }

    private fun drawIcon(
        canvas: Canvas,
        iconName: String,
        size: Int,
        color: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        isTop: Boolean? = null,
    ) {
        val halfSize = size / 2

        val cmdName = iconName.toIconName()
        val icon = if (cachedIconName == cmdName) {
            cachedIcon!!
        } else {
            IconicsDrawable(context, cmdName).apply {
                sizeDp = size
            }.also {
                cachedIcon = it
                cachedIconName = cmdName
            }
        }

        icon.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)

        val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + sp(offsetX)

        val centerY = when (isTop) {
            true -> paddingTop + halfSize + sp(offsetY)
            false -> height - paddingBottom - size + sp(offsetY)
            null -> (height - paddingTop - paddingBottom) / 2f + paddingTop + sp(offsetY)
        }

        icon.setBounds(
            (centerX - halfSize).toInt(),
            (centerY - halfSize).toInt(),
            (centerX + halfSize).toInt(),
            (centerY + halfSize).toInt(),
        )
        icon.draw(canvas)
    }

    private fun drawSymbol(canvas: Canvas, text: String, isTop: Boolean = true) {
        if (isTop && keyboardView.hideKeySymbol) return
        if (!isTop && keyboardView.hideKeyHint) return

        val textColor = key.getSymbolColor()
        val textSize = sp(key.symbolTextSize.takeIf { it > 0f } ?: keyboardView.symbolTextSize)
        val offsetX = if (isTop) key.keySymbolOffsetX else key.keyHintOffsetX
        val offsetY = if (isTop) key.keySymbolOffsetY else key.keyHintOffsetY

        if (text.isIconFont) {
            drawIcon(canvas, text, textSize.toInt(), textColor, offsetX, offsetY, isTop)
        } else {
            symbolPaint.apply {
                color = textColor
                this.textSize = textSize
                typeface = theme.fonts.symbol
            }

            val lines = text.split("\n")
            val fontMetrics = symbolPaint.fontMetrics
            val lineHeight = fontMetrics.descent - fontMetrics.ascent
            val totalHeight = lineHeight * lines.size

            val centerX = (width - paddingLeft - paddingRight) / 2f + paddingLeft + sp(offsetX)
            val startY = if (isTop) {
                paddingTop - fontMetrics.top + sp(offsetY) - (totalHeight - lineHeight) / 2
            } else {
                height - paddingBottom - fontMetrics.bottom + sp(offsetY) - (totalHeight - lineHeight) / 2
            }

            for (i in lines.indices) {
                val lineY = startY + lineHeight * i
                canvas.drawText(lines[i], centerX, lineY, symbolPaint)
            }
        }
    }
}
