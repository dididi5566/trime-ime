package com.osfans.trime.util

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 输入统计（参考主流输入法「我的-输入统计」）：上屏字符计数，语音上屏同样计。
 * 本地持久保存：累计总数 + 每天一条（day_yyyy-MM-dd），可累计多年不丢；
 * 只存数字不存内容。粘贴/恢复删除不计（不是打出来的）。
 */
object InputStats {
    private fun sp(ctx: Context) =
        ctx.getSharedPreferences("input_stats", Context.MODE_PRIVATE)

    private fun dayKey(cal: Calendar = Calendar.getInstance()): String =
        "day_" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)

    /** 上屏计数：按字符数（𲰼 这类生僻字算 1 个）。 */
    fun record(ctx: Context, text: String) {
        if (text.isBlank()) return // 空格/换行不算输入字数
        val n = text.codePointCount(0, text.length)
        if (n <= 0) return
        val prefs = sp(ctx)
        val key = dayKey()
        prefs.edit()
            .putLong("total", prefs.getLong("total", 0L) + n)
            .putLong(key, prefs.getLong(key, 0L) + n)
            .apply {
                if (!prefs.contains("first_day")) {
                    putString(
                        "first_day",
                        SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .format(Calendar.getInstance().time),
                    )
                }
            }
            .apply()
    }

    fun today(ctx: Context): Long = sp(ctx).getLong(dayKey(), 0L)

    fun total(ctx: Context): Long = sp(ctx).getLong("total", 0L)

    fun firstDay(ctx: Context): String? = sp(ctx).getString("first_day", null)

    /** 每日报告：最近 days 天（含今天），新到旧，每条 日期 to 字数。 */
    fun dailyReport(ctx: Context, days: Int = 14): List<Pair<String, Long>> {
        val prefs = sp(ctx)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        return (0 until days).map {
            val label = fmt.format(cal.time)
            val count = prefs.getLong("day_$label", 0L)
            cal.add(Calendar.DAY_OF_YEAR, -1)
            label to count
        }
    }
}
