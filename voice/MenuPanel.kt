package com.osfans.trime.util

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ui.main.MainActivity

/** 四格菜单面板（照搜狗小米版截图：细线图标+灰字，4列滚动，右上返回）。 */
object MenuPanel {
    private var overlay: View? = null
    private val items = listOf(
        "〈I〉" to "编辑", "🎙" to "语音", "👕" to "皮肤", "T" to "字体",
        "A" to "词库", "💬" to "常用语", "🤖" to "助手", "💬" to "面对面翻译",
        "Biu" to "BiuBiu神器", "字" to "拍照输入", "♡" to "祝福语", "繁" to "繁体输入",
        "🎙" to "离线语音", "📱" to "跨屏输入", "☾" to "夜间模式", "⤢" to "键盘调节",
        "🔊" to "音效与振动", "T" to "字体大小", "⊞" to "定制工具栏", "🎮" to "游戏键盘",
        "🌐" to "语言切换", "⇄" to "模式切换", "⚙" to "设置", "◐" to "键盘透明度",
        "A≡" to "个性短语", "🛡" to "隐私输入", "?" to "意见反馈",
    )

    fun toggle(service: TrimeInputMethodService) {
        val decor = service.window?.window?.decorView as? ViewGroup ?: return
        overlay?.let { decor.removeView(it); overlay = null; return }
        val d = service.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEEEFF3.toInt())
            layoutParams = FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = dp(52f) }
        }
        val header = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(14f), dp(20f), dp(6f))
        }
        header.addView(TextView(service).apply {
            text = "颜拓"; textSize = 19f; setTextColor(0xFF55565A.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(TextView(service).apply {
            text = "↩"; textSize = 22f; setTextColor(0xFF8E8E93.toInt())
            setOnClickListener { toggle(service) }
        })
        root.addView(header)
        val grid = GridLayout(service).apply { columnCount = 4 }
        for ((icon, label) in items) {
            val cell = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(16f), 0, dp(16f))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    when (label) {
                        "设置", "音效与振动", "字体大小", "键盘调节", "定制工具栏" -> {
                            toggle(service)
                            service.startActivity(Intent(service, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        "语音", "离线语音" -> { toggle(service); VoiceInput.start(service) }
                        else -> Toast.makeText(service, label, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            cell.addView(TextView(service).apply {
                text = icon; textSize = 26f; gravity = Gravity.CENTER
                setTextColor(0xFF55565A.toInt())
            })
            cell.addView(TextView(service).apply {
                text = label; textSize = 13f; gravity = Gravity.CENTER
                setTextColor(0xFF9A9AA0.toInt())
                setPadding(0, dp(6f), 0, 0)
            })
            grid.addView(cell)
        }
        root.addView(ScrollView(service).apply { addView(grid) })
        overlay = root
        decor.addView(root)
    }
}
