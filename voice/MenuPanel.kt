package com.osfans.trime.util

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ui.main.MainActivity
import com.osfans.trime.ui.main.NavigationRoute
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

private fun dpOf(service: TrimeInputMethodService, v: Float): Int =
    (v * service.resources.displayMetrics.density).toInt()

private fun menuLabelColor(colors: PanelColors): Int =
    if (colors.bg == 0xFFEEEFF3.toInt() || Color.red(colors.bg) > 200) {
        0xFF8E8E93.toInt()
    } else {
        colors.sub
    }

private fun toast(service: TrimeInputMethodService, msg: String) =
    Toast.makeText(service, msg, Toast.LENGTH_SHORT).show()

/**
 * 面板配色：读主题当前生效方案，深色模式自动跟随（mi_dark 背景 #1E1E22），
 * 不再写死浅色。主题没就绪时回退浅色常量。
 */
internal class PanelColors private constructor(
    val bg: Int, val card: Int, val text: Int, val sub: Int,
    val icon: Int, val chip: Int, val hint: Int,
) {
    companion object {
        fun current(): PanelColors {
            val scope = runCatching { ColorManager.currentScope() }.getOrNull()
            if (scope == null) {
                return PanelColors(
                    0xFFEEEFF3.toInt(), Color.WHITE, 0xFF333338.toInt(),
                    0xFF9A9AA0.toInt(), 0xFF55565A.toInt(), 0xFFE2E4E9.toInt(),
                    0xFFB9BCC3.toInt(),
                )
            }
            val c = scope.colors
            val dark = isDark(c.backColor)
            return PanelColors(
                bg = c.backColor,
                card = c.keyBackColor,
                text = c.keyTextColor,
                sub = c.commentTextColor,
                icon = runCatching { scope.color("toolbar_icon_color") }
                    .getOrDefault(c.candidateTextColor),
                chip = c.offKeyBackColor,
                hint = c.keySymbolColor,
            ).also { if (!dark) return it.copy(icon = 0xFF55565A.toInt(), sub = 0xFF55565A.toInt()) }
        }

        private fun isDark(color: Int): Boolean {
            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
            return (0.299 * r + 0.587 * g + 0.114 * b) < 128
        }
    }

    private fun copy(icon: Int = this.icon, sub: Int = this.sub) = PanelColors(bg, card, text, sub, icon, chip, hint)
}

/** 头像配色：登录账号可选，存本地。 */
internal val AVATAR_PALETTES = listOf(
    intArrayOf(0xFF7C6CF0.toInt(), 0xFF4A90E2.toInt(), 0xFF2FC3E6.toInt()),
    intArrayOf(0xFFFF8A65.toInt(), 0xFFFF5E8A.toInt(), 0xFFC86DD7.toInt()),
    intArrayOf(0xFF43CEA2.toInt(), 0xFF185A9D.toInt(), 0xFF2FC3E6.toInt()),
    intArrayOf(0xFFF6C453.toInt(), 0xFFF08A24.toInt(), 0xFFE4572E.toInt()),
    intArrayOf(0xFF5B5BD6.toInt(), 0xFF8E44AD.toInt(), 0xFFD63384.toInt()),
    intArrayOf(0xFF11998E.toInt(), 0xFF38EF7D.toInt(), 0xFF11998E.toInt()),
)

/** 本地账号：名字/头像配色/登录态存 SharedPreferences，默认她本人颜拓已登录。 */
internal object AccountStore {
    private fun sp(ctx: android.content.Context) =
        ctx.getSharedPreferences("account", android.content.Context.MODE_PRIVATE)
    fun name(ctx: android.content.Context): String = sp(ctx).getString("name", "颜拓") ?: "颜拓"
    fun loggedIn(ctx: android.content.Context): Boolean = sp(ctx).getBoolean("logged_in", true)
    fun palette(ctx: android.content.Context): Int =
        sp(ctx).getInt("palette", 0).coerceIn(0, AVATAR_PALETTES.lastIndex)
    fun login(ctx: android.content.Context, name: String) =
        sp(ctx).edit().putString("name", name).putBoolean("logged_in", true).apply()
    fun logout(ctx: android.content.Context) =
        sp(ctx).edit().putBoolean("logged_in", false).apply()
    fun setPalette(ctx: android.content.Context, index: Int) =
        sp(ctx).edit().putInt("palette", index).apply()
}

/** 头像：渐变圆 + 白色名字首字，不放真人照片。 */
internal class AvatarView(
    context: android.content.Context,
    private val letter: String = "颜",
    private val paletteIndex: Int = 0,
) : View(context) {
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val r = minOf(width, height) / 2f
        val cx = width / 2f; val cy = height / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                AVATAR_PALETTES[paletteIndex.coerceIn(0, AVATAR_PALETTES.lastIndex)],
                null, android.graphics.Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, r, paint)
        // 右上高光，立体一点
        val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(
                cx - r * 0.35f, cy - r * 0.45f, r * 0.9f,
                0x55FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP,
            )
        }
        c.drawCircle(cx, cy, r, gloss)
        textPaint.textSize = r * 1.05f
        val fm = textPaint.fontMetrics
        c.drawText(letter, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }
}

/**
 * 深链到设置子页：MainActivity.processIntent 认 ACTION_RUN + EXTRA_SETTINGS_ROUTE，
 * 先 pop 回主页再 navigate(route)，已开着的设置页也会被带到目标页。
 * 默认 Main = 设置主页。
 */
private fun openSettings(
    service: TrimeInputMethodService,
    route: NavigationRoute = NavigationRoute.Main,
) {
    service.startActivity(
        Intent(service, MainActivity::class.java).apply {
            action = Intent.ACTION_RUN
            putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, route)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
    )
}

/** 四格菜单图标：统一细线矢量绘制（24 单位画布，线宽 1.45），不用 emoji。 */
private enum class MenuIcon {
    EDIT, VOICE, SKIN, FONT, DICT, PHRASE, FACE_TRANSLATE,
    PHOTO, BLESSING, TRADITIONAL, OFFLINE_VOICE, CROSS_SCREEN,
    NIGHT, KEYBOARD_ADJUST, SOUND, FONT_SIZE, TOOLBAR, GAME,
    LANGUAGE, MODE, SETTINGS, TRANSPARENCY, CUSTOM_PHRASE, PRIVACY,
    FEEDBACK, RETURN, AVATAR, KEYBOARD, CLIPBOARD,
}

