/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import androidx.room.Room
import androidx.room.withTransaction
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.util.WeakHashSet
import com.osfans.trime.util.matchesAny
import com.osfans.trime.util.removeRegexSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.systemservices.clipboardManager
import timber.log.Timber

object ClipboardHelper :
    ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var clbDb: Database
    private lateinit var clbDao: DatabaseDao
    private lateinit var appContext: Context

    fun interface OnClipboardUpdateListener {
        fun onUpdate(bean: DatabaseBean)
    }

    private val mutex = Mutex()

    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = WeakHashSet<OnClipboardUpdateListener>()

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val clipPref = AppPrefs.defaultInstance().clipboard

    private val enabledPref = clipPref.clipboardListening

    @Keep
    private val enabledListener = PreferenceDelegate.OnChangeListener<Boolean> { _, value ->
        if (value) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
        }
    }

    private val limitPref = clipPref.clipboardLimit

    @Keep
    private val limitListener = PreferenceDelegate.OnChangeListener<Int> { _, _ ->
        launch { removeOutdated() }
    }

    private val compareRules: Set<Regex> by lazy {
        val rules by clipPref.clipboardCompareRules
        rules
            .split('\n')
            .map { Regex(it.trim()) }
            .toSet()
    }

    private val outputRules: Set<Regex> by lazy {
        val rules by clipPref.clipboardOutputRules
        rules
            .split('\n')
            .map { Regex(it) }
            .toSet()
    }

    var lastBean: DatabaseBean? = null

    private fun updateLastBean(bean: DatabaseBean) {
        lastBean = bean
        onUpdateListeners.forEach { it.onUpdate(bean) }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        // 剪贴板收集恢复（工具栏剪刀进剪贴板）；隐私输入开时由开关关掉。
        clbDb =
            Room
                .databaseBuilder(context, Database::class.java, "clipboard.db")
                .addMigrations(Database.MIGRATION_3_4)
                .build()
        clbDao = clbDb.databaseDao()
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(limitPref.key, limitPref.getValue())
        limitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
    }

    suspend fun get(id: Int) = clbDao.get(id)

    suspend fun haveUnpinned() = clbDao.haveUnpinned()

    fun allBeans() = clbDao.allBeans()

    suspend fun count(): Int = clbDao.itemCount()

    suspend fun insert(bean: DatabaseBean): Long = clbDao.insert(bean)

    suspend fun pin(id: Int) = clbDao.updatePinned(id, true)

    suspend fun unpin(id: Int) = clbDao.updatePinned(id, false)

    suspend fun updateText(
        id: Int,
        text: String,
    ) {
        lastBean?.let {
            if (id == it.id) updateLastBean(it.copy(text = text))
        }
        clbDao.updateText(id, text)
    }

    suspend fun delete(id: Int) {
        clbDao.delete(id)
        markCurrentClipSeen()
        updateItemCount()
    }

    suspend fun deleteAll(skipUnpinned: Boolean = true) {
        if (skipUnpinned) {
            clbDao.deleteAllUnpinned()
        } else {
            clbDao.deleteAll()
        }
        markCurrentClipSeen()
        updateItemCount()
    }

    private var lastClipTimestamp = -1L
    private var lastClipHash = 0

    /**
     * 此方法设置监听剪贴板变化，如有新的剪贴内容，就启动选定的剪贴板管理器
     *
     * - [compareRules] 比较规则。每次通知剪贴板管理器，都会保存 ClipBoardCompare 处理过的 string。
     * 如果两次处理过的内容不变，则不通知。
     *
     * - [outputRules] 输出规则。如果剪贴板内容与规则匹配，则不通知剪贴板管理器。
     */
    override fun onPrimaryClipChanged() {
        val clip = clipboardManager.primaryClip ?: return
        ingest(clip)
    }

    /**
     * 面板打开时主动读一次当前剪贴板：复制发生在别的 App 里、键盘没露面时，
     * 系统可能不给后台输入法发变化通知/读不到内容，只靠监听就会漏掉刚复制的
     * 那一条（剪刀点开是空的）。键盘露面后是前台，这时读得到。
     * 已处理过的同一条（时间戳相同）不重复进，删掉/清空后也不会复活。
     */
    fun importCurrentClip() {
        if (!enabledPref.getValue()) return
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull() ?: return
        ingest(clip)
    }

    private fun seenPrefs() =
        appContext.getSharedPreferences("clipboard_helper", Context.MODE_PRIVATE)

    private fun markCurrentClipSeen() {
        if (!::appContext.isInitialized) return
        val ts = runCatching { clipboardManager.primaryClip?.description?.timestamp }
            .getOrNull() ?: return
        if (ts > 0) {
            lastClipTimestamp = ts
            lastClipHash = runCatching { clipboardManager.primaryClip?.getItemAt(0)?.text?.toString()?.hashCode() }.getOrNull() ?: lastClipHash
            seenPrefs().edit().putLong("last_clip_timestamp", ts).apply()
        }
    }

    private fun ingest(clip: android.content.ClipData) {
        if (!::clbDao.isInitialized) return
        if (Build.VERSION.SDK_INT >= 33 &&
            clip.description.extras?.getBoolean(
                "android.content.extra.IS_SENSITIVE", false,
            ) == true
        ) return
        // 先同步把文字读出来再标记已处理：键盘没露面时系统可能给空内容，
        // 旧逻辑先记时间戳、后读文字，读空了也算处理过，之后点开面板
        // importCurrentClip 见时间戳相同直接跳过，新复制永远进不来。
        val text = runCatching {
            if (clip.itemCount == 0) null
            else clip.getItemAt(0).text?.toString()
                ?: clip.getItemAt(0).coerceToText(appContext)?.toString()
        }.getOrNull()
        if (text.isNullOrBlank()) return
        val timestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clip.description.timestamp
        } else 0L
        val hash = text.hashCode()
        val seen = if (::appContext.isInitialized) {
            seenPrefs().getLong("last_clip_timestamp", -1L)
        } else -1L
        // 同一条只进一次；时间戳为0（部分系统不给）时靠内容哈希判重，
        // 但复制了新内容哈希不同照样进，不会卡死在第一条。
        if (timestamp > 0 && timestamp == lastClipTimestamp && hash == lastClipHash) return
        if (timestamp > 0 && timestamp == seen && hash == lastClipHash) return
        if (timestamp <= 0 && hash == lastClipHash &&
            System.currentTimeMillis() - lastClipTimestamp < 1000L
        ) return
        lastClipTimestamp = if (timestamp > 0) timestamp else System.currentTimeMillis()
        lastClipHash = hash
        if (::appContext.isInitialized && timestamp > 0) {
            seenPrefs().edit().putLong("last_clip_timestamp", timestamp).apply()
        }
        launch {
            mutex.withLock {
                val bean = DatabaseBean(text = text)
                if (bean.text.matchesAny(outputRules) ||
                    bean.text.removeRegexSet(compareRules).isEmpty()
                ) {
                    return@withLock
                }
                try {
                    clbDao.find(bean.text)?.let {
                        updateLastBean(it.copy(time = bean.time))
                        clbDao.updateTime(it.id, bean.time)
                        return@withLock
                    }
                    val insertedBean =
                        clbDb.withTransaction {
                            val rowId = clbDao.insert(bean)
                            removeOutdated()
                            updateItemCount()
                            clbDao.get(rowId) ?: bean
                        }
                    updateLastBean(insertedBean)
                    updateItemCount()
                } catch (exception: Exception) {
                    Timber.w("Failed to update clipboard database: $exception")
                    updateLastBean(bean)
                }
            }
        }
    }

    private suspend fun removeOutdated() {
        val limit = limitPref.getValue()
        val unpinned = clbDao.getAllUnpinned()
        if (unpinned.size > limit) {
            val outdated =
                unpinned
                    .sortedBy { it.id }
                    .getOrNull(unpinned.size - limit)
            clbDao.deletedUnpinnedEarlierThan(outdated?.time ?: System.currentTimeMillis())
        }
    }
}
