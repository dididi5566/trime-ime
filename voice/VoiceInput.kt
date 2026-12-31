package com.osfans.trime.util

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ui.main.MainActivity
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * 离线语音输入：sherpa-onnx + SenseVoiceSmall int8（中文/粤语/英文/日文/韩文，
 * 自带标点与数字规整）。模型首次使用时下载到应用私有目录，之后完全离线。
 */
object VoiceInput {
    private const val MODEL_SHA256 =
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
    private const val TOKENS_SHA256 =
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
    // 模型走 sherpa-onnx 官方发布（k2-fsa/sherpa-onnx 的 asr-models），
    // 官方压缩包内含 model.int8.onnx 与 tokens.txt，下载后解包并逐文件校验。
    private const val ARCHIVE_SHA256 =
        "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e"
    private const val ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" +
            "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2"
    private val URLS = listOf(
        ARCHIVE_URL,
        "https://gh-proxy.com/$ARCHIVE_URL",
        "https://ghproxy.net/$ARCHIVE_URL",
    )
    // SenseVoice int8 模型远大于此；小于它一定是残件。
    private const val MIN_MODEL_BYTES = 50L * 1024 * 1024
    private const val VERIFIED_STAMP = ".verified"
    private const val MAX_RECORD_MS = 60_000L

    private fun stampMatches(dir: File, model: File, tokens: File): Boolean =
        runCatching {
            File(dir, VERIFIED_STAMP).readText().trim() ==
                "${model.length()}:${model.lastModified()}:${tokens.length()}:${tokens.lastModified()}"
        }.getOrDefault(false)

