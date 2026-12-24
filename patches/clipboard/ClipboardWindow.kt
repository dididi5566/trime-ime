/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.app.AlertDialog
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import com.osfans.trime.R
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.segments.SegmentsWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.ClipEditActivity
import com.osfans.trime.util.AppUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.DI
import org.kodein.di.instance
import splitties.views.recyclerview.verticalLayoutManager

class ClipboardWindow(di: DI, private val initialTab: Int = 0) : BoardWindow.BarBoardWindow(di) {

    // 标题栏用自己的 ClipboardTitleUi（返回/常用语胶囊/添加），
    // TabUi 不要再叠一层返回钮+标题，否则挤压裁切。
    override val showTitle: Boolean = false

    private val service: TrimeInputMethodService by instance()
    private val windowManager: BoardWindowManager by instance()
    private val scope: ThemeScope by instance()
    private val theme: Theme get() = scope.theme

    private lateinit var clipboardLayout: ClipboardLayout
    private lateinit var clipboardPagesAdapter: ClipboardPagesAdapter
    private var wasAttached = false

    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    // 入口决定形态，两边都是单页：工具栏剪刀进来（initialTab=0）只有剪贴板，
    // 不要常用语标签；底栏右/菜单常用语进来（initialTab=1）只有常用语。
    private val phrasesOnly = initialTab == 1
    private var currentTab = initialTab

