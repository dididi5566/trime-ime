/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 两层自动更新：
 * 1) 应用内更新：打开同文时查 GitHub Releases 最新版，有新版弹窗，
 *    点「立刻更新」在应用内下载 APK，下载完直接弹系统安装。
 * 2) 小改免更新：主题/词条/图标等配置从仓库拉取热更新，
 *    写进用户数据目录后重新部署，不用装新 APK。
 */

package com.osfans.trime.util

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.data.theme.ThemeManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber

object UpdateManager {
    private const val REPO = "dididi5566/trime-ime"
    private const val RELEASES_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val RAW_BASE = "https://raw.githubusercontent.com/$REPO/main"
    private const val CONFIG_MANIFEST = "$RAW_BASE/update/config.json"

    /** 当前发布号，与 GitHub Release 标签 v<号> 对应，构建时写进 BuildConfig。 */
    private val currentRelease: Int get() = BuildConfig.RELEASE_NUMBER

    private var checkedThisProcess = false

    /** 已下载好、等用户授权「安装未知应用」后回来自动安装的 APK。 */
    private var pendingInstall: File? = null

    /** 更新说明里不许出现的词，弹窗展示前清掉。 */
    private fun cleanNotes(notes: String): String =
        notes.replace("搜狗小米版", "小米版").replace("搜狗", "").trim()

