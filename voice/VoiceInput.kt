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
    @Volatile private var overlay: LinearLayout? = null
    @Volatile private var overlayText: TextView? = null
    @Volatile private var waveView: WaveView? = null
    @Volatile var amplitude: Float = 0f

    /** 松手：结束录音并定稿上屏。 */
    fun stop() { holding = false }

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

    /** 声纹波形：竖条随音量起伏（讯飞/搜狗小米版语音框样式）。 */
    class WaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF2E7CF6.toInt(); strokeCap = Paint.Cap.ROUND
        }
        private val levels = FloatArray(28)
        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            paint.strokeWidth = 3.5f * d
            val gap = width.toFloat() / levels.size
            val now = SystemClock.uptimeMillis() / 90.0
            for (i in levels.indices) {
                val target = (0.15f + amplitude * (0.55f + 0.45f *
                    kotlin.math.sin(now + i * 0.9).toFloat().let { (it + 1) / 2 }))
                    .coerceIn(0.12f, 1f)
                levels[i] += (target - levels[i]) * 0.45f
                val h = levels[i] * height * 0.46f
                val x = gap * i + gap / 2
                canvas.drawLine(x, height / 2f - h, x, height / 2f + h, paint)
            }
            postInvalidateDelayed(50)
        }
    }

    private fun showOverlay(service: TrimeInputMethodService, text: String) {
        mainHandler.post {
            val decor = service.window?.window?.decorView as? ViewGroup ?: return@post
            if (overlay == null) {
                val d = service.resources.displayMetrics.density
                val card = LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        cornerRadius = 28f * d; setColor(0xF7FFFFFF.toInt())
                    }
                    elevation = 12f * d
                    val pad = (20 * d).toInt()
                    setPadding(pad, (14 * d).toInt(), pad, (14 * d).toInt())
                    layoutParams = FrameLayout.LayoutParams(
                        (300 * d).toInt(), FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                    ).apply { bottomMargin = (330 * d).toInt() }
                }
                val tv = TextView(service).apply {
                    setTextColor(0xFF222228.toInt()); textSize = 17f
                    gravity = Gravity.CENTER; minLines = 1; maxLines = 3
                }
                val wv = WaveView(service).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, (56 * d).toInt(),
                    )
                }
                val hint = TextView(service).apply {
                    setText("松开结束"); setTextColor(0xFF9AA0A6.toInt()); textSize = 12f
                    gravity = Gravity.CENTER
                }
                card.addView(tv); card.addView(wv); card.addView(hint)
                overlay = card; overlayText = tv; waveView = wv
                decor.addView(card)
            }
            overlayText?.text = text.ifEmpty { "正在听……" }
        }
    }

    private fun hideOverlay() {
        mainHandler.post {
            (overlay?.parent as? ViewGroup)?.removeView(overlay)
            overlay = null; overlayText = null; waveView = null; amplitude = 0f
        }
    }

    // 按住说话：增量解码实时出字（覆盖框 + 输入框 composing），松手定稿上屏。
    // SenseVoice 非流式模型，每约 0.6 秒对已录音频增量解码一次做实时预览，
    // 准确率与离线定稿一致；流式双语 Zipformer 混说错误率数倍于它且无标点，故不用。
    private fun record(service: TrimeInputMethodService, model: File, tokens: File) {
        if (holding) return
        holding = true
        showOverlay(service, "")
        thread {
            val rate = 16000
            val samples = ArrayList<Float>()
            val minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, rate),
            )
            val buf = ShortArray(1600)
            recorder.startRecording()
            var lastDecodeAt = 0L
            var lastText = ""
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
                }
                val now = System.currentTimeMillis()
                val size = synchronized(samples) { samples.size }
                if (now - lastDecodeAt > 600 && size > rate / 2) {
                    lastDecodeAt = now
                    val audio = synchronized(samples) { samples.toFloatArray() }
                    val text = runCatching { recognize(model, tokens, audio) }.getOrDefault("")
                    if (text.isNotEmpty() && text != lastText) {
                        lastText = text
                        showOverlay(service, text)
                        mainHandler.post {
                            service.currentInputConnection?.setComposingText(text, 1)
                        }
                    }
                }
            }
            recorder.stop(); recorder.release()
            val audio = synchronized(samples) { samples.toFloatArray() }
            val text = if (audio.size >= rate / 4)
                runCatching { recognize(model, tokens, audio) }.getOrDefault(lastText)
            else lastText
            mainHandler.post {
                hideOverlay()
                val ic = service.currentInputConnection
                if (text.isNotEmpty()) {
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
