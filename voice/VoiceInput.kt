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
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ui.main.MainActivity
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
    private val BASES = listOf(
        "https://github.com/dididi5566/trime-ime/releases/download/voice-model",
        "https://gh-proxy.com/https://github.com/dididi5566/trime-ime/releases/download/voice-model",
        "https://ghproxy.net/https://github.com/dididi5566/trime-ime/releases/download/voice-model",
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var downloading = false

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
            .setMessage("首次使用需要下载离线语音模型（约 230MB），建议连 Wi-Fi。下载后完全离线识别。")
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
                        downloadFile("model.int8.onnx", File(dir, "model.int8.onnx"), MODEL_SHA256) { pct ->
                            mainHandler.post { progress.setMessage("$pct%") }
                        }
                        downloadFile("tokens.txt", File(dir, "tokens.txt"), TOKENS_SHA256) {}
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

    private fun downloadFile(name: String, dest: File, sha256: String, onProgress: (Int) -> Unit) {
        val tmp = File(dest.parentFile, "$name.part")
        var lastError: Exception? = null
        for (base in BASES) {
            try {
                val conn = URL("$base/$name").openConnection() as HttpURLConnection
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
                check(sha256(tmp) == sha256) { "校验失败" }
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

    private fun record(service: TrimeInputMethodService, model: File, tokens: File) {
        val samples = ArrayList<Float>()
        val recording = java.util.concurrent.atomic.AtomicBoolean(true)
        val dialog = AlertDialog.Builder(service)
            .setTitle("语音输入")
            .setMessage("正在听……说完点「完成」")
            .setPositiveButton("完成") { _, _ -> recording.set(false) }
            .setNegativeButton("取消") { _, _ -> recording.set(false); samples.clear() }
            .setCancelable(false)
            .create()
        service.showDialog(dialog)
        thread {
            val rate = 16000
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
            while (recording.get()) {
                val n = recorder.read(buf, 0, buf.size)
                if (n > 0) {
                    synchronized(samples) {
                        for (i in 0 until n) samples.add(buf[i] / 32768f)
                    }
                }
            }
            recorder.stop()
            recorder.release()
            val audio = synchronized(samples) { samples.toFloatArray() }
            if (audio.size < rate / 4) {
                mainHandler.post { dialog.dismiss() }
                return@thread
            }
            mainHandler.post { dialog.setMessage("正在识别……") }
            val text = runCatching { recognize(model, tokens, audio) }.getOrDefault("")
            mainHandler.post {
                dialog.dismiss()
                if (text.isNotEmpty()) {
                    service.commitText(text)
                } else {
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