private class MenuIconView(
    context: android.content.Context,
    private val kind: MenuIcon,
    iconColor: Int = 0xFF55565A.toInt(),
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.45f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = iconColor
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = iconColor
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = iconColor
        textAlign = Paint.Align.CENTER
    }

    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) =
        c.drawLine(x1, y1, x2, y2, paint)

    private fun poly(c: Canvas, vararg pts: Float, close: Boolean = false) {
        val p = Path()
        p.moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) { p.lineTo(pts[i], pts[i + 1]); i += 2 }
        if (close) p.close()
        c.drawPath(p, paint)
    }

    private fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float = 3f) =
        c.drawRoundRect(RectF(l, t, r, b), rad, rad, paint)

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float) {
        textPaint.textSize = size
        c.drawText(s, x, y + size * 0.36f, textPaint)
    }

    private fun mic(c: Canvas, cx: Float, top: Float, w: Float, h: Float) {
        box(c, cx - w / 2, top, cx + w / 2, top + h, w / 2)
        c.drawArc(
            RectF(cx - w, top + h * 0.35f, cx + w, top + h * 1.45f),
            0f, 180f, false, paint,
        )
        line(c, cx, top + h * 1.45f, cx, top + h * 1.8f)
    }

    private fun bubble(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val p = Path()
        p.moveTo(l + 3, t)
        p.lineTo(r - 3, t); p.quadTo(r, t, r, t + 3)
        p.lineTo(r, b - 3); p.quadTo(r, b, r - 3, b)
        p.lineTo(l + 8, b); p.lineTo(l + 4, b + 3.5f); p.lineTo(l + 4, b)
        p.lineTo(l + 3, b); p.quadTo(l, b, l, b - 3)
        p.lineTo(l, t + 3); p.quadTo(l, t, l + 3, t)
        p.close()
        c.drawPath(p, paint)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val s = minOf(width, height) / 24f
        c.translate((width - 24 * s) / 2, (height - 24 * s) / 2)
        c.scale(s, s)
        when (kind) {
            MenuIcon.EDIT -> {
                poly(c, 7f, 8f, 4f, 12f, 7f, 16f)
                poly(c, 17f, 8f, 20f, 12f, 17f, 16f)
                line(c, 12f, 6f, 12f, 18f)
                line(c, 9.5f, 6f, 14.5f, 6f); line(c, 9.5f, 18f, 14.5f, 18f)
            }
            MenuIcon.VOICE -> mic(c, 12f, 3.5f, 5f, 9.5f)
            MenuIcon.SKIN -> {
                // 线框上衣+星，与其它图标统一描边，不用实心蓝。
                val p = Path()
                p.moveTo(9f, 4f); p.lineTo(4.5f, 6.5f); p.lineTo(6f, 11f)
                p.lineTo(8f, 10f); p.lineTo(8f, 20f); p.lineTo(16f, 20f)
                p.lineTo(16f, 10f); p.lineTo(18f, 11f); p.lineTo(19.5f, 6.5f)
                p.lineTo(15f, 4f); p.quadTo(12f, 7.5f, 9f, 4f); p.close()
                c.drawPath(p, paint)
                val star = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 3.2f else 1.4f
                    val a = Math.toRadians(i * 36.0 - 90)
                    val x = 12 + r * kotlin.math.cos(a).toFloat()
                    val y = 13.8f + r * kotlin.math.sin(a).toFloat()
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                c.drawPath(star, paint)
            }
            MenuIcon.FONT -> {
                c.drawArc(RectF(8.5f, 3f, 15.5f, 10f), 180f, 180f, false, paint)
                poly(c, 5f, 8f, 19f, 8f, 18f, 20.5f, 6f, 20.5f, close = true)
                text(c, "T", 12f, 15.5f, 8f)
            }
            MenuIcon.DICT -> { box(c, 4.5f, 4.5f, 19.5f, 19.5f, 3.5f); text(c, "A", 12f, 12.5f, 10f) }
            MenuIcon.PHRASE -> {
                bubble(c, 4f, 4.5f, 20f, 15.5f)
                line(c, 8f, 9f, 16f, 9f); line(c, 8f, 12.5f, 13.5f, 12.5f)
            }
            MenuIcon.FACE_TRANSLATE -> {
                box(c, 9f, 4f, 20.5f, 14f, 3f)
                bubble(c, 3.5f, 9f, 15.5f, 17.5f)
                line(c, 6.5f, 12.2f, 12.5f, 12.2f); line(c, 6.5f, 15f, 10.5f, 15f)
            }
            MenuIcon.PHOTO -> {
                poly(c, 9f, 4.5f, 4.5f, 4.5f, 4.5f, 9f)
                poly(c, 15f, 4.5f, 19.5f, 4.5f, 19.5f, 9f)
                poly(c, 19.5f, 15f, 19.5f, 19.5f, 15f, 19.5f)
                poly(c, 9f, 19.5f, 4.5f, 19.5f, 4.5f, 15f)
                text(c, "字", 12f, 12.5f, 9f)
            }
            MenuIcon.BLESSING -> {
                bubble(c, 4f, 4.5f, 20f, 15.5f)
                val p = Path()
                p.moveTo(12f, 14f)
                p.cubicTo(7.5f, 11f, 8f, 7.5f, 10f, 7.5f)
                p.cubicTo(11.2f, 7.5f, 12f, 8.5f, 12f, 9.2f)
                p.cubicTo(12f, 8.5f, 12.8f, 7.5f, 14f, 7.5f)
                p.cubicTo(16f, 7.5f, 16.5f, 11f, 12f, 14f)
                c.drawPath(p, paint)
            }
            MenuIcon.TRADITIONAL -> text(c, "繁", 12f, 12.5f, 17f)
            MenuIcon.OFFLINE_VOICE -> {
                paint.pathEffect = DashPathEffect(floatArrayOf(2.4f, 2f), 0f)
                c.drawCircle(12f, 12f, 8.5f, paint)
                paint.pathEffect = null
                mic(c, 12f, 7f, 4f, 6.5f)
            }
            MenuIcon.CROSS_SCREEN -> {
                box(c, 9.5f, 4f, 20.5f, 15f, 2.5f)
                box(c, 3.5f, 9f, 14.5f, 20f, 2.5f)
                mic(c, 9f, 11.5f, 3.4f, 4.5f)
            }
            MenuIcon.NIGHT -> {
                val p = Path()
                p.addArc(RectF(4f, 3f, 20f, 19f), 40f, 280f)
                p.arcTo(RectF(8.5f, 1.5f, 23.5f, 16.5f), -56f, -230f, false)
                p.close()
                c.drawPath(p, paint)
            }
            MenuIcon.KEYBOARD_ADJUST -> {
                box(c, 4f, 4f, 20f, 20f, 3.5f)
                line(c, 9f, 15f, 15f, 9f)
                poly(c, 11f, 8.8f, 15.2f, 8.8f, 15.2f, 13f)
                poly(c, 13f, 15.2f, 8.8f, 15.2f, 8.8f, 11f)
            }
            MenuIcon.SOUND -> {
                poly(c, 4f, 10f, 8f, 10f, 13f, 6f, 13f, 18f, 8f, 14f, 4f, 14f, close = true)
                poly(c, 16f, 9f, 18f, 12f, 16f, 15f)
                poly(c, 18.8f, 7f, 21f, 12f, 18.8f, 17f)
            }
            MenuIcon.FONT_SIZE -> { box(c, 4.5f, 4.5f, 19.5f, 19.5f, 3.5f); text(c, "T", 12f, 12.5f, 10f) }
            MenuIcon.TOOLBAR -> {
                box(c, 4f, 5f, 20f, 19f, 3f)
                line(c, 4f, 9.5f, 20f, 9.5f)
                line(c, 12f, 12f, 12f, 17f); line(c, 9.5f, 14.5f, 14.5f, 14.5f)
            }
            MenuIcon.GAME -> {
                box(c, 3.5f, 8f, 20.5f, 17.5f, 4.5f)
                line(c, 8f, 10.8f, 8f, 14.8f); line(c, 6f, 12.8f, 10f, 12.8f)
                c.drawCircle(16f, 12.8f, 1.7f, paint)
            }
            MenuIcon.LANGUAGE -> {
                c.drawCircle(12f, 12f, 8f, paint)
                c.drawOval(RectF(8f, 4f, 16f, 20f), paint)
                line(c, 4f, 12f, 20f, 12f)
            }
            MenuIcon.MODE -> {
                box(c, 4f, 4f, 20f, 20f, 3.5f)
                line(c, 8f, 10f, 15.5f, 10f); poly(c, 13.5f, 8f, 15.8f, 10f, 13.5f, 12f)
                line(c, 16f, 14.5f, 8.5f, 14.5f); poly(c, 10.5f, 12.5f, 8.2f, 14.5f, 10.5f, 16.5f)
            }
            MenuIcon.SETTINGS -> {
                val p = Path()
                for (i in 0 until 16) {
                    val r = if (i % 2 == 0) 8.6f else 6.8f
                    val a = Math.toRadians(i * 22.5 - 90)
                    val x = 12 + r * kotlin.math.cos(a).toFloat()
                    val y = 12 + r * kotlin.math.sin(a).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                c.drawPath(p, paint)
                c.drawCircle(12f, 12f, 3.1f, paint)
            }
            MenuIcon.TRANSPARENCY -> {
                box(c, 4f, 4f, 20f, 20f, 3.5f)
                line(c, 8.5f, 15.5f, 15.5f, 8.5f)
                c.drawCircle(8.5f, 15.5f, 2f, paint)
                c.drawCircle(15.5f, 8.5f, 2f, paint)
            }
            MenuIcon.CUSTOM_PHRASE -> {
                box(c, 8.5f, 4f, 20f, 15.5f, 2.5f)
                box(c, 4f, 8.5f, 15.5f, 20f, 2.5f)
                text(c, "A", 8f, 14.8f, 7.5f)
                line(c, 11.5f, 12.5f, 14f, 12.5f); line(c, 11.5f, 15.5f, 14f, 15.5f)
            }
            MenuIcon.PRIVACY -> {
                val p = Path()
                p.moveTo(12f, 3.5f); p.lineTo(19f, 6f); p.lineTo(19f, 12f)
                p.cubicTo(19f, 16.5f, 15.8f, 19.2f, 12f, 20.5f)
                p.cubicTo(8.2f, 19.2f, 5f, 16.5f, 5f, 12f)
                p.lineTo(5f, 6f); p.close()
                c.drawPath(p, paint)
                poly(c, 9.2f, 12f, 11.2f, 14f, 15f, 9.8f)
            }
            MenuIcon.FEEDBACK -> {
                bubble(c, 4f, 4.5f, 20f, 15.5f)
                text(c, "?", 12f, 10.8f, 10f)
            }
            MenuIcon.RETURN -> {
                poly(c, 10f, 5f, 5f, 10f, 10f, 15f)
                val p = Path()
                p.moveTo(5f, 10f); p.lineTo(14f, 10f)
                p.quadTo(19f, 10f, 19f, 15.5f)
                c.drawPath(p, paint)
            }
            MenuIcon.AVATAR -> {
                c.drawCircle(12f, 9.2f, 3.1f, paint)
                c.drawArc(RectF(6f, 12.5f, 18f, 21f), 180f, 180f, false, paint)
            }
            MenuIcon.KEYBOARD -> {
                box(c, 3f, 6f, 21f, 18f, 2.5f)
                for (x in listOf(6.5f, 9.8f, 13.1f, 16.4f)) {
                    c.drawCircle(x, 10f, 0.8f, fill)
                    c.drawCircle(x, 13f, 0.8f, fill)
                }
                line(c, 8f, 16f, 16f, 16f)
            }
            MenuIcon.CLIPBOARD -> {
                box(c, 8.5f, 4f, 20.5f, 16f, 2.5f)
                box(c, 3.5f, 8f, 15.5f, 20f, 2.5f)
                line(c, 6.5f, 12f, 12.5f, 12f); line(c, 6.5f, 15.5f, 12.5f, 15.5f)
            }
        }
    }
}

