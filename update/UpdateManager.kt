/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 两层自动更新：
 * 1) 小改免更新：主题/词条/图标等配置从仓库拉取热更新，
 *    写进用户数据目录后重新部署，不用装新 APK。
 * 2) 应用内更新：框架级改动才发新版。输入法后台静默预下载 APK
 *    （仅非计费网络），打开同文时只剩点一次「安装」；
 *    没预下载好时打开同文立即检查、弹窗下载，手动检查走右上角菜单。
 *
 * 国内 GitHub 慢：所有请求走镜像竞速（先到先得，慢的直接断开），
 * APK 下载镜像优先、断点续传。版本信息优先读仓库 update/version.json
 * （raw 镜像快、无 API 限流），读不到再回退 GitHub Releases API；
 * 后台静默检查反过来以 API 为准，防止 version.json 忘了更新而漏报。
 */

package com.osfans.trime.util

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.core.content.FileProvider
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.data.theme.ThemeManager
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber

object UpdateManager {
    private const val REPO = "dididi5566/trime-ime"
    private const val RELEASES_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val RAW_BASE = "https://raw.githubusercontent.com/$REPO/main"
    private const val BUNDLED_CONFIG_VERSION = 17
    private const val CONFIG_MANIFEST = "$RAW_BASE/update/config.json"
    private const val VERSION_JSON = "$RAW_BASE/update/version.json"

    /** 当前发布号，与 GitHub Release 标签 v<号> 对应，构建时写进 BuildConfig。 */
    private val currentRelease: Int get() = BuildConfig.RELEASE_NUMBER

    // 节流：打开应用立即查（配置+版本），后台静默配置 1 小时、版本 6 小时。
    private const val CONFIG_INTERVAL_MS = 60 * 60 * 1000L
    private const val RELEASE_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val RETRY_AFTER_FAIL_MS = 30 * 60 * 1000L
    private const val AUTO_RECHECK_GUARD_MS = 10 * 60 * 1000L

    /**
     * 国内可用的 GitHub 前缀镜像（2026-12 实测可用的一批）。
     * 公益镜像随时可能下线，所以永远是竞速/逐个重试 + 直连兜底，
     * 绝不只靠某一个。完整性不靠镜像：配置文件验 sha256，
     * APK 验大小/包名，安装时系统再验签名。
     */
    private val MIRRORS = listOf(
        "https://edgeone.gh-proxy.org/",
        "https://gh-proxy.org/",
        "https://cdn.gh-proxy.org/",
        "https://ghproxy.net/",
    )

    /** 热更新与 APK 下载各自单飞，避免打开应用与后台静默同时写同一文件。 */
    private val hotMutex = Mutex()
    private val downloadMutex = Mutex()

    /** 已下载好、等用户授权「安装未知应用」后回来自动安装的 APK。 */
    private var pendingInstall: File? = null

    private val silentStarted = AtomicBoolean(false)
    private val autoCheckInFlight = AtomicBoolean(false)
    @Volatile private var lastAutoCheckMs = 0L
    @Volatile private var lastLaunchConfigMs = 0L
    @Volatile private var activeDialog: AlertDialog? = null

    /** 更新说明里不许出现的词，弹窗展示前清掉；过长截断，免得弹窗撑满屏。 */
    private fun cleanNotes(notes: String): String {
        val cleaned = notes.replace("搜狗小米版", "小米版").replace("搜狗", "").trim()
        return if (cleaned.length > 600) cleaned.take(600) + "…" else cleaned
    }

    /** 从授权页回来时调用：已授权就直接打开系统安装器。 */
    fun onResume(activity: Activity) {
        val apk = pendingInstall ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (!apk.exists()) {
            pendingInstall = null
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        ) {
            installApk(activity, apk)
        }
    }

    /**
     * 打开应用时调用：立即查配置热更新和 APK 新版。
     * 没新版/查不到时不弹窗打扰；有新版（或已预下载好）才弹窗点安装。
     * [redeploy] 在配置有变化时回调，用于重新部署词库。
     */
    fun checkOnLaunch(activity: Activity, scope: CoroutineScope, redeploy: Runnable) {
        val now = System.currentTimeMillis()
        if (now - lastLaunchConfigMs >= 2 * 60 * 1000L) {
            lastLaunchConfigMs = now
            scope.launch(Dispatchers.IO) {
                val changed = runCatching { hotUpdateConfig() }
                    .onFailure { Timber.w(it, "launch config update failed") }
                    .getOrDefault(false)
                if (changed) withContext(Dispatchers.Main) { redeploy.run() }
            }
        }
        check(activity, scope, manual = false)
    }

