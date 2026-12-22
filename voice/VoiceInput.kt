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

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var downloading = false
    @Volatile private var holding = false
    @Volatile private var overlay: FrameLayout? = null
    @Volatile private var volumeHint: TextView? = null
    @Volatile private var cancelHint: TextView? = null
    @Volatile private var waveView: WaveView? = null
    @Volatile var amplitude: Float = 0f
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
    @Volatile private var touchBaseY: Float? = null
    @Volatile private var volumeHintLow = false

    /** 松手：结束录音并定稿上屏。 */
    fun stop() { holding = false }

    /** 按住说话时手指移动：上滑超过阈值取消输入（小米版同款）。 */
    fun onTouchMove(y: Float, density: Float) {
        if (!holding || cancelled) return
        val base = touchBaseY
        if (base == null) { touchBaseY = y; return }
        if (base - y > 56f * density) {
            cancelled = true
            mainHandler.post {
                cancelHint?.apply { text = "松开取消输入"; setTextColor(0xFFE5484D.toInt()) }
            }
        }
    }

    fun start(service: TrimeInputMethodService) {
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
        if (!model.exists() || !tokens.exists()) {
            downloadModel(service, dir)
            return
        }
        record(service, model, tokens)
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
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val bars = 25
        private var smoothAmp = 0f
        private var lastFrameNs = 0L
        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val cy = height / 2f
            val span = width * 0.80f
            val x0 = (width - span) / 2f
            val nowNs = System.nanoTime()
            val dtMs = if (lastFrameNs == 0L) 16f else ((nowNs - lastFrameNs) / 1_000_000f).coerceIn(1f, 50f)
            lastFrameNs = nowNs
            // 音量平滑：攻击快、释放慢，指数缓动
            val target = amplitude.coerceIn(0f, 1f)
            val tau = if (target > smoothAmp) 55f else 230f
            smoothAmp += (target - smoothAmp) * (1f - kotlin.math.exp(-dtMs / tau))
            val level = 0.05f + 0.95f * smoothAmp
            // 两侧虚线点：左蓝 -> 中青 -> 右紫，靠近中心渐隐让给竖条
            paint.style = Paint.Style.FILL
            val dots = 72
            for (i in 0..dots) {
                val t = i.toFloat() / dots
                val dist = kotlin.math.abs(t - 0.5f) * 2f
                if (dist < 0.20f) continue
                paint.color = when {
                    t < 0.5f -> blend(0xFF3E8BFD.toInt(), 0xFF37C5ED.toInt(), t * 2f)
                    else -> blend(0xFF37C5ED.toInt(), 0xFFB04FD8.toInt(), (t - 0.5f) * 2f)
                }
                canvas.drawCircle(x0 + span * t, cy, 1.5f * d, paint)
            }
            // 中心竖条：高斯包络 + 向外扩散微波纹
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.0f * d
            val barSpan = span * 0.30f
            val gap = barSpan / bars
            val sigma = bars * 0.30f
            val phase = nowNs / 1_000_000f * 0.005f
            for (i in 0 until bars) {
                val off = i - (bars - 1) / 2f
                val envelope = kotlin.math.exp(-(off * off) / (2f * sigma * sigma))
                val ripple = 0.86f + 0.14f * kotlin.math.sin(phase - kotlin.math.abs(off) * 0.45f)
                val h = maxOf(level * envelope * ripple * height * 0.40f, 1.5f * d)
                paint.color = when {
                    off < 0 -> blend(0xFF37C5ED.toInt(), 0xFF3E8BFD.toInt(), -off / (bars / 2f) * 0.55f)
                    else -> blend(0xFF37C5ED.toInt(), 0xFF9B5DE5.toInt(), off / (bars / 2f) * 0.55f)
                }
                val x = width / 2f + off * gap
                canvas.drawLine(x, cy - h, x, cy + h, paint)
            }
            postInvalidateOnAnimation()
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
    private fun showOverlay(service: TrimeInputMethodService) {
        mainHandler.post {
            val decor = service.window?.window?.decorView as? ViewGroup ?: return@post
            if (overlay != null) return@post
            val d = service.resources.displayMetrics.density
            fun dp(v: Float) = (v * d).toInt()
            val panel = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = 14f * d; setColor(0xFFFFFFFF.toInt())
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ).apply {
                    leftMargin = dp(17f); rightMargin = dp(17f)
                    topMargin = dp(10f); bottomMargin = dp(58f)
                }
            }
            val title = TextView(service).apply {
                text = "倾听中..."; setTextColor(0xFF8E8E93.toInt()); textSize = 16f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(24f) }
            }
            val wv = WaveView(service).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
                )
            }
            val vol = TextView(service).apply {
                text = "请提高说话音量..."; setTextColor(0xFFC4C4C8.toInt()); textSize = 11.5f
                gravity = Gravity.CENTER; visibility = View.INVISIBLE
            }
            val cancel = TextView(service).apply {
                text = "上滑取消输入"; setTextColor(0xFF9A9AA0.toInt()); textSize = 14f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10f); bottomMargin = dp(26f) }
            }
            panel.addView(title); panel.addView(wv); panel.addView(vol); panel.addView(cancel)
            val root = FrameLayout(service).apply {
                setBackgroundColor(0xFFEEEFF3.toInt())
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
                addView(panel)
            }
            overlay = root; volumeHint = vol; cancelHint = cancel; waveView = wv
            decor.addView(root)
        }
    }

    private fun hideOverlay() {
        mainHandler.post {
            (overlay?.parent as? ViewGroup)?.removeView(overlay)
            overlay = null; volumeHint = null; cancelHint = null; waveView = null; amplitude = 0f
        }
    }

    // 按住说话：增量解码实时出字（覆盖框 + 输入框 composing），松手定稿上屏。
    // SenseVoice 非流式模型，每约 0.6 秒对已录音频增量解码一次做实时预览，
    // 准确率与离线定稿一致；流式双语 Zipformer 混说错误率数倍于它且无标点，故不用。
    private fun record(service: TrimeInputMethodService, model: File, tokens: File) {
        if (holding) return
        holding = true
        cancelled = false
        touchBaseY = null
        showOverlay(service)
        thread {
            val rate = 16000
            val samples = ArrayList<Float>()
            val minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, rate * 4),
            )
            val buf = ShortArray(1600)
            recorder.startRecording()
            var lastDecodeAt = 0L
            val lastTextRef = java.util.concurrent.atomic.AtomicReference("")
            // 增量解码放独立线程：录音线程只管收音，解码再慢也不丢音频，
            // 定稿用的是完整无缺口的整段音频，与最初版本一致。
            val decodeExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
            val decoding = java.util.concurrent.atomic.AtomicBoolean(false)
            while (holding) {
                val n = recorder.read(buf, 0, buf.size)
                if (n > 0) {
                    var peak = 0
                    synchronized(samples) {
                        for (i in 0 until n) {
                            samples.add(buf[i] / 32768f)
                            val a = kotlin.math.abs(buf[i].toInt())
                            if (a > peak) peak = a
                        }
                    }
                    amplitude = (peak / 32768f * 2.2f).coerceIn(0f, 1f)
                    pushLevel(amplitude)
                    val low = amplitude < 0.08f
                    if (low != volumeHintLow) {
                        volumeHintLow = low
                        mainHandler.post {
                            volumeHint?.visibility = if (low) View.VISIBLE else View.INVISIBLE
                        }
                    }
                }
                val now = System.currentTimeMillis()
                val size = synchronized(samples) { samples.size }
                if (now - lastDecodeAt > 600 && size > rate / 2 && !decoding.get()) {
                    lastDecodeAt = now
                    decoding.set(true)
                    val audio = synchronized(samples) { samples.toFloatArray() }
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
            recorder.stop(); recorder.release()
            decodeExecutor.shutdownNow()
            // 定稿：整段完整音频一次解码（同最初版本参数），不用增量预览结果
            val audio = synchronized(samples) { samples.toFloatArray() }
            val text = if (audio.size >= rate / 4)
                runCatching { recognize(model, tokens, audio) }.getOrDefault(lastTextRef.get())
            else lastTextRef.get()
            mainHandler.post {
                hideOverlay()
                val ic = service.currentInputConnection
                if (cancelled) {
                    // 上滑取消：清空 composing 预览，不上屏
                    ic?.setComposingText("", 1)
                    ic?.finishComposingText()
                } else if (text.isNotEmpty()) {
                    ic?.commitText(text, 1)
                } else {
                    ic?.finishComposingText()
                    Toast.makeText(service, "没听清，再试一次", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun recognize(model: File, tokens: File, audio: FloatArray): String {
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
        stream.acceptWaveform(audio, 16000)
        rec.decode(stream)
        val result = rec.getResult(stream)
        stream.release()
        var text = result.text.replace(Regex("<\\|[^|]*\\|>"), "").trim()
        // 中英混说常见名字纠正
        val fixes = mapOf(
            "tiktok" to "TikTok", "tik tok" to "TikTok", "get hop" to "GitHub", "git hub" to "GitHub", "github" to "GitHub", "get hub" to "GitHub",
            "iphone" to "iPhone", "wechat" to "WeChat", "youtube" to "YouTube",
            "instagram" to "Instagram", "facebook" to "Facebook", "whatsapp" to "WhatsApp",
        )
        for ((k, v) in fixes) text = text.replace(Regex("(?i)" + Regex.escape(k)), v)
        return text
    }
}