/** 四格菜单面板：4 列滚动，细线图标+灰字，顶栏头像+颜拓+返回，只占键盘区。 */
object MenuPanel {
    private var overlay: View? = null
    private val items = listOf(
        MenuIcon.EDIT to "编辑", MenuIcon.VOICE to "语音",
        MenuIcon.SKIN to "皮肤", MenuIcon.FONT to "字体",
        MenuIcon.DICT to "词库", MenuIcon.PHRASE to "常用语",
        MenuIcon.FACE_TRANSLATE to "面对面翻译", MenuIcon.PHOTO to "拍照输入",
        MenuIcon.BLESSING to "祝福语", MenuIcon.TRADITIONAL to "繁体输入",
        MenuIcon.OFFLINE_VOICE to "离线语音", MenuIcon.CROSS_SCREEN to "跨屏输入",
        MenuIcon.NIGHT to "夜间模式", MenuIcon.KEYBOARD_ADJUST to "键盘调节",
        MenuIcon.SOUND to "音效与振动", MenuIcon.FONT_SIZE to "字体大小",
        MenuIcon.TOOLBAR to "定制工具栏", MenuIcon.GAME to "游戏键盘",
        MenuIcon.LANGUAGE to "语言切换", MenuIcon.MODE to "模式切换",
        MenuIcon.SETTINGS to "设置", MenuIcon.TRANSPARENCY to "键盘透明度",
        MenuIcon.CUSTOM_PHRASE to "个性短语", MenuIcon.PRIVACY to "隐私输入",
        MenuIcon.FEEDBACK to "意见反馈",
    )

