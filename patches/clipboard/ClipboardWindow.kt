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

    // 只要常用语：不再加载剪贴板数据（收集也已停，见 ClipboardHelper）。
    private val collectionBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { CollectionHelper.allBeans() }
    }
    private var collectionBeansSubmitJob: Job? = null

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
        // 只要常用语，不要剪贴板：只有一页。
        clipboardPagesAdapter = object : ClipboardPagesAdapter() {
            override fun getItemCount(): Int = 1
            override fun onCreatePage(position: Int): ClipboardPageUi = collectionPage
        }
        viewPager.apply {
            adapter = clipboardPagesAdapter
            isUserInputEnabled = false
        }
        titleUi.backButton.setOnClickListener {
            windowManager.attachWindow(KeyboardWindow)
        }
        titleUi.addButton.setOnClickListener { promptAddPhrase() }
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
            .setTitle(R.string.delete_all)
            .setMessage(R.string.ask_to_delete_all)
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
        clipboardLayout.viewPager.setCurrentItem(0, false)
        collectionBeansSubmitJob = service.lifecycleScope.launch {
            collectionBeansPager.flow.collect {
                collectionBeansAdapter.submitData(it)
            }
        }
    }

    override fun onDetached() {
        collectionBeansAdapter.dismissPopupMenu()
        collectionBeansSubmitJob?.cancel()
    }

    override fun refreshColors() {
        if (!wasAttached) return
        collectionBeansAdapter.refreshColors()
    }

    override fun onCreateBarView(): View = clipboardLayout.titleUi.root
}