    /** 手动检查（右上角菜单）：立刻弹窗显示 检查中→下载进度→点安装。 */
    fun checkNow(activity: Activity, scope: CoroutineScope) {
        check(activity, scope, manual = true)
    }

    private fun check(activity: Activity, scope: CoroutineScope, manual: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        // 已有更新弹窗在显示就不叠第二个（旋转重建时旧弹窗属于已销毁的 Activity，不算）。
        val showing = activeDialog
        if (showing != null && showing.isShowing &&
            (showing.context as? Activity)?.isDestroyed != true
        ) {
            return
        }
        // 打开应用立即查，但同一进程 10 分钟内查过且没新版就不再联网查
        // （旋转屏幕重建 MainActivity 不会重复弹窗/重复请求）；
        // 已预下载好的待安装不受此限，下方先查它。
        val skipFetch = !manual &&
            System.currentTimeMillis() - lastAutoCheckMs < AUTO_RECHECK_GUARD_MS
        if (!manual && !autoCheckInFlight.compareAndSet(false, true)) return
        // 「安装」按钮必须在弹窗创建时就带上：AlertDialog 显示后再
        // setButton 加的按钮不会出现在界面上（v17 弹窗只有「关闭」的根源）。
        // 先隐藏/禁用，下载好再显示启用。
        val state = DialogState()
        val dialog = if (manual) {
            AlertDialog.Builder(activity)
                .setTitle("检查更新")
                .setMessage("正在检查新版本…（当前 v$currentRelease）")
                .setPositiveButton("安装") { _, _ -> onPositiveClick(activity, scope, state) }
                .setNegativeButton("关闭", null)
                .setCancelable(true)
                .show()
        } else {
            null
        }
        if (dialog != null) {
            state.dialog = dialog
            trackDialog(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.visibility = View.GONE
        }
        scope.launch(Dispatchers.IO) {
            try {
                // 已预下载好：直接弹安装，不依赖当下网络（GitHub 连不上也能装）。
                // 校验 APK（读文件算 sha）放 IO 线程，不卡界面。
                loadPending(activity)?.let { (release, apk) ->
                    withContext(Dispatchers.Main) {
                        if (activity.isFinishing || activity.isDestroyed) return@withContext
                        state.dialog?.dismiss()
                        showInstallDialog(activity, release, apk)
                    }
                    return@launch
                }
                if (skipFetch) return@launch
                val release = runCatching { fetchLatestRelease(preferApi = false) }
                    .onFailure { Timber.w(it, "release check failed") }.getOrNull()
                if (!manual && release != null) lastAutoCheckMs = System.currentTimeMillis()
                if (release == null) {
                    if (manual) {
                        updateDialog(activity, state) {
                            it.setMessage("检查失败，网络连不上 GitHub。稍后再点右上角菜单「检查更新」重试。")
                        }
                    }
                    return@launch
                }
                if (release.number <= currentRelease) {
                    clearPending(activity)
                    if (manual) {
                        updateDialog(activity, state) {
                            it.setMessage("已是最新版 v$currentRelease，不用更新。")
                        }
                    }
                    return@launch
                }
                val cached = cachedApk(activity, release)
                withContext(Dispatchers.Main) {
                    if (activity.isFinishing || activity.isDestroyed) return@withContext
                    val d = state.dialog ?: AlertDialog.Builder(activity)
                        .setTitle("有新版本 ${release.tag}")
                        .setMessage(cleanNotes(release.notes).ifBlank { "点安装即可更新。" })
                        .setPositiveButton("安装") { _, _ ->
                            onPositiveClick(activity, scope, state)
                        }
                        .setNegativeButton("以后再说", null)
                        .setCancelable(true)
                        .show().also {
                            state.dialog = it
                            trackDialog(it)
                        }
                    state.release = release
                    d.setTitle("有新版本 ${release.tag}")
                    when {
                        cached != null -> markReady(activity, state, cached)
                        manual || !isMetered(activity) -> startDownload(activity, scope, state)
                        else -> {
                            // 计费网络不自动下 90MB，等用户自己点。
                            state.phase = DialogState.Phase.WAITING_DOWNLOAD
                            d.setMessage(
                                (cleanNotes(release.notes).ifBlank { "有新版本可以更新。" }) +
                                    "\n\n当前是计费网络，点「下载」开始下载（约 90MB）。",
                            )
                            d.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                                text = "下载"
                                visibility = View.VISIBLE
                                isEnabled = true
                                // 接管点击，免得 AlertDialog 点按钮自动关弹窗。
                                setOnClickListener { startDownload(activity, scope, state) }
                            }
                        }
                    }
                }
            } finally {
                if (!manual) autoCheckInFlight.set(false)
            }
        }
    }