    fun isShowing() = overlay?.parent != null

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }

    fun toggle(service: TrimeInputMethodService) {
        if (isShowing()) { dismiss(); return }
        overlay = null // 旧面板已被换掉的 InputView 带走，别误判成还在显示
        KeyboardSelectPanel.dismiss()
        TranslateBar.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
        }
        // 顶栏照截图：圆形头像 + 名字 = 登录账号显示处，点进软件内「我的」个人页。
        val header = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40f), dp(12f), dp(32f), dp(2f))
        }
        val accountName = AccountStore.name(service)
        val loggedIn = AccountStore.loggedIn(service)
        val accountArea = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            contentDescription = "我的账号"
            setOnClickListener { dismiss(); MyPage.show(service) }
        }
        accountArea.addView(
            AvatarView(
                service,
                if (loggedIn) accountName.take(1).ifEmpty { "颜" } else "登",
                AccountStore.palette(service),
            ).apply { layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f)) },
        )
        accountArea.addView(TextView(service).apply {
            text = if (loggedIn) accountName else "点击登录"
            textSize = 16f; setTextColor(menuLabelColor(colors))
            setPadding(dp(11f), 0, 0, 0)
        })
        header.addView(accountArea)
        header.addView(MenuIconView(service, MenuIcon.RETURN, colors.icon).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42f), dp(30f))
            setOnClickListener { dismiss() }
        })
        root.addView(header)
        val grid = GridLayout(service).apply { columnCount = 4 }
        for ((icon, label) in items) {
            val cell = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(16f), 0, dp(13f))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener { onItem(service, label) }
            }
            // 图标照截图约 55px（截图宽 921px）：30dp 画布内 24 单位字形。
            cell.addView(MenuIconView(service, icon, colors.icon).apply {
                layoutParams = LinearLayout.LayoutParams(dp(27f), dp(27f))
            })
            // 照她截图所有标签同色同大小，不用灰度区分暂无项（点了会提示暂无）。
            val active = when (label) {
                "夜间模式" -> runCatching {
                    val schemes = ThemeManager.activeTheme.presetColorSchemes
                    ColorManager.activeColorScheme == schemes["mi_dark"]
                }.getOrDefault(false)
                "隐私输入" -> service.getSharedPreferences("menu_panel", android.content.Context.MODE_PRIVATE)
                    .getBoolean("privacy_on", false)
                else -> false
            }
            cell.addView(TextView(service).apply {
                text = if (active) "$label·开" else label
                textSize = 13f; gravity = Gravity.CENTER
                setTextColor(if (active) 0xFF2E7CF6.toInt() else menuLabelColor(colors))
                setPadding(0, dp(7f), 0, 0)
            })
            grid.addView(cell)
        }
        root.addView(ScrollView(service).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            addView(grid)
        })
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
                // simplification 语义是反的：开=简体输出，关=繁体输出。
                service.toggleRimeOption("simplification") { simplified ->
                    toast(service, if (simplified) "繁体输入已关" else "繁体输入已开")
                }
            }
            "夜间模式" -> {
                dismiss()
                // 以 ColorManager 当前生效方案为真相源，不自己记一个会漂移的开关：
                // 系统深色/设置里改过方案后，这里读到的仍是真的。
                val schemes = runCatching { ThemeManager.activeTheme.presetColorSchemes }
                    .getOrNull()
                val darkScheme = schemes?.get("mi_dark")
                if (darkScheme == null) {
                    toast(service, "夜间模式暂无")
                } else {
                    val dark = runCatching { ColorManager.activeColorScheme == darkScheme }
                        .getOrDefault(false)
                    runCatching {
                        // 手动切换就别再跟随系统，否则白天选深色会被解析器弹回浅色。
                        ThemeManager.prefs.followSystemDayNight.setValue(false)
                        ColorManager.setColorScheme(if (dark) "default" else "mi_dark")
                    }.onSuccess {
                        toast(service, if (dark) "夜间模式已关" else "夜间模式已开")
                    }.onFailure { toast(service, "夜间模式切换失败") }
                }
            }
            "语言切换" -> {
                dismiss()
                service.toggleRimeOption("ascii_mode") { on ->
                    toast(service, if (on) "英文" else "中文")
                }
            }
            "模式切换" -> { dismiss(); KeyboardSelectPanel.toggle(service) }
            // 没有真游戏布局就说暂无，别拿 func 键盘冒充。
            "游戏键盘" -> toast(service, "游戏键盘暂无")
            "隐私输入" -> {
                dismiss()
                // 没有 user_predict_off 这个 rime 选项，拨它等于撒谎。
                // 真关：剪贴板收集、剪贴板建议条、内联建议；toast 只说真做到的。
                val sp = service.getSharedPreferences("menu_panel", android.content.Context.MODE_PRIVATE)
                val on = !sp.getBoolean("privacy_on", false)
                sp.edit().putBoolean("privacy_on", on).apply()
                val prefs = AppPrefs.defaultInstance()
                if (on) {
                    prefs.clipboard.clipboardListening.setValue(false)
                    prefs.clipboard.clipboardSuggestion.setValue(false)
                    prefs.general.inlineSuggestions.setValue(false)
                    toast(service, "隐私输入已开：剪贴板收集与建议条已关")
                } else {
                    prefs.clipboard.clipboardListening.setValue(true)
                    prefs.clipboard.clipboardSuggestion.setValue(true)
                    prefs.general.inlineSuggestions.setValue(true)
                    toast(service, "隐私输入已关，剪贴板收集与建议条已恢复")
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
            // 皮肤=键盘样式页（主题/配色）；字体/字体大小/键盘透明度没有独立设置项，
            // 都在主题文件里定义，最接近的就是键盘样式页。
            "皮肤", "字体", "字体大小", "键盘透明度" -> {
                dismiss(); openSettings(service, NavigationRoute.Theme)
            }
            "定制工具栏" -> {
                dismiss(); openSettings(service, NavigationRoute.VirtualKeyboard)
            }
            "词库" -> { dismiss(); openSettings(service, NavigationRoute.UserDict) }
            // 音效与振动、隐藏输入工具栏（定制工具栏最接近项）都在虚拟键盘页。
            "键盘调节", "音效与振动" ->
                { dismiss(); openSettings(service, NavigationRoute.VirtualKeyboard) }
            "设置" -> { dismiss(); openSettings(service) }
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

    fun isShowing() = overlay?.parent != null

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }

    fun toggle(service: TrimeInputMethodService) {
        if (isShowing()) { dismiss(); return }
        overlay = null
        MenuPanel.dismiss()
        TranslateBar.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
        }
        val header = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(6f), dp(20f), dp(0f))
        }
        header.addView(TextView(service).apply {
            text = "键盘选择"; textSize = 18f; setTextColor(colors.text)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        header.addView(TextView(service).apply {
            text = "↩"; textSize = 32f; setTextColor(colors.sub)
            setPadding(dp(12f), 0, 0, 0)
            setOnClickListener { dismiss() }
        })
        root.addView(header)
        val grid = GridLayout(service).apply { columnCount = 4 }
        // 选中态读真相：当前键盘 id + ascii_mode，不写死 26 键拼音。
        val currentId = KeyboardWindow.currentKeyboardId
        val ascii = service.isAsciiMode()
        for ((icon, label) in items) {
            val selected = when (label) {
                "26键英文" -> ascii || currentId == "letter"
                // 从数字/符号页进来 currentId 不是主键盘时，默认选中26键拼音（深色也生效）
                "26键拼音" -> !ascii && currentId !in setOf("9jian", "wanxiang_t9", "letter")
                "9键拼音" -> currentId in setOf("9jian", "wanxiang_t9")
                else -> false
            }
            val cell = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener { onItem(service, label) }
                // 其余不置灰：手写/笔画/双键照原图正常显示，点了提示暂无
            }
            // 小方框图标+下标灰标签，选中蓝框蓝字
            cell.addView(TextView(service).apply {
                text = icon; textSize = 13f; gravity = Gravity.CENTER; maxLines = 1
                setTextColor(if (selected) 0xFF2E7CF6.toInt() else colors.icon)
                background = GradientDrawable().apply {
                    cornerRadius = dp(9f).toFloat()
                    setStroke(
                        dp(1.6f),
                        if (selected) 0xFF2E7CF6.toInt() else colors.hint,
                    )
                    if (selected) setColor(0x1A2E7CF6)
                }
                layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            })
            cell.addView(TextView(service).apply {
                text = label
                textSize = 12f; gravity = Gravity.CENTER
                setTextColor(if (selected) 0xFF2E7CF6.toInt() else menuLabelColor(colors))
                setPadding(0, dp(4f), 0, 0)
            })
            grid.addView(cell)
        }
        // 下半屏：输入选项（真开关，状态读 Rime 真值），不再空着。
        val body = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        body.addView(grid)
        body.addView(TextView(service).apply {
            text = "输入选项"; textSize = 15f; setTextColor(colors.text)
            setPadding(dp(20f), dp(6f), dp(20f), dp(0f))
        })
        fun optionRow(label: String, desc: String, option: String, invert: Boolean) {
            val row = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat(); setColor(colors.card)
                }
                setPadding(dp(16f), dp(7f), dp(12f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    marginStart = dp(16f); marginEnd = dp(16f); topMargin = dp(5f)
                }
            }
            val col = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            col.addView(TextView(service).apply {
                text = label; textSize = 15f; setTextColor(colors.text)
            })
            col.addView(TextView(service).apply {
                text = desc; textSize = 11f; setTextColor(colors.sub)
                setPadding(dp(8f), 0, 0, 0)
            })
            row.addView(col)
            val pill = TextView(service).apply {
                text = "…"; textSize = 13f; gravity = Gravity.CENTER
                setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
            }
            fun paintPill(on: Boolean) {
                pill.text = if (on) "已开" else "已关"
                pill.setTextColor(if (on) 0xFFFFFFFF.toInt() else colors.sub)
                pill.background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat()
                    setColor(if (on) 0xFF2E7CF6.toInt() else colors.chip)
                }
            }
            row.addView(pill)
            service.getRimeOption(option) { v -> paintPill(if (invert) !v else v) }
            row.setOnClickListener {
                service.toggleRimeOption(option) { v ->
                    val on = if (invert) !v else v
                    paintPill(on)
                    toast(service, label + if (on) "已开" else "已关")
                }
            }
            body.addView(row)
        }
        // simplification 语义反：开=简体，所以繁体行取反。
        optionRow("繁体输入", "候选字按繁体出", "simplification", invert = true)
        optionRow("生僻字", "大字集，𲰼这类字也能打", "extended_charset", invert = false)
        body.addView(TextView(service).apply {
            text = "手写、笔画、双键还没做，点了会提示暂无。"
            textSize = 12f; setTextColor(colors.sub)
            setPadding(dp(20f), dp(6f), dp(20f), dp(8f))
        })
        // 小屏/横屏下放不下就滚动，别把下面裁掉点不到。
        root.addView(ScrollView(service).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            addView(body)
        })
        if (service.attachOverlay(root, topOnly = false)) overlay = root
    }

    private fun onItem(service: TrimeInputMethodService, label: String) {
        when (label) {
            "9键拼音" -> {
                dismiss()
                service.switchSchema("wanxiang_t9")
            }
            "26键拼音" -> {
                dismiss()
                service.setRimeOption("ascii_mode", false)
                service.switchSchema("wanxiang")
                service.switchKeyboard("default")
            }
            "26键英文" -> {
                dismiss()
                service.setRimeOption("ascii_mode", true)
                service.switchKeyboard("letter")
            }
            "生僻字" -> {
                dismiss()
                service.toggleRimeOption("extended_charset") { on ->
                    toast(service, if (on) "大字集已开，生僻字可打" else "大字集已关")
                }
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
    private var translateButton: TextView? = null
    private var closeView: TextView? = null
    private var resultView: TextView? = null
    private var resultText: String = ""
    private var translating = false
    // 代次：每次关闭/取消 +1，迟到的翻译结果凭代次作废，取消后绝不上屏。
    private var generation = 0

    fun isActive(): Boolean {
        if (overlay != null && overlay?.parent == null) dismiss() // 面板已被换掉的 InputView 带走
        return overlay != null
    }

    /** 输入法上屏时先问这里：翻译模式下字进条里。 */
    fun capture(text: String): Boolean {
        if (!isActive() || bypass) return false
        buffer.append(text)
        refresh()
        return true
    }

    /** 退格拦截：删 buffer 最后一个完整字符（代理对/组合字不删半个）。 */
    fun handleBackspace(clearAll: Boolean = false): Boolean {
        if (!isActive()) return false
        if (clearAll) {
            buffer = StringBuilder()
        } else if (buffer.isNotEmpty()) {
            val end = buffer.length
            val start = Character.offsetByCodePoints(buffer, end, -1)
            buffer.delete(start, end)
        }
        refresh()
        return true
    }

    /** 回车拦截：触发翻译，不把回车送进编辑框。 */
    fun handleReturn(service: TrimeInputMethodService): Boolean {
        if (!isActive()) return false
        translate(service)
        return true
    }

    fun dismiss() {
        generation++
        translating = false
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
        buffer = StringBuilder()
        textView = null
        dirView = null
        translateButton = null
        closeView = null
        resultView = null
        resultText = ""
    }

    /** 译文结果行：显示译文，点它才上屏（不自动打进输入框）。 */
    internal fun showResult(service: TrimeInputMethodService, result: String) {
        resultText = result
        val colors = PanelColors.current()
        resultView?.apply {
            text = "译文：$result（点这里上屏）"
            setTextColor(colors.text)
            visibility = View.VISIBLE
            setOnClickListener {
                bypass = true
                service.commitText(resultText)
                bypass = false
                dismiss()
            }
        }
        // 结果行出现时条变高一行
        (overlay as? View)?.layoutParams = (overlay as? View)?.layoutParams?.apply {
            height = dpOf(service, 120f) // 输入行56+间距6+结果行两行字
        }
        overlay?.requestLayout()
    }

    fun toggle(service: TrimeInputMethodService) {
        if (isActive()) { dismiss(); return }
        MenuPanel.dismiss()
        KeyboardSelectPanel.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }
        val row = LinearLayout(service).apply { gravity = Gravity.CENTER_VERTICAL }
        val pill = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(22f).toFloat()
                setColor(colors.card)
            }
            setPadding(dp(6f), dp(4f), dp(14f), dp(4f))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        dirView = TextView(service).apply {
            // 按当前方向初始化，别每次重开都显示中→英、实际却是英→中。
            text = if (zhToEn) "中→英 ▾" else "英→中 ▾"
            textSize = 15f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(0xFF2E7CF6.toInt())
            }
            setPadding(dp(12f), 0, dp(12f), 0)
            layoutParams = LinearLayout.LayoutParams(-2, dp(27f)) // 蓝胶囊高64px
            setOnClickListener {
                zhToEn = !zhToEn
                text = if (zhToEn) "中→英 ▾" else "英→中 ▾"
            }
        }
        pill.addView(dirView)
        translateButton = TextView(service).apply {
            text = "译"; textSize = 16f; setTextColor(colors.text)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2f), colors.text)
            }
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(21f), dp(21f)).apply { // 译圈50px
                marginStart = dp(8f)
            }
            setOnClickListener { translate(service) }
        }
        pill.addView(translateButton)
        textView = TextView(service).apply {
            text = "在此输入要翻译的语句"; textSize = 14f
            setTextColor(colors.hint)
            maxLines = 1
            ellipsize = null // 长文显示尾部带光标，不用省略号
            setPadding(dp(10f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        pill.addView(textView)
        row.addView(pill)
        closeView = TextView(service).apply {
            text = "取消"; textSize = 15f; setTextColor(colors.text)
            setPadding(dp(14f), dp(6f), dp(2f), dp(6f))
            setOnClickListener { dismiss() }
        }
        row.addView(closeView)
        root.addView(row)
        resultView = TextView(service).apply {
            textSize = 14f; setTextColor(colors.text)
            maxLines = 2
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat(); setColor(colors.card)
            }
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f) }
        }
        root.addView(resultView)
        if (service.attachOverlay(root, topOnly = true, heightDp = 56)) overlay = root
    }

    private fun refresh() {
        closeView?.text = "取消"
        val colors = PanelColors.current()
        textView?.apply {
            if (buffer.isEmpty()) {
                text = "在此输入要翻译的语句"
                setTextColor(colors.hint)
            } else {
                // 只显示能放下的尾部+光标，不加省略号
                val full = buffer.toString()
                val avail = if (width > 0) width - paddingLeft - paddingRight else 0
                text = if (avail > 0) {
                    var start = 0
                    while (start < full.length &&
                        paint.measureText(full.substring(start) + "▏") > avail
                    ) start++
                    full.substring(start) + "▏"
                } else {
                    full.takeLast(18) + "▏"
                }
                setTextColor(colors.text)
            }
        }
    }

    private fun translate(service: TrimeInputMethodService) {
        if (translating) return // 防重复点：一次只飞一个请求
        val query = buffer.toString().trim()
        if (query.isEmpty()) { toast(service, "先打要翻译的话"); return }
        if (query.length > 500) {
            toast(service, "一次最多翻译500字，请删减")
            return
        }
        translating = true
        translateButton?.alpha = 0.4f
        val gen = generation
        val zh = zhToEn
        textView?.text = "翻译中..."
        Thread {
            val result = runCatching {
                val pair = if (zh) "zh-CN|en" else "en|zh-CN"
                val url = "https://api.mymemory.translated.net/get?q=" +
                    URLEncoder.encode(query, "UTF-8") + "&langpair=" + pair
                val conn = URL(url).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 10000
                    conn.readTimeout = 15000
                    check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    // MyMemory 把限额/警告塞进 translatedText 且 responseStatus 非 200，
                    // 不校验就会把英文警告原样打进输入框。
                    val status = json.optString("responseStatus")
                    check(status == "200") { "MyMemory status=$status" }
                    val text = json.getJSONObject("responseData")
                        .getString("translatedText").trim()
                    val upper = text.uppercase()
                    check(
                        !upper.startsWith("MYMEMORY WARNING") &&
                            !upper.contains("QUERY LENGTH LIMIT EXCEEDED") &&
                            !upper.contains("YOU USED ALL AVAILABLE FREE TRANSLATIONS") &&
                            !upper.startsWith("INVALID") &&
                            !upper.startsWith("NO QUERY SPECIFIED"),
                    ) { "MyMemory warning" }
                    text
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                // 代次对不上 = 已取消/关闭：迟到结果直接丢弃，不上屏、不弹 toast。
                if (gen != generation || overlay == null) return@post
                translating = false
                translateButton?.alpha = 1f
                if (result.isNullOrBlank()) {
                    refresh()
                    toast(service, "翻译失败，检查网络再试")
                } else {
                    refresh()
                    showResult(service, result)
                }
            }
        }.start()
    }
}

