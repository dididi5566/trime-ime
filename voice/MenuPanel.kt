package com.osfans.trime.util

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ui.main.MainActivity
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

private fun dpOf(service: TrimeInputMethodService, v: Float): Int =
    (v * service.resources.displayMetrics.density).toInt()

private fun toast(service: TrimeInputMethodService, msg: String) =
    Toast.makeText(service, msg, Toast.LENGTH_SHORT).show()

private fun openSettings(service: TrimeInputMethodService) {
    service.startActivity(
        Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

/** 四格菜单面板：4 列滚动，细线字标+灰字，右上返回，只占键盘区。 */
object MenuPanel {
    private var nightOn = false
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

    fun isShowing() = overlay != null

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }

    fun toggle(service: TrimeInputMethodService) {
        if (overlay != null) { dismiss(); return }
        fun dp(v: Float) = dpOf(service, v)
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEEEFF3.toInt())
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
            setPadding(dp(12f), 0, 0, 0)
            setOnClickListener { dismiss() }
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
                setOnClickListener { onItem(service, label) }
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
        if (service.attachOverlay(root, topOnly = false)) overlay = root
    }

    private fun onItem(service: TrimeInputMethodService, label: String) {
        when (label) {
            "编辑" -> { dismiss(); service.switchKeyboard("edit") }
            "语音", "离线语音" -> { dismiss(); VoiceInput.start(service) }
            "常用语", "个性短语" -> { dismiss(); service.showClipboard(1) }
            "面对面翻译" -> { dismiss(); TranslateBar.toggle(service) }
            "繁体输入" -> {
                dismiss()
                service.toggleRimeOption("s2t") { on ->
                    toast(service, if (on) "繁体输入已开" else "繁体输入已关")
                }
            }
            "夜间模式" -> {
                dismiss()
                val dark = nightOn
                runCatching {
                    ColorManager.setColorScheme(if (dark) "default" else "mi_dark")
                }
                nightOn = !dark
                toast(service, if (dark) "夜间模式已关" else "夜间模式已开")
            }
            "语言切换" -> {
                dismiss()
                service.toggleRimeOption("ascii_mode") { on ->
                    toast(service, if (on) "英文" else "中文")
                }
            }
            "模式切换" -> { dismiss(); KeyboardSelectPanel.toggle(service) }
            "游戏键盘" -> { dismiss(); service.switchKeyboard("func") }
            "隐私输入" -> {
                dismiss()
                service.toggleRimeOption("user_predict_off") { on ->
                    toast(service, if (on) "隐私输入已开，不再联想学习" else "隐私输入已关")
                }
            }
            "祝福语" -> { dismiss(); showBlessings(service) }
            "拍照输入" -> {
                dismiss()
                runCatching {
                    service.startActivity(
                        Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    toast(service, "拍照识别暂无，先打开相机")
                }.onFailure { toast(service, "拍照输入暂无") }
            }
            "意见反馈" -> {
                dismiss()
                runCatching {
                    service.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/dididi5566/trime-ime/issues"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure { toast(service, "打不开反馈页") }
            }
            "皮肤", "字体", "词库", "键盘调节", "音效与振动", "字体大小",
            "定制工具栏", "键盘透明度", "设置",
            -> { dismiss(); openSettings(service) }
            else -> toast(service, "$label 暂无")
        }
    }

    private fun showBlessings(service: TrimeInputMethodService) {
        val phrases = arrayOf(
            "祝你生日快乐，岁岁平安。",
            "新年快乐，万事顺意。",
            "祝你身体健康，心想事成。",
            "愿你前程似锦，一路生花。",
            "谢谢你，辛苦了。",
            "早安，今天也要开心。",
            "晚安，好梦。",
        )
        runCatching {
            val dialog = AlertDialog.Builder(service)
                .setTitle("祝福语")
                .setItems(phrases) { _, which -> service.commitText(phrases[which]) }
                .setNegativeButton("取消", null)
                .create()
            service.showDialog(dialog)
        }.onFailure { toast(service, "祝福语打不开") }
    }
}

/** 键盘选择面板：照截图 8 项，当前 26 键拼音蓝色选中。 */
object KeyboardSelectPanel {
    private var overlay: View? = null
    private val items = listOf(
        "拼9" to "9键拼音", "拼26" to "26键拼音", "EN26" to "26键英文", "拼双" to "双键拼音",
        "半" to "半屏手写", "全" to "全屏手写", "㇏" to "笔画输入", "生" to "生僻字",
    )

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }

    fun toggle(service: TrimeInputMethodService) {
        if (overlay != null) { dismiss(); return }
        MenuPanel.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEEEFF3.toInt())
        }
        val header = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(14f), dp(20f), dp(6f))
        }
        header.addView(TextView(service).apply {
            text = "键盘选择"; textSize = 20f; setTextColor(0xFF333338.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(TextView(service).apply {
            text = "↩"; textSize = 22f; setTextColor(0xFF8E8E93.toInt())
            setPadding(dp(12f), 0, 0, 0)
            setOnClickListener { dismiss() }
        })
        root.addView(header)
        val grid = GridLayout(service).apply { columnCount = 4 }
        for ((icon, label) in items) {
            val selected = label == "26键拼音"
            val cell = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(18f), 0, dp(18f))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener { onItem(service, label) }
            }
            cell.addView(TextView(service).apply {
                text = icon; textSize = 20f; gravity = Gravity.CENTER
                setTextColor(if (selected) 0xFF2E7CF6.toInt() else 0xFF55565A.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setStroke(
                        dp(2f),
                        if (selected) 0xFF2E7CF6.toInt() else 0xFF55565A.toInt(),
                    )
                }
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            })
            cell.addView(TextView(service).apply {
                text = label; textSize = 13f; gravity = Gravity.CENTER
                setTextColor(0xFF9A9AA0.toInt())
                setPadding(0, dp(8f), 0, 0)
            })
            grid.addView(cell)
        }
        root.addView(grid)
        if (service.attachOverlay(root, topOnly = false)) overlay = root
    }

    private fun onItem(service: TrimeInputMethodService, label: String) {
        when (label) {
            "26键拼音" -> {
                dismiss()
                service.setRimeOption("ascii_mode", false)
                service.switchKeyboard("default")
            }
            "26键英文" -> {
                dismiss()
                service.setRimeOption("ascii_mode", true)
                service.switchKeyboard("letter")
            }
            "生僻字" -> {
                dismiss()
                service.setRimeOption("charset_filter", false)
                toast(service, "大字集已开，生僻字可打")
            }
            else -> toast(service, "$label 暂无")
        }
    }
}