    /** 从授权页回来时调用：已授权就直接打开系统安装器。 */
    fun onResume(activity: Activity) {
        val apk = pendingInstall ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        ) {
            installApk(activity, apk)
        }
    }

    /**
     * 打开应用时调用。先做配置热更新，再查 APK 新版。
     * [redeploy] 在配置有变化时回调，用于重新部署词库。
     */
    fun checkOnLaunch(activity: Activity, scope: CoroutineScope, redeploy: Runnable) {
        // 打开主界面立即检查并显示状态，不再等全部下完才弹窗。
        // 配置热更新并行静默进行，不挡版本检查。
        scope.launch(Dispatchers.IO) {
            val changed = runCatching { hotUpdateConfig() }.getOrDefault(false)
            if (changed) withContext(Dispatchers.Main) { redeploy.run() }
        }
        checkNow(activity, scope)
    }

    /** 手动/打开时检查：立刻弹窗显示 检查中→下载进度→点安装。 */
    fun checkNow(activity: Activity, scope: CoroutineScope) {
        if (activity.isFinishing || activity.isDestroyed) return
        // 「安装」按钮必须在弹窗创建时就带上：AlertDialog 显示后再
        // setButton 加的按钮不会出现在界面上（v17 弹窗只有「关闭」的根源）。
        // 下载没好之前先禁用，下好再启用。
        var readyApk: File? = null
        val dialog = AlertDialog.Builder(activity)
            .setTitle("检查更新")
            .setMessage("正在检查新版本…（当前 v$currentRelease）")
            .setPositiveButton("安装") { _, _ ->
                readyApk?.let { installApk(activity, it) }
            }
            .setNegativeButton("关闭", null)
            .setCancelable(true)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
        scope.launch(Dispatchers.IO) {
            val release = runCatching { fetchLatestRelease() }
                .onFailure { Timber.w(it, "release check failed") }.getOrNull()
            if (release == null) {
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.setMessage("检查失败，网络连不上 GitHub。稍后再点右上角菜单「检查更新」重试。")
                    }
                }
                return@launch
            }
            if (release.number <= currentRelease) {
                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        dialog.setMessage("已是最新版 v$currentRelease，不用更新。")
                    }
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    dialog.setTitle("有新版本 ${release.tag}")
                    dialog.setMessage("正在下载… 0%")
                }
            }
            val apk = runCatching {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val out = File(dir, "trime-ime-${release.tag}.apk")
                if (!out.exists() || out.length() == 0L) {
                    downloadWithFallback(release.apkUrl, out) { percent: Int ->
                        scope.launch(Dispatchers.Main) {
                            if (dialog.isShowing) dialog.setMessage("正在下载 ${release.tag}… $percent%")
                        }
                    }
                }
                out
            }.onFailure { Timber.w(it, "apk download failed") }.getOrNull()
            withContext(Dispatchers.Main) {
                if (activity.isFinishing || activity.isDestroyed) return@withContext
                if (apk == null || !apk.exists() || apk.length() == 0L) {
                    dialog.setMessage("下载失败，检查网络后点右上角菜单「检查更新」重试。")
                } else {
                    readyApk = apk
                    dialog.setTitle("新版本 ${release.tag} 已下载好")
                    dialog.setMessage(cleanNotes(release.notes).ifBlank { "点安装即可更新。" })
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                }
            }
        }
    }

    private data class Release(val number: Int, val tag: String, val notes: String, val apkUrl: String)

    private fun fetchLatestRelease(): Release? {
        val json = JSONObject(httpGetText(RELEASES_API))
        val tag = json.optString("tag_name")
        val number = tag.removePrefix("v").toIntOrNull() ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                apkUrl = asset.optString("browser_download_url")
                break
            }
        }
        val url = apkUrl ?: return null
        return Release(number, tag, json.optString("body"), url)
    }

    private fun predownload(context: Context, release: Release): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "trime-ime-${release.tag}.apk")
        if (!out.exists() || out.length() == 0L) {
            downloadWithFallback(release.apkUrl, out) { }
        }
        return out
    }

    private fun showInstallDialog(activity: Activity, release: Release, apk: File) {
        AlertDialog.Builder(activity)
            .setTitle("新版本 ${release.tag} 已下载好")
            .setMessage(cleanNotes(release.notes).ifBlank { "点安装即可更新。" })
            .setPositiveButton("安装") { _, _ -> installApk(activity, apk) }
            .setNegativeButton("以后再说", null)
            .show()
    }

    private fun installApk(activity: Activity, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstall = apk
            Toast.makeText(activity, "请允许同文安装应用，允许后回来自动安装", Toast.LENGTH_LONG).show()
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                ),
            )
            return
        }
        pendingInstall = null
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    /**
     * 输入法服务启动时静默检查：配置热更新自动生效，APK 后台预下载。
     * 不弹窗、不打扰；6 小时最多查一次。
     */
    fun checkSilent(context: Context, scope: CoroutineScope, redeploy: Runnable) {
        val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_check", 0) < 6 * 60 * 60 * 1000L) return
        scope.launch(Dispatchers.IO) {
            val changed = runCatching { hotUpdateConfig() }
                .onFailure { Timber.w(it, "silent config update failed") }
                .getOrDefault(false)
            if (changed) withContext(Dispatchers.Main) { redeploy.run() }
            val release = runCatching { fetchLatestRelease() }.getOrNull() ?: return@launch
            prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
            if (release.number > currentRelease) {
                runCatching { predownload(context, release) }
                    .onFailure { Timber.w(it, "silent predownload failed") }
            }
        }
    }

    private fun showUpdateDialog(activity: Activity, scope: CoroutineScope, release: Release) {
        AlertDialog.Builder(activity)
            .setTitle("有新版本 ${release.tag}")
            .setMessage(cleanNotes(release.notes).ifBlank { "点立刻更新，在应用内下载并安装。" })
            .setPositiveButton("立刻更新") { _, _ -> downloadAndInstall(activity, scope, release) }
            .setNegativeButton("以后再说", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, scope: CoroutineScope, release: Release) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(activity, "请先允许同文安装应用，再点立刻更新", Toast.LENGTH_LONG).show()
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                ),
            )
            return
        }
        val progress = AlertDialog.Builder(activity)
            .setTitle("正在下载 ${release.tag}")
            .setMessage("0%")
            .setCancelable(false)
            .show()
        scope.launch(Dispatchers.IO) {
            val apk = runCatching {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val out = File(dir, "trime-ime-${release.tag}.apk")
                downloadWithFallback(release.apkUrl, out) { percent: Int ->
                    scope.launch(Dispatchers.Main) {
                        progress.setMessage("$percent%")
                    }
                }
                out
            }.onFailure { Timber.w(it, "apk download failed") }.getOrNull()
            withContext(Dispatchers.Main) {
                progress.dismiss()
                if (apk == null || !apk.exists() || apk.length() == 0L) {
                    Toast.makeText(activity, "下载失败，检查网络后再试", Toast.LENGTH_LONG).show()
                    return@withContext
                }
                val uri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    apk,
                )
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }
    }

    // ---------- 配置热更新 ----------

    /**
     * 拉 update/config.json 清单，逐个文件比对 sha256，
     * 有变化才下载并原子写入用户数据目录。返回是否有文件更新。
     */
    private suspend fun hotUpdateConfig(): Boolean {
        val manifest = JSONObject(httpGetText(CONFIG_MANIFEST))
        val files = manifest.optJSONArray("files") ?: return false
        var changed = false
        for (i in 0 until files.length()) {
            val item = files.getJSONObject(i)
            val source = item.getString("source") // 仓库内相对路径
            val target = item.getString("target") // 用户数据目录内相对路径
            val expectedSha = item.optString("sha256")
            val dest = File(DataManager.userDataDir, target)
            if (expectedSha.isNotEmpty() && dest.exists() && sha256(dest) == expectedSha) {
                continue
            }
            val bytes = httpGetBytes("$RAW_BASE/$source")
            if (expectedSha.isNotEmpty() && sha256(bytes) != expectedSha) {
                Timber.w("hot update sha mismatch: $source")
                continue
            }
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, dest.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(dest)) {
                dest.writeBytes(bytes)
                tmp.delete()
            }
            changed = true
            Timber.i("hot updated $target")
        }
        if (changed) {
            // 主题文件可能变了，重新加载当前主题
            runCatching {
                val themeId = ThemeManager.prefs.selectedTheme.getValue()
                ThemeManager.selectTheme(themeId)
            }.onFailure { Timber.w(it, "theme reload after hot update failed") }
        }
        return changed
    }

    // ---------- 网络 ----------

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "trime-ime-updater")
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    private fun withMirrors(url: String): List<String> =
        listOf(url, "https://gh-proxy.com/$url", "https://ghproxy.net/$url")

    private fun httpGetText(url: String): String {
        var last: Exception? = null
        for (candidate in withMirrors(url)) {
            try {
                return open(candidate).inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("fetch failed")
    }

    private fun httpGetBytes(url: String): ByteArray {
        var last: Exception? = null
        for (candidate in withMirrors(url)) {
            try {
                return open(candidate).inputStream.use { it.readBytes() }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("fetch failed")
    }

    /** 直连 GitHub 失败时走镜像前缀重试。 */
    private fun downloadWithFallback(url: String, out: File, onProgress: java.util.function.IntConsumer) {
        val candidates = listOf(url, "https://gh-proxy.com/$url", "https://ghproxy.net/$url")
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                download(candidate, out, onProgress)
                return
            } catch (e: Exception) {
                lastError = e
                Timber.w(e, "download failed from $candidate")
            }
        }
        throw lastError ?: IllegalStateException("download failed")
    }

    private fun download(url: String, out: File, onProgress: java.util.function.IntConsumer) {
        val conn = open(url)
        conn.readTimeout = 120_000
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                var lastPercent = -1
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (total > 0) {
                        val percent = (done * 100 / total).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress.accept(percent)
                        }
                    }
                }
            }
        }
        check(out.length() > 0) { "empty download" }
    }

    private fun sha256(file: File): String = sha256(file.readBytes())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