/**
 * 「我的」个人页：点菜单顶栏头像/名字进来。本地账号：改名、换头像配色、
 * 常用语/剪贴板条数、设置入口、版本、退出/登录。左上返回箭头回菜单。
 */
object MyPage {
    private var overlay: View? = null

    fun isShowing() = overlay?.parent != null

    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }

    fun show(service: TrimeInputMethodService) {
        dismiss()
        MenuPanel.dismiss()
        KeyboardSelectPanel.dismiss()
        TranslateBar.dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val name = AccountStore.name(service)
        val loggedIn = AccountStore.loggedIn(service)
        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bg)
        }
        // 顶栏：返回箭头 + 我的
        val header = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(4f), dp(20f), dp(0f))
        }
        header.addView(MenuIconView(service, MenuIcon.RETURN, colors.icon).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42f), dp(34f))
            contentDescription = "返回菜单"
            setOnClickListener { dismiss(); MenuPanel.toggle(service) }
        })
        header.addView(TextView(service).apply {
            text = "我的"; textSize = 19f; setTextColor(colors.text)
            setPadding(dp(6f), 0, 0, 0)
        })
        root.addView(header)
        // 账号卡：头像 + 名字 + 状态
        val card = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat(); setColor(colors.card)
            }
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(16f); marginEnd = dp(16f); topMargin = dp(6f)
            }
        }
        card.addView(
            AvatarView(
                service,
                if (loggedIn) name.take(1).ifEmpty { "颜" } else "登",
                AccountStore.palette(service),
            ).apply { layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)) },
        )
        val nameCol = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), 0, 0, 0)
        }
        nameCol.addView(TextView(service).apply {
            text = if (loggedIn) name else "未登录"
            textSize = 20f; setTextColor(colors.text)
        })
        nameCol.addView(TextView(service).apply {
            text = if (loggedIn) "本地账号 · 数据只存这台手机" else "点下面登录，名字头像存本地"
            textSize = 13f; setTextColor(colors.sub)
            setPadding(0, dp(4f), 0, 0)
        })
        card.addView(nameCol)
        root.addView(card)

        fun row(label: String, value: String = "", onClick: () -> Unit): View {
            val r = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat(); setColor(colors.card)
                }
                setPadding(dp(18f), dp(15f), dp(18f), dp(15f))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    marginStart = dp(16f); marginEnd = dp(16f); topMargin = dp(10f)
                }
                setOnClickListener { onClick() }
            }
            r.addView(TextView(service).apply {
                text = label; textSize = 16f; setTextColor(colors.text)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            if (value.isNotEmpty()) r.addView(TextView(service).apply {
                text = value; textSize = 14f; setTextColor(colors.sub)
            })
            r.addView(TextView(service).apply {
                text = " ›"; textSize = 16f; setTextColor(colors.sub)
            })
            return r
        }

        val scroll = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        // 输入统计卡：今日 / 累计，点开看每日报告
        val statsCard = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat(); setColor(colors.card)
            }
            setPadding(dp(18f), dp(6f), dp(18f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(16f); marginEnd = dp(16f); topMargin = dp(6f)
            }
        }
        fun statCol(label: String, value: Long): View {
            val col = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            col.addView(TextView(service).apply {
                text = "%,d".format(value); textSize = 19f
                fontFeatureSettings = "tnum" // 数字等宽对齐
                setTextColor(colors.text); gravity = Gravity.CENTER
            })
            col.addView(TextView(service).apply {
                text = label; textSize = 13f
                setTextColor(colors.sub); gravity = Gravity.CENTER
                setPadding(0, dp(2f), 0, 0)
            })
            return col
        }
        statsCard.addView(LinearLayout(service).apply {
            addView(statCol("今日输入（字）", InputStats.today(service)))
            addView(statCol("累计输入（字）", InputStats.total(service)))
        })
        val firstDay = InputStats.firstDay(service)
        statsCard.addView(TextView(service).apply {
            text = if (firstDay != null) "自 $firstDay 开始统计 · 只记字数不记内容"
            else "开始打字后这里会记字数 · 只记字数不记内容"
            textSize = 12f; setTextColor(colors.sub); gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, 0)
        })
        scroll.addView(statsCard)
        // 设置/版本/检查更新入口直接露出来，不用滚到底才找得到
        scroll.addView(LinearLayout(service).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(16f); marginEnd = dp(16f); topMargin = dp(6f)
            }
            fun chip(label: String, onClick: () -> Unit) = TextView(service).apply {
                text = label; textSize = 14f; gravity = Gravity.CENTER
                setTextColor(colors.text)
                background = GradientDrawable().apply {
                    cornerRadius = dp(12f).toFloat(); setColor(colors.card)
                }
                setPadding(0, dp(7f), 0, dp(7f))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = dp(4f); marginEnd = dp(4f)
                }
                setOnClickListener { onClick() }
            }
            addView(chip("设置") { dismiss(); openSettings(service) })
            addView(chip("版本 v" + com.osfans.trime.BuildConfig.RELEASE_NUMBER) {
                toast(service, "当前版本 v" + com.osfans.trime.BuildConfig.RELEASE_NUMBER)
            })
            addView(chip("检查更新") {
                dismiss()
                service.startActivity(
                    Intent(service, MainActivity::class.java).apply {
                        action = Intent.ACTION_RUN
                        putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, NavigationRoute.Main)
                        putExtra(MainActivity.EXTRA_CHECK_UPDATE, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            })
        })
        // 每日报告：最近 7 天，每天一条（不被底栏切，底部留白）
        scroll.addView(TextView(service).apply {
            text = "每日报告"; textSize = 15f; setTextColor(colors.text)
            setPadding(dp(20f), dp(7f), dp(20f), dp(0f))
        })
        val report = InputStats.dailyReport(service, 7)
        val maxCount = report.maxOf { it.second }.coerceAtLeast(1L)
        for ((index, entry) in report.withIndex()) {
            val (date, count) = entry
            val r = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20f), dp(2f), dp(20f), dp(2f))
            }
            r.addView(TextView(service).apply {
                text = when (index) { 0 -> "今天"; 1 -> "昨天"; else -> date.substring(5) }
                textSize = 14f; setTextColor(colors.sub)
                layoutParams = LinearLayout.LayoutParams(dp(64f), -2)
            })
            // 字数条：按当天占最大值比例
            val barWrap = FrameLayout(service).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(10f), 1f)
            }
            barWrap.addView(View(service).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(5f).toFloat(); setColor(colors.chip)
                }
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            })
            if (count > 0) {
                barWrap.addView(View(service).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(5f).toFloat()
                        setColor(0xFF2E7CF6.toInt())
                    }
                    layoutParams = FrameLayout.LayoutParams(0, -1).apply {
                        // 宽度在布局后按比例设，先占位，post 里改
                    }
                    post {
                        val w = (barWrap.width * count.toFloat() / maxCount).toInt()
                            .coerceAtLeast(dp(10f))
                        layoutParams = FrameLayout.LayoutParams(w, -1)
                    }
                })
            }
            r.addView(barWrap)
            r.addView(TextView(service).apply {
                text = "%,d 字".format(count); textSize = 14f
                fontFeatureSettings = "tnum"
                setTextColor(colors.text); gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(84f), -2)
            })
            scroll.addView(r)
        }

        if (loggedIn) {
            scroll.addView(row("改名字") { promptName(service, name) })
            scroll.addView(row("换头像颜色") { promptPalette(service) })
        } else {
            scroll.addView(row("登录") { promptName(service, name) })
        }
        val phraseRow = row("常用语", "…") { dismiss(); service.showClipboard(1) }
        scroll.addView(phraseRow)
        val clipRow = row("剪贴板", "…") { dismiss(); service.showClipboard(0) }
        scroll.addView(clipRow)
        scroll.addView(row("设置") { dismiss(); openSettings(service) })
        scroll.addView(row("版本", "v" + com.osfans.trime.BuildConfig.RELEASE_NUMBER) {
            toast(service, "已是软件内更新，打开软件自动检查")
        })
        if (loggedIn) {
            scroll.addView(row("退出登录") {
                AccountStore.logout(service)
                toast(service, "已退出登录")
                show(service)
            })
        }
        scroll.setPadding(0, 0, 0, dp(18f)) // 底部留白，最后一行不被底栏切
        root.addView(ScrollView(service).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            addView(scroll)
        })
        if (service.attachOverlay(root, topOnly = false)) overlay = root
        // 条数异步读库，回来更新行尾数字
        Thread {
            val phrases = runCatching {
                kotlinx.coroutines.runBlocking {
                    com.osfans.trime.data.db.CollectionHelper.count()
                }
            }.getOrNull()
            val clips = runCatching {
                kotlinx.coroutines.runBlocking {
                    com.osfans.trime.data.db.ClipboardHelper.count()
                }
            }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                fun setValue(r: View, v: Int?) {
                    val tv = (r as? ViewGroup)?.let { g ->
                        (0 until g.childCount).map { g.getChildAt(it) }
                            .filterIsInstance<TextView>().getOrNull(1)
                    }
                    if (tv != null && v != null) tv.text = "$v 条"
                }
                setValue(phraseRow, phrases)
                setValue(clipRow, clips)
            }
        }.start()
    }

    private fun promptName(service: TrimeInputMethodService, current: String) {
        val input = android.widget.EditText(service).apply {
            setText(current); hint = "输入名字"
            setSelection(text.length)
            isFocusable = true; isFocusableInTouchMode = true
        }
        val dialog = AlertDialog.Builder(service)
            .setTitle(if (AccountStore.loggedIn(service)) "改名字" else "登录")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isEmpty()) {
                    toast(service, "名字不能为空")
                } else {
                    AccountStore.login(service, n)
                    toast(service, "已保存")
                    show(service)
                }
            }
            .setNegativeButton("取消", null)
            .create()
        runCatching {
            service.showDialog(dialog)
            input.requestFocus()
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
            )
        }.onFailure { toast(service, "打不开输入框") }
    }

    private fun promptPalette(service: TrimeInputMethodService) {
        val names = arrayOf("紫蓝", "粉橙", "青蓝", "金橙", "紫红", "翠绿")
        val dialog = AlertDialog.Builder(service)
            .setTitle("换头像颜色")
            .setItems(names) { _, which ->
                AccountStore.setPalette(service, which)
                show(service)
            }
            .setNegativeButton("取消", null)
            .create()
        runCatching { service.showDialog(dialog) }
            .onFailure { toast(service, "打不开选择框") }
    }
}

