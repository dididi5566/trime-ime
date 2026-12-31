/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import android.content.res.AssetManager
import android.os.Build
import com.osfans.trime.BuildConfig
import com.osfans.trime.TrimeApplication
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    private const val DATA_CHECKSUMS_NAME = "checksums.json"

    private val lock = ReentrantLock()

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    private fun serializeDataChecksums(checksums: DataChecksums): String = json.encodeToString(checksums)

    // If Android version supports direct boot, we put the hierarchy in device encrypted storage
    // instead of credential encrypted storage so that data can be accessed before user unlock
    private val dataDir: File =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Timber.d("Using device protected storage")
            appContext.createDeviceProtectedStorageContext().dataDir
        } else {
            File(appContext.applicationInfo.dataDir)
        }

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    private val externalFilesDir get() = TrimeApplication.getInstance().externalFilesDir

    val sharedDataDir = File(externalFilesDir, "shared").also { it.mkdirs() }
    val userDataDir = File(externalFilesDir, "rime").also { it.mkdirs() }

    val prebuiltDataDir = File(sharedDataDir, "build")
    val stagingDir = File(userDataDir, "build")

    /**
     * Return the absolute path of the compiled config file
     * based on given resource id.
     *
     * @param resourceId usually equals the config file name without the extension
     * @return the absolute path of the compiled config file
     */
    @JvmStatic
    fun resolveDeployedResourcePath(resourceId: String): String {
        val defaultPath = File(stagingDir, "$resourceId.yaml")
        if (!defaultPath.exists()) {
            val fallbackPath = File(prebuiltDataDir, "$resourceId.yaml")
            if (fallbackPath.exists()) return fallbackPath.absolutePath
        }
        return defaultPath.absolutePath
    }

    fun sync() = lock.withLock {
        // 新版 APK 自带主题必须盖过旧热更新主题：用户目录 trime.yaml 优先于
        // 包内 shared/，发布顺序或热更新延迟会让新版仍显示旧界面（v32 实测）。
        // 发布号变化时清掉热更新写入的主题与图标，改用包内新版；之后热更新
        // 拉到更新配置会重新写入。只清我们热更新写的文件，不动用户词库。
        val releaseMarker = File(dataDir, "last_release.txt")
        val lastRelease = releaseMarker.runCatching { readText().trim().toInt() }.getOrDefault(0)
        if (lastRelease != BuildConfig.RELEASE_NUMBER) {
            // 热更新写进用户目录的配置全部清掉，改用包内新版：旧
            // wanxiang.custom.yaml 会盖住包内版，translator/packs 不生效，
            // 打 ta 找不到 𲰼（真机实测）。只清我们热更新写的文件，
            // 不动用户词频库（*.userdb）与自加词。
            listOf(
                "trime.yaml", "wanxiang.custom.yaml", "wanxiang_t9.custom.yaml",
                "default.custom.yaml", "user.dict.yaml", "custom_phrase.txt",
                "custom_phrase.dict.yaml", "menu_hidden.txt", "key_bindings.yaml",
                "punctuation.yaml", "symbols.yaml",
                "lua/wanxiang/charset_filter.lua",
            ).forEach { runCatching { File(userDataDir, it).delete() } }
            // 旧编译产物全部清掉（table/prism/reverse/schema），只删几个
            // table 时旧 prism/reverse 仍会让已删字继续出现、新字查不到。
            // 只清 build/ 内容，不动 *.userdb 词频库；首次部署会慢一点。
            runCatching {
                File(userDataDir, "build").listFiles()?.forEach { it.deleteRecursively() }
            }
            runCatching { File(userDataDir, "backgrounds/icons").deleteRecursively() }
            runCatching { releaseMarker.writeText(BuildConfig.RELEASE_NUMBER.toString()) }
            Timber.i("Release changed $lastRelease -> ${BuildConfig.RELEASE_NUMBER}, stale hot-update theme cleared")
        }
        val destChecksumsFile = File(dataDir, DATA_CHECKSUMS_NAME)
        val oldChecksums =
            destChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val newChecksums = appContext.assets.dataChecksums()

        DataDiff.diff(oldChecksums, newChecksums).sortedByDescending { it.ordinal }.forEach {
            Timber.d("Diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> appContext.assets.copyFile(it.path)

                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> removePath(it.path).getOrThrow()
            }
        }

        destChecksumsFile.bufferedWriter().use {
            it.write(serializeDataChecksums(newChecksums))
        }

        Timber.d("Synced!")
    }

    private fun AssetManager.copyFile(filename: String) {
        open(filename).use { i ->
            File(externalFilesDir, filename)
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { o -> i.copyTo(o) }
        }
    }

    private fun removePath(path: String) = FileUtils.delete(externalFilesDir.resolve(path))
}