    private fun writeStamp(dir: File, model: File, tokens: File) {
        runCatching {
            File(dir, VERIFIED_STAMP).writeText(
                "${model.length()}:${model.lastModified()}:${tokens.length()}:${tokens.lastModified()}",
            )
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun isDarkBg(colors: PanelColors): Boolean {
        val c = colors.bg
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) < 128
    }

    private val recognizeLock = Any()
    private val starting = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var downloading = false
    @Volatile private var holding = false
    @Volatile private var overlay: FrameLayout? = null
    @Volatile private var volumeHint: TextView? = null
    @Volatile private var cancelHint: TextView? = null
    @Volatile private var waveView: WaveView? = null
    @Volatile var amplitude: Float = 0f
    // 真实频谱：57 个频段能量（80Hz–6kHz 对数分布），整排每根线由对应频段驱动，
    // 有块有空随声音自然出现，不是固定图案、不是中心包络。
    // 赋值即重绘声纹并同步音量提示：静音时 WaveView 停帧省电，
    // 若只换数据不 invalidate，声音来了线也不会动（说话图与静音图一模一样就是这么来的）。
    @Volatile var bandLevels: FloatArray = FloatArray(57)
        set(value) {
            field = value
            mainHandler.post {
                waveView?.invalidate()
                volumeHint?.visibility =
                    if (value.any { it > 0.08f }) View.INVISIBLE else View.VISIBLE
            }
        }
    // 真实音量历史：录音线程每块音频算 RMS 推入，声纹条按历史绘制，随声音实时波动
    val levelHistory = FloatArray(15)
    @Volatile var levelSeq = 0L
    fun pushLevel(v: Float) {
        synchronized(levelHistory) {
            System.arraycopy(levelHistory, 1, levelHistory, 0, levelHistory.size - 1)
            levelHistory[levelHistory.size - 1] = v
        }
        levelSeq++
    }
    @Volatile private var cancelled = false
    @Volatile private var swipeCancelled = false
    @Volatile private var touchBaseY: Float? = null
    @Volatile private var volumeHintLow = false

    /** 松手/点面板：结束录音并定稿上屏。 */
    fun stop() { holding = false }

    /** 取消：结束录音且不上屏（菜单入口没有手指可松，必须有这个出口）。 */
    fun cancel() {
        cancelled = true
        swipeCancelled = true
        holding = false
    }

    fun isRecording() = holding

    /** 输入视图收起时统一收尾：取消录音、撤面板，绝不把字打进已离开的输入框。 */
    fun dismissForFinish() {
        if (holding) cancel()
        hideOverlay()
    }

    /** 按住说话时手指移动：上滑超过阈值取消输入（小米版同款）。 */
    fun onTouchMove(y: Float, density: Float) {
        if (!holding) return
        val base = touchBaseY
        if (base == null) { touchBaseY = y; return }
        // 上滑取消、滑回来恢复（小米版同款）：误滑不用重说一遍。
        val up = base - y > 56f * density
        if (up == swipeCancelled) return
        swipeCancelled = up
        cancelled = up
        mainHandler.post {
            cancelHint?.apply {
                text = if (up) "松开取消输入" else "上滑取消输入"
                setTextColor(if (up) 0xFFE5484D.toInt() else PanelColors.current().sub)
            }
        }
    }

    fun start(service: TrimeInputMethodService) {
        if (holding || downloading) return // 防重入
        if (!starting.compareAndSet(false, true)) return
        try {
            startInternal(service)
        } finally {
            starting.set(false)
        }
    }

    private fun startInternal(service: TrimeInputMethodService) {
        if (ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(service, "语音输入需要麦克风权限，正在打开授权", Toast.LENGTH_LONG).show()
            val intent = Intent(service, MainActivity::class.java).apply {
                action = MainActivity.ACTION_REQUEST_MIC
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            service.startActivity(intent)
            return
        }
        val dir = File(service.filesDir, "voice-model")
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        if (!model.exists() || !tokens.exists() ||
            model.length() < MIN_MODEL_BYTES || tokens.length() == 0L
        ) {
            // 缺失或明显残缺：删掉残件走重新下载，别拿坏模型去录音。
            model.delete(); tokens.delete(); File(dir, VERIFIED_STAMP).delete()
            downloadModel(service, dir)
            return
        }
        if (stampMatches(dir, model, tokens)) {
            record(service, model, tokens)
            return
        }
        // 首次/文件变过：后台校验哈希（163MB 级别不能堵主线程），
        // 校验不过删残件重下；通过后写戳，之后凭大小+修改时间免检。
        Toast.makeText(service, "正在校验语音模型…", Toast.LENGTH_SHORT).show()
        thread {
            val ok = runCatching {
                sha256(model) == MODEL_SHA256 && sha256(tokens) == TOKENS_SHA256
            }.getOrDefault(false)
            mainHandler.post {
                if (ok) {
                    writeStamp(dir, model, tokens)
                    record(service, model, tokens)
                } else {
                    model.delete(); tokens.delete(); File(dir, VERIFIED_STAMP).delete()
                    recognizer = null
                    Toast.makeText(service, "语音模型已损坏，重新下载", Toast.LENGTH_LONG).show()
                    downloadModel(service, dir)
                }
            }
        }
    }

    private fun downloadModel(service: TrimeInputMethodService, dir: File) {
        if (downloading) {
            Toast.makeText(service, "语音模型正在下载中", Toast.LENGTH_SHORT).show()
            return
        }
        downloading = true
        val dialog = AlertDialog.Builder(service)
            .setTitle("语音输入")
            .setMessage("首次使用需要下载离线语音模型（约 163MB），建议连 Wi-Fi。下载后完全离线识别。")
            .setPositiveButton("开始下载") { _, _ ->
                val progress = AlertDialog.Builder(service)
                    .setTitle("正在下载语音模型")
                    .setMessage("0%")
                    .setCancelable(false)
                    .create()
                service.showDialog(progress)
                thread {
                    val ok = runCatching {
                        dir.mkdirs()
                        val archive = File(dir, "model.tar.bz2")
                        downloadArchive(archive) { pct ->
                            mainHandler.post { progress.setMessage("$pct%") }
                        }
                        mainHandler.post { progress.setMessage("正在解包……") }
                        extractModel(archive, dir)
                        archive.delete()
                        check(sha256(File(dir, "model.int8.onnx")) == MODEL_SHA256) { "模型校验失败" }
                        check(sha256(File(dir, "tokens.txt")) == TOKENS_SHA256) { "词表校验失败" }
                        writeStamp(dir, File(dir, "model.int8.onnx"), File(dir, "tokens.txt"))
                    }.onFailure {
                        // 失败不留残件：否则下次 exists() 为真、拿坏模型录音。
                        File(dir, "model.int8.onnx").delete()
                        File(dir, "tokens.txt").delete()
                        File(dir, "model.tar.bz2").delete()
                        File(dir, "model.tar.bz2.part").delete()
                        File(dir, VERIFIED_STAMP).delete()
                    }.isSuccess
                    downloading = false
                    mainHandler.post {
                        progress.dismiss()
                        Toast.makeText(
                            service,
                            if (ok) "语音模型下载完成，再长按空格说话" else "下载失败，请检查网络后重试",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            .setNegativeButton("取消") { _, _ -> downloading = false }
            .setOnCancelListener { downloading = false }
            .create()
        service.showDialog(dialog)
    }

    private fun extractModel(archive: File, dir: File) {
        val wanted = setOf("model.int8.onnx", "tokens.txt")
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && name in wanted) {
                    File(dir, name).outputStream().use { tar.copyTo(it) }
                }
                entry = tar.nextEntry
            }
        }
        check(wanted.all { File(dir, it).exists() }) { "解包不完整" }
    }

    private fun downloadArchive(dest: File, onProgress: (Int) -> Unit) {
        val tmp = File(dest.parentFile, "${dest.name}.part")
        var lastError: Exception? = null
        for (url in URLS) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done * 100 / total).toInt())
                        }
                    }
                }
                check(sha256(tmp) == ARCHIVE_SHA256) { "校验失败" }
                check(tmp.renameTo(dest)) { "保存失败" }
                return
            } catch (e: Exception) {
                lastError = e
                tmp.delete()
            }
        }
        throw lastError ?: IllegalStateException("下载失败")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 声纹：中心青色竖条随音量起伏，向两侧渐成蓝紫虚线点。
     * 优美感来自三件事：音量先经攻/释平滑（涨得快、落得慢，像呼吸），
     * 条高乘高斯包络（中心高、两边自然收细成虚线），每帧按真实时间
     * 插值并叠一层向外扩散的微波纹，竖条连续过渡、不跳变。
     */
    class WaveView(context: Context) : View(context) {
        // 学成熟声纹（AppleLikeWaves 每条独立弹簧、静止收回成点）：整条虚线每个点
        // 本身就是一根线，点在什么位置线就在什么位置上下延伸生长、回落缩回点；
        // 不另画点再叠线，线端平直无圆帽，根根分开不糊。
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.BUTT }
        private val count = 57
        private val heights = FloatArray(count)
        private val velocity = FloatArray(count)
        private var lastFrameNs = 0L
        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val cy = height / 2f + 5f * d // 垂直中心下移约17px
            // 照截图实测：57 根线横贯约占卡宽 70%（两侧留白），不是贴边满宽。
            val span = width * 0.70f
            val x0 = (width - span) / 2f // 波形中心x461居中
            val nowNs = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.05f)
            lastFrameNs = nowNs
            val dotHalf = 1.35f * d // 静默点青紫可辨
            val maxHalf = minOf(height * 0.42f, 20f * d) // 最高约140px（用户规格整排伸缩）
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.25f * d
            for (i in 0 until count) {
                val t = i.toFloat() / (count - 1)
                val off = i - (count - 1) / 2f
                val band = bandLevels.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                // 两端包络收尾，弱段落回点
                val envelope = 0.45f + 0.55f * kotlin.math.sin(Math.PI * t).toFloat() // 整排参与
                val target = dotHalf + band * envelope * maxHalf
                // 阻尼弹簧：生长/回落连续过渡，静音时每根线缩回成点
                val stiffness = 700f; val damping = 48f // 弹簧跟手，振幅长得起来
                val accel = (target - heights[i]) * stiffness - velocity[i] * damping
                velocity[i] += accel * dt
                heights[i] = (heights[i] + velocity[i] * dt).coerceAtLeast(dotHalf) //弱段落回点不塌陷
                paint.color = barColors[i]
                // 两端alpha淡出，不硬截断；静默点保持可见（深色不发闷）
                val edge = minOf(i, count - 1 - i) / 5f // 右端淡出阈值收窄，中心460可量
                val fade = edge.coerceIn(0f, 1f)
                paint.alpha = (205 + 50 * fade).toInt() // 静默点可辨青紫
                val x = x0 + span * t
                canvas.drawLine(x, cy - heights[i], x, cy + heights[i], paint)
            }
            // 静音且波形已落回点就停帧，别空转刷屏耗电；有声时 bandLevels 非零会再触发绘制
            val active = bandLevels.any { it > 0.01f } ||
                heights.any { it > dotHalf * 1.5f }
            if (active) postInvalidateOnAnimation()
        }
        // 每根线的颜色只跟位置有关，预计算，别每帧现算。
        private val barColors = IntArray(count) { i ->
            val t = i.toFloat() / (count - 1)
            if (t < 0.5f) blend(0xFF3E8BFD.toInt(), 0xFF2FC3E6.toInt(), t * 2f)
            else blend(0xFF2FC3E6.toInt(), 0xFFA64FD0.toInt(), (t - 0.5f) * 2f)
        }
        private fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
            val r = (ch(a, 16) + (ch(b, 16) - ch(a, 16)) * t).toInt()
            val g = (ch(a, 8) + (ch(b, 8) - ch(a, 8)) * t).toInt()
            val bl = (ch(a, 0) + (ch(b, 0) - ch(a, 0)) * t).toInt()
            return Color.rgb(r, g, bl)
        }
    }

    /**
     * 语音面板（照小米版图2）：整个键盘区被白色圆角面板替代，
     * 顶部居中「倾听中...」，中间细声纹，下方音量提示与「上滑取消输入」，
     * 底部左右图标栏保留（面板不盖到底）；识别文字只在输入框实时出，不在面板重复。
     */
    internal fun showOverlay(service: TrimeInputMethodService) {
        mainHandler.post {
            if (overlay != null) return@post
            val d = service.resources.displayMetrics.density
            fun dp(v: Float) = (v * d).toInt()
            val colors = PanelColors.current()
            val panel = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = GradientDrawable().apply {
                    // 照截图实测（393dp 宽基准）：边距约 20dp、圆角约 11dp，
                    // 卡顶距键盘区顶约 5dp、卡底距图标栏顶约 60dp（露出最后一排浅框）。
                    cornerRadius = 11f * d; setColor(colors.card)
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ).apply {
                    leftMargin = dp(19f); rightMargin = dp(19f)
                    topMargin = dp(16f); bottomMargin = dp(64f) // 卡底y533（原图），卡高加35px
                }
            }
            val title = TextView(service).apply {
                text = "倾听中..."; setTextColor(if (isDarkBg(colors)) 0xFFF2F2F5.toInt() else colors.sub); textSize = 16f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(22f) }
            }
            val wv = WaveView(service).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
                ).apply { topMargin = dp(28f) }
            }
            val vol = TextView(service).apply {
                // 截图里这行明显比标题小一圈（字高约标题的 55%），约 9sp 浅灰。
                text = "请提高说话音量..."; setTextColor(if (isDarkBg(colors)) 0xFFB9BEC8.toInt() else 0xFF7A7E88.toInt()); textSize = 10f
                gravity = Gravity.CENTER; visibility = View.VISIBLE //静音默认就显示请提高音量
            }
            val cancel = TextView(service).apply {
                text = "上滑取消输入"; setTextColor(if (isDarkBg(colors)) 0xFFC9CDD6.toInt() else 0xFF7A7E88.toInt()); textSize = 14f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(9f); bottomMargin = dp(18f) }
            }
            // 截图里没有按钮：菜单入口靠点面板停止、上滑面板取消（与文案一致）；
            // 按住空格入口的手指在 KeyView 上，走 onTouchMove，不经过这里。
            var downY = 0f
            var swipeCancel = false
            panel.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downY = e.y; swipeCancel = false }
                    MotionEvent.ACTION_MOVE -> {
                        val up = downY - e.y > 56f * d
                        if (up != swipeCancel) {
                            swipeCancel = up
                            cancel.text = if (up) "松开取消输入" else "上滑取消输入"
                            cancel.setTextColor(
                                if (up) 0xFFE5484D.toInt() else colors.sub,
                            )
                        }
                    }
                    MotionEvent.ACTION_UP -> if (swipeCancel) cancel() else stop()
                    MotionEvent.ACTION_CANCEL -> cancel() //系统取消手势按取消处理，不上屏
                }
                true
            }
            panel.addView(title); panel.addView(wv); panel.addView(vol)
            panel.addView(cancel)
            val root = FrameLayout(service).apply {
                setBackgroundColor(0x00000000)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
                // 面板上方/两侧的键盘底色
                addView(View(service).apply {
                    setBackgroundColor(colors.bg)
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
                    ).apply { bottomMargin = dp(52f) }
                })
                addView(panel)
                // 末行幽灵键：不透底盖住字，只画无字空框（照原图淡框）
                addView(object : View(service) {
                    override fun onDraw(c: Canvas) {
                        super.onDraw(c)
                        c.drawColor(colors.bg)
                        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE; strokeWidth = 1.2f * d
                            color = if (isDarkBg(colors)) 0xFF3A3A42.toInt() else 0xFFDDE2E8.toInt()
                        }
                        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = if (isDarkBg(colors)) 0xFF2A2A30.toInt() else 0xFFF4F5F8.toInt()
                        }
                        // 底行7键相对位置（占宽比例），空框无字
                        val boxes = listOf(
                            0.045f to 0.170f, 0.180f to 0.278f, 0.289f to 0.376f,
                            0.387f to 0.614f, 0.624f to 0.703f, 0.713f to 0.809f,
                            0.820f to 0.955f,
                        )
                        val top = height * 0.06f; val bottom = height * 0.94f
                        for ((l, r) in boxes) {
                            val rect = android.graphics.RectF(width * l, top, width * r, bottom)
                            c.drawRoundRect(rect, dp(7f).toFloat(), dp(7f).toFloat(), fill)
                            c.drawRoundRect(rect, dp(7f).toFloat(), dp(7f).toFloat(), stroke)
                        }
                    }
                }.apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, dp(52f),
                    ).apply { gravity = Gravity.BOTTOM }
                })
            }
            overlay = root; volumeHint = vol; cancelHint = cancel; waveView = wv
            // 只挂进键盘区（工具栏+按键区），不挂全屏 decor；底部左右图标栏保留可见。
            if (!service.attachVoiceOverlay(root)) {
                overlay = null; volumeHint = null; cancelHint = null; waveView = null
            }
        }
    }

    private fun hideOverlay() {
        mainHandler.post {
            (overlay?.parent as? ViewGroup)?.removeView(overlay)
            overlay = null; volumeHint = null; cancelHint = null; waveView = null
            amplitude = 0f; bandLevels = FloatArray(57)
        }
    }

    // 按住说话：增量解码实时出字（覆盖框 + 输入框 composing），松手定稿上屏。
    // SenseVoice 非流式模型，每约 0.6 秒对已录音频增量解码一次做实时预览，
    // 准确率与离线定稿一致；流式双语 Zipformer 混说错误率数倍于它且无标点，故不用。
    private fun record(service: TrimeInputMethodService, model: File, tokens: File) {
        if (holding) return
        holding = true
        cancelled = false
        swipeCancelled = false
        volumeHintLow = true //静音默认提示，每次录音重置状态
        amplitude = 0f
        bandLevels = FloatArray(57)
        touchBaseY = null
        showOverlay(service)
        thread {
            val rate = 16000
            // 样本用FloatArray扩容，不用ArrayList<Float>装箱；只有录音线程碰它，无需同步
            var sampleBuf = FloatArray(rate * 10)
            var sampleSize = 0
            val lastTextRef = java.util.concurrent.atomic.AtomicReference("")
            val decodeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
            var recorder: AudioRecord? = null
            var finalized = false
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                )
                check(minBuf > 0) { "麦克风不可用" }
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, rate * 4),
                )
                recorder = rec
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "麦克风初始化失败" }
                val buf = ShortArray(1600)
                rec.startRecording()
                check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "录音启动失败" }
                var lastDecodeAt = 0L
                // 静音幻听门：没真说话时 SenseVoice 会对底噪幻听出 yeah 之类，
                // 讲话后又消失。按帧能量数真人声样本，没够量不解码、不上屏。
                var voicedSamples = 0
                val deadline = SystemClock.elapsedRealtime() + MAX_RECORD_MS
                var hitCap = false
                // 增量解码放独立线程：录音线程只管收音，解码再慢也不丢音频，
                // 定稿用的是完整无缺口的整段音频，与最初版本一致。
                val decoding = java.util.concurrent.atomic.AtomicBoolean(false)
                while (holding) {
                    if (SystemClock.elapsedRealtime() >= deadline ||
                        sampleSize >= rate * 60
                    ) {
                        hitCap = true
                        break
                    }
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) {
                        // ERROR_INVALID_OPERATION / ERROR_BAD_VALUE / ERROR：
                        // 录音已死，立刻退出，别在错误码上空转到天荒地老。
                        throw IllegalStateException("录音读取失败($n)")
                    }
                    if (n > 0) {
                        var peak = 0
                        var sumSq = 0.0
                        if (sampleSize + n > sampleBuf.size) {
                            sampleBuf = sampleBuf.copyOf(maxOf(sampleBuf.size * 2, sampleSize + n))
                        }
                        for (i in 0 until n) {
                            sampleBuf[sampleSize++] = buf[i] / 32768f
                            val a = kotlin.math.abs(buf[i].toInt())
                            if (a > peak) peak = a
                            sumSq += (buf[i] / 32768.0) * (buf[i] / 32768.0)
                        }
                        // 噪声门：环境底噪峰值以下一律归零，没声音就是一条平的虚线点；
                        // 过门后按音量大小映射，声音越大波动越大。
                        val raw = peak / 32768f
                        val rms = kotlin.math.sqrt(sumSq / n).toFloat()
                        if (rms >= 0.018f && raw >= 0.08f) voicedSamples += n
                        amplitude = if (raw < 0.055f) 0f
                            else Math.pow(((raw - 0.055f) / 0.45f).coerceIn(0f, 1f).toDouble(), 0.7).toFloat()
                        pushLevel(amplitude)
                        bandLevels = if (amplitude <= 0f) FloatArray(57)
                            else spectrumBands(buf, n, amplitude)
                        val low = amplitude < 0.08f
                        if (low != volumeHintLow) {
                            volumeHintLow = low
                            mainHandler.post {
                                volumeHint?.visibility = if (low) View.VISIBLE else View.INVISIBLE
                            }
                        }
                    }
                    val now = System.currentTimeMillis()
                    val size = sampleSize
                    if (now - lastDecodeAt > 600 && size > rate / 2 && voicedSamples >= rate / 5 && !decoding.get()) {
                        lastDecodeAt = now
                        decoding.set(true)
                        val audio = sampleBuf.copyOf(sampleSize)
                        decodeExecutor.execute {
                            val text = runCatching { recognize(model, tokens, audio) }.getOrDefault("")
                            decoding.set(false)
                            if (text.isNotEmpty() && text != lastTextRef.get() && !cancelled && holding) {
                                lastTextRef.set(text)
                                mainHandler.post {
                                    if (holding && !cancelled) {
                                        service.currentInputConnection?.setComposingText(text, 1)
                                    }
                                }
                            }
                        }
                    }
                }
                runCatching { rec.stop() }
                // 定稿：整段完整音频一次解码（同最初版本参数），不用增量预览结果
                val audio = sampleBuf.copyOf(sampleSize)
                val text = if (voicedSamples < rate / 5) ""
                    else if (audio.size >= rate / 4)
                    runCatching { recognize(model, tokens, audio) }.getOrDefault(lastTextRef.get())
                else lastTextRef.get()
                finalized = true
                mainHandler.post {
                    hideOverlay()
                    if (hitCap) {
                        Toast.makeText(service, "已达60秒上限", Toast.LENGTH_SHORT).show()
                    }
                    val ic = service.currentInputConnection
                    if (cancelled) {
                        // 取消：清空 composing 预览，不上屏
                        ic?.setComposingText("", 1)
                        ic?.finishComposingText()
                    } else if (text.isNotEmpty()) {
                        // 定稿走 service.commitText：与键盘上屏同一条路
                        // （翻译条开启时进翻译条，不绕过它直打编辑框）。
                        service.commitText(text)
                    } else {
                        ic?.finishComposingText()
                        Toast.makeText(service, "没听清，再试一次", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    hideOverlay()
                    service.currentInputConnection?.apply {
                        setComposingText("", 1)
                        finishComposingText()
                    }
                    Toast.makeText(service, "录音失败，再试一次", Toast.LENGTH_SHORT).show()
                }
            } finally {
                // 无论成功、取消、报错还是上限：holding 必须复位、面板必须撤，
                // 否则下一次语音永远进不来（holding 卡 true）或面板赖着不走。
                holding = false
                decodeExecutor.shutdownNow()
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                if (!finalized) hideOverlay()
            }
        }
    }

    // 窗函数与 Goertzel 系数只跟频段/帧长有关，预计算，别每块音频现算 cos。
    private val hannWindow = DoubleArray(1024) { i ->
        0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * i / 1023.0)
    }
    private val goertzelCoeff = DoubleArray(57) { b ->
        val freq = 80.0 * Math.pow(6000.0 / 80.0, b / 56.0)
        2.0 * kotlin.math.cos(2.0 * Math.PI * freq / 16000.0)
    }

    /** Goertzel 57 频段（80Hz–6kHz 对数），每段独立能量驱动一根线。 */
    private fun spectrumBands(buf: ShortArray, n: Int, level: Float): FloatArray {
        val size = minOf(n, 1024)
        val start = n - size
        val out = FloatArray(57)
        var maxMag = 1e-9
        val mags = DoubleArray(57)
        // 帧长不足 1024 时按比例采样预计算窗表。
        val windowed = DoubleArray(size) { i ->
            val idx = if (size > 1) i * 1023 / (size - 1) else 0
            buf[start + i] / 32768.0 * hannWindow[idx]
        }
        for (b in 0 until 57) {
            val coeff = goertzelCoeff[b]
            var s1 = 0.0; var s2 = 0.0
            for (i in 0 until size) {
                val s0 = windowed[i] + coeff * s1 - s2
                s2 = s1; s1 = s0
            }
            val mag = kotlin.math.sqrt(maxOf(0.0, s1 * s1 + s2 * s2 - coeff * s1 * s2)) / size
            mags[b] = mag
            if (mag > maxMag) maxMag = mag
        }
        val scale = kotlin.math.sqrt(level.toDouble()).toFloat()
        for (b in 0 until 57) {
            // 对数压缩：弱频段也动、强频段不爆；相对最强段归一
            val rel = (kotlin.math.ln(1.0 + mags[b] / maxMag * 9.0) / kotlin.math.ln(10.0)).toFloat()
            out[b] = (rel * scale).coerceIn(0f, 1f)
        }
        return out
    }

    private fun recognize(model: File, tokens: File, audio: FloatArray): String =
        synchronized(recognizeLock) { recognizeLocked(model, tokens, audio) }

    private fun recognizeLocked(model: File, tokens: File, audio: FloatArray): String {
        val rec = recognizer ?: synchronized(this) {
            recognizer ?: OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        senseVoice = OfflineSenseVoiceModelConfig(
                            model = model.absolutePath,
                            language = "auto",
                            useInverseTextNormalization = true,
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = 4,
                    ),
                ),
            ).also { recognizer = it }
        }
        val stream = rec.createStream()
        val result = try {
            stream.acceptWaveform(audio, 16000)
            rec.decode(stream)
            rec.getResult(stream)
        } finally {
            stream.release()
        }
        var text = result.text.replace(Regex("<\\|[^|]*\\|>"), "").trim()
        // 中英混说常见名字纠正
        val fixes = mapOf(
            "tiktok" to "TikTok", "tik tok" to "TikTok", "get hop" to "GitHub", "git hub" to "GitHub", "github" to "GitHub", "get hub" to "GitHub",
            "iphone" to "iPhone", "wechat" to "WeChat", "youtube" to "YouTube",
            "instagram" to "Instagram", "facebook" to "Facebook", "whatsapp" to "WhatsApp",
        )
        for ((k, v) in fixes) text = text.replace(Regex("(?i)\\b" + Regex.escape(k) + "\\b"), v)

        // 语气/标点后处理（成熟做法：模型自带标点 + 规则收敛，不另加模型）
        text = text.replace(Regex("[。，、？！：；]{2,}")) { m ->
            val s = m.value
            when {
                s.contains("？") -> "？"
                s.contains("！") -> "！"
                s.contains("。") -> "。"
                else -> s.take(1)
            }
        }
        if (text.length > 3) text = text.replace(Regex("^[嗯呃啊]+[，、 ]+"), "")
        text = text.replace(Regex("(就是|然后|那个|这个)\\1+"), "$1")
        text = text.replace(Regex("([\u4e00-\u9fff]) +([\u4e00-\u9fff])"), "$1$2")
        text = text.replace(Regex("([，。？！]) +"), "$1")
        if (text.isNotEmpty()) {
            val core = text.trimEnd('。', '，', '、')
            val question = Regex("(吗|么|呢|是不是|有没有|能不能|可不可以)$").containsMatchIn(core) ||
                (Regex("^(为什么|怎么|什么|谁|哪里|哪个)").containsMatchIn(core) && core.length >= 4)
            when {
                question -> text = core + "？"
                text.endsWith("，") || text.endsWith("、") -> text = core + "。"
                !text.endsWith("。") && !text.endsWith("？") && !text.endsWith("！") && text.length >= 6 &&
                    text.any { it in '\u4e00'..'\u9fff' } -> text += "。"
            }
        }
        return text

    }
}