/** 点 @ 后邮箱后缀候选条：qq.com/163.com/gmail.com/.com 等，点选上屏。 */
object EmailSuffixBar {
    private var overlay: View? = null
    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }
    fun show(service: TrimeInputMethodService) {
        dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val suffixes = listOf("qq.com", "163.com", "gmail.com", ".com", "126.com", "outlook.com", "hotmail.com", "icloud.com", ".cn", ".net")
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colors.bg)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }
        suffixes.forEach { suf ->
            row.addView(TextView(service).apply {
                text = suf; textSize = 16f; setTextColor(colors.text)
                gravity = Gravity.CENTER
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                setOnClickListener {
                    dismiss()
                    service.commitText(suf)
                }
            })
        }
        val scroll = android.widget.HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        if (service.attachOverlay(scroll, topOnly = true, heightDp = 48)) overlay = scroll
    }
}

/** 候选区显示剪贴板内容（搜狗式）：刚复制后键盘上方显示内容，点选快速上屏，可关闭。 */
object ClipboardCandidateBar {
    private var overlay: View? = null
    private var lastShownHash: Int = 0
    private val doneHashes = mutableSetOf<Int>()
    fun markDone() { if (lastShownHash != 0) doneHashes.add(lastShownHash); dismiss() }
    fun dismiss() {
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
    }
    fun checkAndShow(service: TrimeInputMethodService) {
        val cm = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(service)?.toString()?.trim().orEmpty()
        if (text.isEmpty() || text.length > 500) return
        if (text.hashCode() in doneHashes) return
        if (text.hashCode() == lastShownHash && overlay != null) return
        lastShownHash = text.hashCode()
        dismiss()
        fun dp(v: Float) = dpOf(service, v)
        val colors = PanelColors.current()
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colors.bg)
            setPadding(dp(14f), dp(6f), dp(8f), dp(6f))
        }
        row.addView(TextView(service).apply {
            this.text = text.replace("\n", " ")
            textSize = 16f; setTextColor(colors.text); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener {
                markDone()
                service.commitText(text, countStats = false)
            }
        })
        row.addView(TextView(service).apply {
            this.text = "✕"; textSize = 16f; setTextColor(colors.hint)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setOnClickListener { markDone() }
        })
        if (service.attachOverlay(row, topOnly = true, heightDp = 48)) overlay = row
    }
}