    private val collectionBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { CollectionHelper.allBeans() }
    }
    private val clipboardBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { ClipboardHelper.allBeans() }
    }
    private var collectionBeansSubmitJob: Job? = null
    private var clipboardBeansSubmitJob: Job? = null

    private val collectionBeansAdapter by lazy {
        object : ClipboardAdapter(scope) {
            override fun onPaste(bean: DatabaseBean) {
                val text = bean.text ?: return
                service.commitText(text)
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_COLLECTION)
            }

            override fun onShare(bean: DatabaseBean) {
                val text = bean.text ?: return
                launchTextSharing(text)
            }

            override fun onSegment(bean: DatabaseBean) {
                val text = bean.text ?: return
                windowManager.attachWindow(SegmentsWindow(di, text))
            }

            override fun onDelete(id: Int) {
                // 删除先确认，别长按误触就没了。
                service.lifecycleScope.launch {
                    val text = CollectionHelper.get(id)?.text.orEmpty()
                    val dialog = AlertDialog.Builder(context)
                        .setTitle("删除常用语")
                        .setMessage(text.take(80))
                        .setPositiveButton("删除") { _, _ ->
                            service.lifecycleScope.launch {
                                CollectionHelper.delete(id)
                                Toast.makeText(service, "已删除", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .create()
                    runCatching { service.showDialog(dialog) }
                }
            }

            override fun onPin(id: Int) {
                service.lifecycleScope.launch { CollectionHelper.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { CollectionHelper.unpin(id) }
            }

            override val enableCollection: Boolean = false
        }
    }

    private val collectionPage by lazy {
        ClipboardPageUi(context, scope).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = collectionBeansAdapter
            }
        }
    }

    private val clipboardBeansAdapter by lazy {
        object : ClipboardAdapter(scope) {
            override fun onPaste(bean: DatabaseBean) {
                val text = bean.text ?: return
                service.commitText(text, countStats = false) // 粘贴不算输入字数
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_CLIPBOARD)
            }

            override fun onShare(bean: DatabaseBean) {
                bean.text?.let { launchTextSharing(it) }
            }

            override fun onSegment(bean: DatabaseBean) {
                bean.text?.let { windowManager.attachWindow(SegmentsWindow(di, it)) }
            }

            override fun onCollect(bean: DatabaseBean) {
                bean.text?.let {
                    CollectionHelper.addNewBean(it)
                    Toast.makeText(service, "已收藏到常用语", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onPin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.unpin(id) }
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch {
                    val text = ClipboardHelper.get(id)?.text.orEmpty()
                    val dialog = AlertDialog.Builder(context)
                        .setTitle("删除这条剪贴板")
                        .setMessage(text.take(80))
                        .setPositiveButton("删除") { _, _ ->
                            service.lifecycleScope.launch {
                                ClipboardHelper.delete(id)
                                Toast.makeText(service, "已删除", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .create()
                    runCatching { service.showDialog(dialog) }
                }
            }

            override val enableCollection: Boolean = true
        }
    }

    private val clipboardPage by lazy {
        ClipboardPageUi(context, scope).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = clipboardBeansAdapter
            }
        }
    }

    private val clipEmptyView by lazy {
        TextView(context).apply {
            text = "暂无剪贴板内容\n复制文字后会出现在这里"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(scope.colors.commentTextColor)
            // 默认先显示空提示，有数据再藏；只靠 LoadState 时加载失败/未初始化会整页空白。
            visibility = View.VISIBLE
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
    }

    private val emptyView by lazy {
        TextView(context).apply {
            text = "暂无常用语\n点右上角 + 添加"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(scope.colors.commentTextColor)
            visibility = View.GONE
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
    }

    override fun onCreateView() = ClipboardLayout(context, scope).apply {
        clipboardLayout = this
        // 空状态提示盖在列表上，有数据自动隐藏。
        (collectionPage.root as? ViewGroup)?.let { page ->
            (emptyView.parent as? ViewGroup)?.removeView(emptyView)
            page.addView(emptyView)
        }
        collectionBeansAdapter.addLoadStateListener { states ->
            val done = states.refresh is androidx.paging.LoadState.NotLoading
            // 加载完成且为空才显示；有数据立刻隐藏，加载中不闪空状态。
            emptyView.visibility =
                if (done && collectionBeansAdapter.itemCount == 0) View.VISIBLE else View.GONE
        }
        // 数据条数变化（添加/删除后）也同步空状态，不只靠加载状态。
        collectionBeansAdapter.registerAdapterDataObserver(
            object : androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
                override fun onChanged() = syncEmpty()
                override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = syncEmpty()
                override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = syncEmpty()
                private fun syncEmpty() {
                    if (collectionBeansAdapter.itemCount > 0) {
                        emptyView.visibility = View.GONE
                    }
                }
            },
        )
        (clipboardPage.root as? ViewGroup)?.let { page ->
            (clipEmptyView.parent as? ViewGroup)?.removeView(clipEmptyView)
            page.addView(clipEmptyView)
        }
        clipboardBeansAdapter.addLoadStateListener { states ->
            val done = states.refresh is androidx.paging.LoadState.NotLoading
            val empty = done && clipboardBeansAdapter.itemCount == 0
            clipEmptyView.visibility = if (empty) View.VISIBLE else View.GONE
            // 空剪贴板隐藏「清空」
            if (!phrasesOnly) {
                titleUi.addButton.visibility =
                    if (clipboardBeansAdapter.itemCount == 0) View.INVISIBLE else View.VISIBLE
            }
        }
        clipboardBeansAdapter.registerAdapterDataObserver(
            object : androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
                override fun onChanged() = syncClipEmpty()
                override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = syncClipEmpty()
                override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = syncClipEmpty()
                private fun syncClipEmpty() {
                    if (clipboardBeansAdapter.itemCount > 0) {
                        clipEmptyView.visibility = View.GONE
                    } else {
                        clipEmptyView.visibility = View.VISIBLE
                    }
                    if (!phrasesOnly) {
                        titleUi.addButton.visibility =
                            if (clipboardBeansAdapter.itemCount == 0) View.INVISIBLE else View.VISIBLE
                    }
                }
            },
        )
        clipboardPagesAdapter = object : ClipboardPagesAdapter() {
            override fun getItemCount(): Int = 1
            override fun onCreatePage(position: Int): ClipboardPageUi =
                if (phrasesOnly) collectionPage else clipboardPage
        }
        viewPager.apply {
            adapter = clipboardPagesAdapter
            isUserInputEnabled = false
            registerOnPageChangeCallback(
                object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(position: Int) {
                        currentTab = initialTab
                        titleUi.setTabs(phrasesOnly, currentTab)
                        titleUi.setActionMode(currentTab == 1)
                    }
                },
            )
        }
        titleUi.setTabs(phrasesOnly, currentTab)
        titleUi.setActionMode(currentTab == 1)
        // setActionMode 会把「清空」重置为可见；空剪贴板先藏，数据加载后由监听同步。
        if (!phrasesOnly) titleUi.addButton.visibility = View.INVISIBLE
        titleUi.onTabSelected = { /* 单页无标签可切换 */ }
        titleUi.backButton.setOnClickListener {
            windowManager.attachWindow(KeyboardWindow)
        }
        titleUi.addButton.setOnClickListener {
            if (currentTab == 1) {
                promptAddPhrase()
            } else {
                promptDeleteAll {
                    // 置顶是特意留的，清空只清未置顶（照成熟剪贴板做法）。
                    ClipboardHelper.deleteAll(skipUnpinned = true)
                    Toast.makeText(service, "已清空未置顶的剪贴板", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun promptAddPhrase() {
        val input = android.widget.EditText(context).apply {
            hint = "输入常用语"
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle("添加常用语")
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) {
                    Toast.makeText(service, "常用语不能为空", Toast.LENGTH_SHORT).show()
                } else {
                    CollectionHelper.addNewBean(text)
                    Toast.makeText(service, "已添加常用语", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        runCatching {
            service.showDialog(dialog)
            input.requestFocus()
            dialog.window?.setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
            )
        }.onFailure {
            Toast.makeText(service, "添加框打不开", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchTextSharing(text: String) {
        val target = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(target, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        service.startActivity(chooser)
    }

    private fun promptDeleteAll(action: suspend () -> Unit) {
        val dialog = AlertDialog.Builder(context)
            .setTitle("清空剪贴板")
            .setMessage("只清空未置顶的内容，置顶的会保留。")
            .setPositiveButton(R.string.ok) { _, _ ->
                service.lifecycleScope.launch {
                    action()
                }
            }.setNegativeButton(R.string.cancel, null)
            .create()
        service.showDialog(dialog)
    }

    override fun onAttached() {
        wasAttached = true
        // 剪贴板收集：默认开；隐私输入开着时不强开。
        val privacyOn = service.getSharedPreferences(
            "menu_panel", android.content.Context.MODE_PRIVATE,
        ).getBoolean("privacy_on", false)
        if (!privacyOn && !prefs.clipboardListening.getValue()) {
            prefs.clipboardListening.setValue(true)
        }
        clipboardLayout.viewPager.setCurrentItem(0, false)
        clipboardLayout.titleUi.setTabs(phrasesOnly, currentTab)
        if (phrasesOnly) {
            collectionBeansSubmitJob = service.lifecycleScope.launch {
                collectionBeansPager.flow.collect {
                    collectionBeansAdapter.submitData(it)
                }
            }
        }
        if (!phrasesOnly) {
            // 刚在别的 App 复制完点剪刀进来：主动读当前剪贴板补进历史。
            ClipboardHelper.importCurrentClip()
            clipboardBeansSubmitJob = service.lifecycleScope.launch {
                clipboardBeansPager.flow.collect {
                    clipboardBeansAdapter.submitData(it)
                }
            }
        }
    }

    override fun onDetached() {
        collectionBeansAdapter.dismissPopupMenu()
        clipboardBeansAdapter.dismissPopupMenu()
        collectionBeansSubmitJob?.cancel()
        clipboardBeansSubmitJob?.cancel()
    }

    override fun refreshColors() {
        if (!wasAttached) return
        collectionBeansAdapter.refreshColors()
        clipboardBeansAdapter.refreshColors()
    }

    override fun onCreateBarView(): View = clipboardLayout.titleUi.root
}
