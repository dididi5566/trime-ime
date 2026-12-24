/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceGroup
import com.osfans.trime.R
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.navigateWithAnim

class MainFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()

    override fun onStart() {
        super.onStart()
        viewModel.enableTopOptionsMenu()
    }

    override fun onStop() {
        viewModel.disableTopOptionsMenu()
        super.onStop()
    }

    private fun PreferenceGroup.addDestinationPreference(
        @StringRes title: Int,
        @DrawableRes icon: Int,
        route: NavigationRoute,
        summary: String = "",
    ) {
        // 副标题说明每项干什么，层级一眼看清（右箭头由副标题+点击态表达）
        addPreference(title, summary, icon) {
            findNavController().navigateWithAnim(route)
        }
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addDestinationPreference(
                R.string.schemata,
                R.drawable.ic_round_view_list_24,
                NavigationRoute.SchemaList,
                "选择和启用输入方案 ›",
            )
            addDestinationPreference(
                R.string.user_dictionary,
                R.drawable.ic_baseline_book_24,
                NavigationRoute.UserDict,
                "管理自己加的词 ›",
            )
            addDestinationPreference(
                R.string.profile,
                R.drawable.ic_baseline_snippet_folder_24,
                NavigationRoute.Profile,
                "主题词库等文件 ›",
            )
            // 输入统计：今日/累计直接显示，点开看每日报告（只记字数不记内容）
            val ctx = requireContext()
            addPreference(
                "输入统计",
                "今日 ${"%,d".format(com.osfans.trime.util.InputStats.today(ctx))} 字 · " +
                    "累计 ${"%,d".format(com.osfans.trime.util.InputStats.total(ctx))} 字",
                R.drawable.ic_baseline_numbers_24,
            ) {
                val report = com.osfans.trime.util.InputStats.dailyReport(ctx, 14)
                val body = report.mapIndexed { i, (date, count) ->
                    val label = when (i) { 0 -> "今天"; 1 -> "昨天"; else -> date.substring(5) }
                    "$label　${"%,d".format(count)} 字"
                }.joinToString("\n")
                androidx.appcompat.app.AlertDialog.Builder(ctx)
                    .setTitle("每日报告")
                    .setMessage(body)
                    .setPositiveButton("好", null)
                    .show()
            }
            addCategory("") {
                isIconSpaceReserved = false
                addDestinationPreference(
                    R.string.general,
                    R.drawable.ic_baseline_tune_24,
                    NavigationRoute.General,
                    "语言通知等通用选项 ›",
                )
                addDestinationPreference(
                    R.string.virtual_keyboard,
                    R.drawable.ic_baseline_keyboard_24,
                    NavigationRoute.VirtualKeyboard,
                    "按键音效振动 ›",
                )
                addDestinationPreference(
                    R.string.candidates_window,
                    R.drawable.ic_baseline_text_fields_24,
                    NavigationRoute.CandidatesWindow,
                    "候选字大小和排列 ›",
                )
                addDestinationPreference(
                    R.string.theme,
                    R.drawable.ic_baseline_color_lens_24,
                    NavigationRoute.Theme,
                    "皮肤配色字体 ›",
                )
                addDestinationPreference(
                    R.string.clipboard,
                    R.drawable.ic_clipboard_24,
                    NavigationRoute.Clipboard,
                    "剪贴板历史 ›" // 纯剪贴板，与常用语分离,
                )
                addDestinationPreference(
                    R.string.advanced,
                    R.drawable.ic_baseline_more_horiz_24,
                    NavigationRoute.Advanced,
                    "部署同步等高级选项 ›",
                )
            }
        }
    }
}