    /** 更新弹窗的状态机：等下载 → 下载中 → 可安装。 */
    private class DialogState {
        enum class Phase { CHECKING, WAITING_DOWNLOAD, DOWNLOADING, READY }
        var dialog: AlertDialog? = null
        var release: Release? = null
        var readyApk: File? = null
        var phase: Phase = Phase.CHECKING
    }

    private fun trackDialog(dialog: AlertDialog) {
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
    }

    private fun updateDialog(activity: Activity, state: DialogState, block: (AlertDialog) -> Unit) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            state.dialog?.takeIf { it.isShowing }?.let(block)
        }
    }

    private fun onPositiveClick(activity: Activity, scope: CoroutineScope, state: DialogState) {
        when (state.phase) {
            DialogState.Phase.WAITING_DOWNLOAD -> {
                // 点「下载」不能让弹窗关掉：AlertDialog 按钮默认点击后关闭，
                // 这里在 startDownload 里接管点击，见下方。
                startDownload(activity, scope, state)
            }
            DialogState.Phase.READY -> state.readyApk?.let { installApk(activity, it) }
            else -> Unit
        }
    }

    private fun markReady(activity: Activity, state: DialogState, apk: File) {
        val release = state.release ?: return
        state.phase = DialogState.Phase.READY
        state.readyApk = apk
        savePending(activity, release, apk)
        state.dialog?.apply {
            setTitle("新版本 ${release.tag} 已下载好")
            setMessage(cleanNotes(release.notes).ifBlank { "点安装即可更新。" })
            getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                text = "安装"
                visibility = View.VISIBLE
                isEnabled = true
            }
        }
    }

    private fun startDownload(activity: Activity, scope: CoroutineScope, state: DialogState) {
        val release = state.release ?: return
        val dialog = state.dialog ?: return
        state.phase = DialogState.Phase.DOWNLOADING
        dialog.setTitle("有新版本 ${release.tag}")
        dialog.setMessage("正在下载…")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            text = "安装"
            visibility = View.VISIBLE
            isEnabled = false
            // 接管点击：下载中点按钮不关弹窗；下好后 phase=READY 再点才安装。
            setOnClickListener {
                if (state.phase == DialogState.Phase.READY) {
                    state.readyApk?.let { installApk(activity, it) }
                    dialog.dismiss()
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            val apk = runCatching { downloadApk(activity, release) { percent, done, total ->
                scope.launch(Dispatchers.Main) {
                    if (!dialog.isShowing) return@launch
                    dialog.setMessage(
                        if (percent >= 0) {
                            "正在下载 ${release.tag}… $percent%"
                        } else {
                            "正在下载 ${release.tag}… ${done / 1024 / 1024}MB"
                        },
                    )
                }
            } }.onFailure { Timber.w(it, "apk download failed") }.getOrNull()
            withContext(Dispatchers.Main) {
                if (activity.isFinishing || activity.isDestroyed) return@withContext
                if (apk == null) {
                    state.phase = DialogState.Phase.WAITING_DOWNLOAD
                    if (dialog.isShowing) {
                        dialog.setMessage("下载失败，检查网络后点「下载」重试。")
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                            text = "下载"
                            visibility = View.VISIBLE
                            isEnabled = true
                            setOnClickListener { startDownload(activity, scope, state) }
                        }
                    }
                } else {
                    // 用户已关掉弹窗也没关系：已存为待安装，下次打开直接弹安装。
                    markReady(activity, state, apk)
                }
            }
        }
    }

    private fun showInstallDialog(activity: Activity, release: Release, apk: File) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle("新版本 ${release.tag} 已下载好")
            .setMessage(cleanNotes(release.notes).ifBlank { "点安装即可更新。" })
            .setPositiveButton("安装") { _, _ -> installApk(activity, apk) }
            .setNegativeButton("以后再说", null)
            .show()
        trackDialog(dialog)
    }

    private fun installApk(activity: Activity, apk: File) {
        if (!apk.exists() || apk.length() == 0L) {
            pendingInstall = null
            clearPending(activity)
            Toast.makeText(activity, "安装包不见了，点右上角菜单「检查更新」重新下载", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstall = apk
            Toast.makeText(activity, "请允许同文安装应用，允许后回来自动安装", Toast.LENGTH_LONG).show()
            runCatching {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}"),
                    ),
                )
            }.onFailure { Timber.w(it, "open unknown-sources settings failed") }
            return
        }
        pendingInstall = null
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            activity.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.onFailure {
            Timber.w(it, "launch installer failed")
            Toast.makeText(activity, "打不开系统安装器，稍后再试", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 输入法服务启动时调用：后台静默循环（进程活着就一直查，
     * 不依赖服务重启）。配置热更新自动生效，APK 仅在非计费网络预下载。
     * 不弹窗、不打扰；配置 1 小时、版本 6 小时最多查一次，失败 30 分钟后重试。
     */
    fun checkSilent(context: Context, scope: CoroutineScope, redeploy: Runnable) {
        if (!silentStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    runCatching { silentOnce(appContext, redeploy) }
                        .onFailure { Timber.w(it, "silent check failed") }
                    delay(RETRY_AFTER_FAIL_MS)
                }
            } finally {
                silentStarted.set(false)
            }
        }
    }

    private suspend fun silentOnce(context: Context, redeploy: Runnable) {
        val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()

        if (now - prefs.getLong("last_config_check", 0) >= CONFIG_INTERVAL_MS) {
            // 先占位再请求，防止多处同时触发重复拉取。
            prefs.edit().putLong("last_config_check", now).apply()
            val result = runCatching { hotUpdateConfig() }
            result.onFailure {
                Timber.w(it, "silent config update failed")
                prefs.edit()
                    .putLong("last_config_check", now - CONFIG_INTERVAL_MS + RETRY_AFTER_FAIL_MS)
                    .apply()
            }
            if (result.getOrDefault(false)) {
                withContext(Dispatchers.Main) { redeploy.run() }
            }
        }

        if (now - prefs.getLong("last_release_check", 0) < RELEASE_INTERVAL_MS) return
        prefs.edit().putLong("last_release_check", now).apply()
        // 静默检查以 API 为准，防止 version.json 忘了更新而一直漏报新版。
        val release = runCatching { fetchLatestRelease(preferApi = true) }.getOrNull()
        if (release == null) {
            prefs.edit()
                .putLong("last_release_check", now - RELEASE_INTERVAL_MS + RETRY_AFTER_FAIL_MS)
                .apply()
            return
        }
        if (release.number <= currentRelease) {
            clearPending(context)
            return
        }
        if (cachedApk(context, release) != null) {
            savePending(context, release, apkFile(context, release))
            return
        }
        if (isMetered(context)) {
            // 计费网络不预下载 90MB；1 小时后再看是否切到 WiFi。
            prefs.edit()
                .putLong("last_release_check", now - RELEASE_INTERVAL_MS + CONFIG_INTERVAL_MS)
                .apply()
            return
        }
        runCatching { downloadApk(context, release) { _, _, _ -> } }
            .onSuccess { savePending(context, release, it) }
            .onFailure {
                Timber.w(it, "silent predownload failed")
                prefs.edit()
                    .putLong("last_release_check", now - RELEASE_INTERVAL_MS + RETRY_AFTER_FAIL_MS)
                    .apply()
            }
    }

    // ---------- 版本信息 ----------

    private data class Release(
        val number: Int,
        val tag: String,
        val notes: String,
        val apkUrl: String,
        val size: Long = 0,
        val sha256: String = "",
    )

    /**
     * [preferApi]=false：先读仓库 update/version.json（快、无限流），
     * 读不到回退 API。[preferApi]=true 反过来。
     * version.json 格式：{"number":23,"tag":"v23","apk":"trime-ime-v23.apk",
     * "size":123,"sha256":"…","notes":"…"}，发新版时与 Release 一起更新。
     */
    private suspend fun fetchLatestRelease(preferApi: Boolean): Release? {
        val first = if (preferApi) ::fetchFromApi else ::fetchFromVersionJson
        val second = if (preferApi) ::fetchFromVersionJson else ::fetchFromApi
        return runCatching { first() }.getOrNull() ?: runCatching { second() }.getOrNull()
    }

    private suspend fun fetchFromVersionJson(): Release? {
        val json = JSONObject(httpGetJsonText(VERSION_JSON))
        val number = json.optInt("number", 0)
        val tag = json.optString("tag").ifBlank { "v$number" }
        val apk = json.optString("apk")
        if (number <= 0 || apk.isBlank()) return null
        val url = if (apk.startsWith("http")) {
            apk
        } else {
            "https://github.com/$REPO/releases/download/$tag/$apk"
        }
        return Release(
            number = number,
            tag = tag,
            notes = json.optString("notes"),
            apkUrl = url,
            size = json.optLong("size", 0),
            sha256 = json.optString("sha256"),
        )
    }

    private suspend fun fetchFromApi(): Release? {
        val json = JSONObject(httpGetJsonText(RELEASES_API))
        val tag = json.optString("tag_name")
        val number = Regex("""\d+""").find(tag)?.value?.toIntOrNull() ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        // 挑 APK：排除 unsigned，优先文件名带标签的，其次体积最大的，
        // 免得 Release 里有多个 APK 时下错。
        var best: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.contains("unsigned", ignoreCase = true)) continue
            val current = best
            if (current == null ||
                (name.contains(tag) && !current.optString("name").contains(tag)) ||
                asset.optLong("size") > current.optLong("size")
            ) {
                best = asset
            }
        }
        val asset = best ?: return null
        val url = asset.optString("browser_download_url")
        if (url.isBlank()) return null
        return Release(
            number = number,
            tag = tag,
            notes = json.optString("body"),
            apkUrl = url,
            size = asset.optLong("size", 0),
        )
    }

    // ---------- 待安装（预下载）记录 ----------

    private fun apkFile(context: Context, release: Release): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(dir, "trime-ime-${release.tag}.apk")
    }

    /** 缓存里已有完整可装的该版本 APK 时返回它，否则 null（半截文件不算）。 */
    private fun cachedApk(context: Context, release: Release): File? {
        val out = apkFile(context, release)
        return if (isValidApk(context, out, release)) out else null
    }

    private fun isValidApk(context: Context, file: File, release: Release): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        if (release.size > 0 && file.length() != release.size) return false
        if (release.sha256.isNotEmpty() && sha256(file) != release.sha256) return false
        val info = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        }.getOrNull() ?: return false
        return info.packageName == context.packageName
    }

    private fun savePending(context: Context, release: Release, apk: File) {
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .putInt("pending_number", release.number)
            .putString("pending_tag", release.tag)
            .putString("pending_notes", release.notes)
            .putString("pending_apk_url", release.apkUrl)
            .putLong("pending_size", release.size)
            .putString("pending_sha256", release.sha256)
            .putString("pending_path", apk.absolutePath)
            .apply()
    }

    /** 已预下载好且仍比当前版本新、文件完整时返回它；过期记录顺手清掉。 */
    private fun loadPending(context: Context): Pair<Release, File>? {
        val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        val number = prefs.getInt("pending_number", 0)
        if (number <= currentRelease) {
            if (number != 0) clearPending(context)
            return null
        }
        val release = Release(
            number = number,
            tag = prefs.getString("pending_tag", "v$number") ?: "v$number",
            notes = prefs.getString("pending_notes", "") ?: "",
            apkUrl = prefs.getString("pending_apk_url", "") ?: "",
            size = prefs.getLong("pending_size", 0),
            sha256 = prefs.getString("pending_sha256", "") ?: "",
        )
        val path = prefs.getString("pending_path", null) ?: return null
        val apk = File(path)
        if (!isValidApk(context, apk, release)) {
            clearPending(context)
            return null
        }
        return release to apk
    }

    private fun clearPending(context: Context) {
        context.getSharedPreferences("update", Context.MODE_PRIVATE).edit()
            .remove("pending_number").remove("pending_tag").remove("pending_notes")
            .remove("pending_apk_url").remove("pending_size").remove("pending_sha256")
            .remove("pending_path")
            .apply()
    }

    // ---------- APK 下载（镜像优先、断点续传、完整性校验） ----------

    private suspend fun downloadApk(
        context: Context,
        release: Release,
        onProgress: (percent: Int, done: Long, total: Long) -> Unit,
    ): File = downloadMutex.withLock {
        cachedApk(context, release)?.let { return@withLock it }
        val out = apkFile(context, release)
        val part = File(out.parentFile, out.name + ".part")
        var lastError: Exception? = null
        // 大文件不竞速（浪费流量），镜像逐个试、直连兜底；换源时靠 .part 续传。
        for (candidate in MIRRORS.map { it + release.apkUrl } + release.apkUrl) {
            try {
                download(candidate, part, release.size, onProgress)
                lastError = null
                break
            } catch (e: Exception) {
                lastError = e
                Timber.w(e, "download failed from $candidate")
            }
        }
        lastError?.let { throw it }
        if (!isValidApk(context, part, release)) {
            // 大小/sha/包名对不上：多半是镜像给了坏文件，删掉免得下次续传拼接。
            part.delete()
            throw IOException("downloaded apk invalid")
        }
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) {
            part.copyTo(out, overwrite = true)
            part.delete()
        }
        out
    }

    private fun download(
        url: String,
        part: File,
        expectedSize: Long,
        onProgress: (percent: Int, done: Long, total: Long) -> Unit,
    ) {
        var offset = if (part.exists()) part.length() else 0L
        if (expectedSize > 0 && offset > expectedSize) {
            part.delete()
            offset = 0
        }
        if (expectedSize > 0 && offset == expectedSize) return
        val conn = open(url)
        conn.readTimeout = 30_000 // 30 秒没数据就换源续传，不死等
        if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
        try {
            val code = conn.responseCode
            val append = when (code) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    // 校验镜像真的从 offset 续传，防拼接错位。
                    val range = conn.getHeaderField("Content-Range") ?: ""
                    val start = Regex("""bytes (\d+)-""").find(range)?.groupValues?.get(1)
                        ?.toLongOrNull()
                    if (start != null && start != offset) {
                        part.delete()
                        throw IOException("range mismatch: $range vs $offset")
                    }
                    true
                }
                HttpURLConnection.HTTP_OK -> {
                    offset = 0 // 服务器不支持续传，从头下
                    false
                }
                416 -> { // Range 不可满足：要么已下完，要么 .part 是坏的
                    if (expectedSize > 0 && offset == expectedSize) return
                    part.delete()
                    throw IOException("range not satisfiable")
                }
                else -> throw IOException("HTTP $code")
            }
            val total = when {
                expectedSize > 0 -> expectedSize
                conn.contentLengthLong > 0 -> offset + conn.contentLengthLong
                else -> -1L
            }
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = offset
                    var lastReported = -1L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        val percent = if (total > 0) (done * 100 / total).toInt() else -1
                        val bucket = if (percent >= 0) percent.toLong() else done / 1024 / 1024
                        if (bucket != lastReported) {
                            lastReported = bucket
                            onProgress(percent, done, total)
                        }
                    }
                    if (total > 0 && done != total) {
                        // 截断的流也算失败；.part 保留，下个源续传。
                        throw IOException("truncated: $done/$total")
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    // ---------- 配置热更新 ----------

    /**
     * 拉 update/config.json 清单，逐个文件比对 sha256，
     * 有变化才下载并原子写入用户数据目录。返回是否有文件更新。
     * 单个文件失败不影响其他文件；没有 sha256 的条目一律不写（防镜像篡改）。
     */
    private suspend fun hotUpdateConfig(): Boolean = hotMutex.withLock {
        val manifest = JSONObject(httpGetJsonText(CONFIG_MANIFEST))
        // 清单可声明最低发布号：主题用了新版才有的绘制方式时，
        // 旧版整包跳过热更新，等应用内更新装上新版再拉，避免界面缺件。
        val minRelease = manifest.optInt("min_release", 0)
        if (currentRelease < minRelease) return@withLock false
        // 清单比包内自带配置旧时整包跳过：Release 先发、config 后推时
        // 旧清单会把旧主题写回用户目录盖住新版（v32 实测）。
        if (manifest.optInt("version", 0) < BUNDLED_CONFIG_VERSION) return@withLock false
        val files = manifest.optJSONArray("files") ?: return@withLock false
        val baseDir = DataManager.userDataDir.canonicalFile
        var changed = false
        for (i in 0 until files.length()) {
            val item = files.getJSONObject(i)
            val result = runCatching {
                val source = item.getString("source") // 仓库内相对路径
                val target = item.getString("target") // 用户数据目录内相对路径
                val expectedSha = item.optString("sha256")
                check(expectedSha.isNotEmpty()) { "no sha256 for $source" }
                val dest = File(baseDir, target).canonicalFile
                check(dest.path.startsWith(baseDir.path + File.separator)) {
                    "target escapes user data dir: $target"
                }
                if (dest.exists() && sha256(dest) == expectedSha) return@runCatching false
                val bytes = httpGetBytes("$RAW_BASE/$source") { sha256(it) == expectedSha }
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, dest.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                Timber.i("hot updated $target")
                true
            }
            result.onFailure { Timber.w(it, "hot update file failed") }
            if (result.getOrDefault(false)) changed = true
        }
        if (changed) {
            // 主题文件可能变了，重新加载当前主题
            runCatching {
                val themeId = ThemeManager.prefs.selectedTheme.getValue()
                ThemeManager.selectTheme(themeId)
            }.onFailure { Timber.w(it, "theme reload after hot update failed") }
        }
        changed
    }

    // ---------- 网络（镜像竞速） ----------

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "trime-ime-updater")
            if (url.contains("api.github.com")) {
                setRequestProperty("Accept", "application/vnd.github+json")
            }
        }

    /**
     * 候选地址：镜像 + 直连同时竞速，先成功者胜，其余断开。
     * raw 文件额外加 jsDelivr 兜底（延迟 3 秒起跑：它有约 12 小时缓存，
     * 只在镜像和直连都慢/失败时才用，免得拿到旧清单）。
     */
    private fun candidates(url: String): List<Pair<Long, String>> {
        val list = mutableListOf<Pair<Long, String>>()
        MIRRORS.forEach { list.add(0L to it + url) }
        list.add(0L to url)
        if (url.startsWith("$RAW_BASE/")) {
            val path = url.removePrefix("$RAW_BASE/")
            list.add(3_000L to "https://cdn.jsdelivr.net/gh/$REPO@main/$path")
        }
        return list
    }

    private suspend fun httpGetJsonText(url: String): String =
        String(httpGetBytes(url) { it.decodeToString().trimStart().startsWith("{") })

    private suspend fun httpGetBytes(
        url: String,
        validate: (ByteArray) -> Boolean = { true },
    ): ByteArray = coroutineScope {
        val deferreds = candidates(url).map { (delayMs, candidate) ->
            async(Dispatchers.IO) {
                if (delayMs > 0) delay(delayMs)
                runCatching {
                    var connRef: HttpURLConnection? = null
                    try {
                        fetchBytes(candidate) { connRef = it }
                            .also { check(validate(it)) { "invalid content from $candidate" } }
                    } finally {
                        connRef?.disconnect()
                    }
                }
            }
        }
        val pending = deferreds.toMutableList()
        var lastError: Throwable? = null
        try {
            while (pending.isNotEmpty()) {
                val (done, result) = select {
                    pending.forEach { d -> d.onAwait { d to it } }
                }
                pending.remove(done)
                result.getOrNull()?.let { return@coroutineScope it }
                lastError = result.exceptionOrNull()
            }
            throw lastError ?: IOException("fetch failed: $url")
        } finally {
            deferreds.forEach { it.cancel() }
        }
    }

    /** 小文件专用（清单/配置/版本信息），上限 8MB 防镜像返回异常大内容。 */
    private fun fetchBytes(url: String, onConnection: (HttpURLConnection) -> Unit): ByteArray {
        val conn = open(url)
        onConnection(conn)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code: $url")
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    check(out.size() <= 8 * 1024 * 1024) { "response too large: $url" }
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun isMetered(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.isActiveNetworkMetered
    }.getOrDefault(false) // 没权限/异常时按旧行为处理，不挡更新

    /** 流式算 sha，APK 有 90MB，不能整文件读进内存。 */
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
