package com.osfans.trime.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.data.theme.ColorManager

/**
 * 符号页左栏：常用/中文/英文/网址分类块（占 3 行高）+ 锁 + 返回，
 * 右边符号网格 5 行。主题流式布局一行只能放一个左栏键，
 * 6 个左栏项挤不进 5 行，所以左栏由代码绘制、盖在主题预留的空列上。
 *
 * 锁：开锁（默认）点符号上屏后回主键盘；闭锁留在符号页连点。
 */
object SymbolLock {
    @Volatile
    var locked: Boolean = false
}

private class LockIconView(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val density = resources.displayMetrics.density
        val size = 24f * density
        val scale = size / 24f
        c.save()
        c.translate((width - size) / 2f, (height - size) / 2f)
        c.scale(scale, scale)
        paint.color = color
        paint.strokeWidth = 1.9f
        c.drawRoundRect(RectF(5.5f, 11f, 18.5f, 20.5f), 2.5f, 2.5f, paint)
        val shackle = Path()
        if (SymbolLock.locked) {
            shackle.addArc(RectF(8f, 4f, 16f, 13f), 180f, 180f)
            shackle.lineTo(16f, 11f)
            shackle.moveTo(8f, 9.5f); shackle.lineTo(8f, 11f)
        } else {
            // 开锁：锁梁右端抬起、与锁体留明显缺口（原图）
            shackle.addArc(RectF(8f, 3f, 16f, 12f), 180f, 180f)
            shackle.moveTo(8f, 7.5f); shackle.lineTo(8f, 11f)
        }
        c.drawPath(shackle, paint)
        c.restore()
    }
}

fun createSymbolSideBar(
    context: Context,
    currentId: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
): View {
    val density = context.resources.displayMetrics.density
    fun dp(v: Float) = (v * density).toInt()
    val scope = runCatching { ColorManager.currentScope() }.getOrNull()
    val catBg = scope?.colors?.offKeyBackColor ?: 0xFFDDE2E8.toInt()
    val catOnBg = scope?.colors?.hilitedOffKeyBackColor ?: 0xFFCBD1DA.toInt()
    val textColor = scope?.colors?.keyTextColor ?: 0xFF161616.toInt()

    val categories = listOf(
        Triple("sym_mi_common", "常用", "sym_mi_common2"),
        Triple("sym_mi_cn", "中文", "sym_mi_cn2"),
        Triple("sym_mi_en", "英文", "sym_mi_en2"),
        Triple("sym_mi_url", "网址", "sym_mi_url2"),
    )

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    // 分类块：4 项占 3 行高，整块圆角，选中项加深
    val block = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 3.07f) // 分类块374px，锁/返回各122px（原图量）
    }
    categories.forEachIndexed { index, (id, label, longTarget) ->
        block.addView(
            TextView(context).apply {
                text = label
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(textColor)
                val r = dp(8f).toFloat()
                background = GradientDrawable().apply {
                    setColor(if (currentId.startsWith(id)) catOnBg else catBg)
                    cornerRadii = when (index) {
                        0 -> floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                        categories.lastIndex -> floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
                        else -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                setOnClickListener { onSelect(if (currentId == id) longTarget else id) } // 再点当前分类翻到第2页
                // 长按进旧面板（特殊/序号/数学/颜文字），与原主题一致
                setOnLongClickListener { onSelect(longTarget); true }
            },
        )
    }
    root.addView(block)

    // 锁
    root.addView(
        LockIconView(context, textColor).apply {
            contentDescription = "锁定符号页"
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(catBg)
            }
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(5f)
            }
            setOnClickListener {
                SymbolLock.locked = !SymbolLock.locked
                invalidate()
            }
            setOnLongClickListener { true }
        },
    )
    // 返回
    root.addView(
        TextView(context).apply {
            text = "返回"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(textColor)
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
                setColor(catBg)
            }
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(5f)
            }
            setOnClickListener { onBack() }
        },
    )
    return root
}

/**
 * 数字键盘左列：./+- 四个符号在一整条灰键里（照她截图，左列无横分隔），
 * 占上 3 行高；底行「符」是主题键。主题预留左空列，这里盖上。
 */
fun createNumberSideBar(
    context: Context,
    onCommit: (String) -> Unit,
): View {
    val density = context.resources.displayMetrics.density
    fun dp(v: Float) = (v * density).toInt()
    val scope = runCatching { ColorManager.currentScope() }.getOrNull()
    val bg = scope?.colors?.offKeyBackColor ?: 0xFFDDE2E8.toInt()
    val textColor = scope?.colors?.keyTextColor ?: 0xFF161616.toInt()
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(3f), dp(3.5f), dp(3f), dp(3.5f))
    }
    val symbols = listOf(".", "/", "+", "-")
    symbols.forEachIndexed { index, sym ->
        val r = dp(8f).toFloat()
        root.addView(
            TextView(context).apply {
                text = sym
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(textColor)
                background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadii = when (index) {
                        0 -> floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                        symbols.lastIndex -> floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
                        else -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                setOnClickListener { onCommit(sym) }
            },
        )
    }
    return root
}