/**
 * 翻译条：盖在候选栏位置，键盘照常打字，字进条里不进输入框；
 * 点「译」翻译并把译文上屏，点方向胶囊切换中英方向，取消/关闭退出。
 */
object TranslateBar {
    private var overlay: View? = null
    private var buffer = StringBuilder()
    private var zhToEn = true
    private var bypass = false
    private var textView: TextView? = null
    private var dirView: TextView? = null

    fun isActive() = overlay != null

    /** 输入法上屏时先问这里：翻译模式下字进条里。 */
    fun capture(text: String): Boolean {
        if (overlay == null || bypass) return false
        buffer.append(text)
        refresh()
        return true
    }

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
        buffer = StringBuilder()
        textView = null
        dirView = null
    }

    fun toggle(service: TrimeInputMethodService) {
        if (overlay != null) { dismiss(); return }
        MenuPanel.dismiss()
        KeyboardSelectPanel.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val root = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFEEEFF3.toInt())
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }
        val pill = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(22f).toFloat()
                setColor(Color.WHITE)
            }
            setPadding(dp(6f), dp(4f), dp(14f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        dirView = TextView(service).apply {
            text = "中→英 ▾"; textSize = 15f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(0xFF2E7CF6.toInt())
            }
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setOnClickListener {
                zhToEn = !zhToEn
                text = if (zhToEn) "中→英 ▾" else "英→中 ▾"
            }
        }
        pill.addView(dirView)
        pill.addView(TextView(service).apply {
            text = "译"; textSize = 16f; setTextColor(0xFF333338.toInt())
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2f), 0xFF333338.toInt())
            }
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = dp(8f)
            }
            setOnClickListener { translate(service) }
        })
        textView = TextView(service).apply {
            text = "在此输入要翻译的语句"; textSize = 15f
            setTextColor(0xFFB9BCC3.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(dp(10f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        pill.addView(textView)
        pill.addView(TextView(service).apply {
            text = "⌫"; textSize = 17f; setTextColor(0xFF8E8E93.toInt())
            setPadding(dp(8f), dp(4f), dp(2f), dp(4f))
            setOnClickListener {
                if (buffer.isNotEmpty()) {
                    buffer.deleteCharAt(buffer.length - 1)
                    refresh()
                }
            }
        })
        root.addView(pill)
        root.addView(TextView(service).apply {
            text = "取消"; textSize = 17f; setTextColor(0xFF333338.toInt())
            setPadding(dp(14f), dp(6f), dp(2f), dp(6f))
            setOnClickListener { dismiss() }
        })
        if (service.attachOverlay(root, topOnly = true)) overlay = root
    }

    private fun refresh() {
        textView?.apply {
            if (buffer.isEmpty()) {
                text = "在此输入要翻译的语句"
                setTextColor(0xFFB9BCC3.toInt())
            } else {
                text = buffer.toString()
                setTextColor(0xFF333338.toInt())
            }
        }
    }

    private fun translate(service: TrimeInputMethodService) {
        val query = buffer.toString().trim()
        if (query.isEmpty()) { toast(service, "先打要翻译的话"); return }
        textView?.text = "翻译中..."
        Thread {
            val result = runCatching {
                val pair = if (zhToEn) "zh-CN|en" else "en|zh-CN"
                val url = "https://api.mymemory.translated.net/get?q=" +
                    URLEncoder.encode(query, "UTF-8") + "&langpair=" + pair
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                val body = conn.inputStream.bufferedReader().readText()
                JSONObject(body).getJSONObject("responseData")
                    .getString("translatedText")
            }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (result.isNullOrBlank()) {
                    refresh()
                    toast(service, "翻译失败，检查网络再试")
                } else {
                    bypass = true
                    service.commitText(result)
                    bypass = false
                    dismiss()
                }
            }
        }.start()
    }
}
