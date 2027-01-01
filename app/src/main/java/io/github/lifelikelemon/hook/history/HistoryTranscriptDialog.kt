/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is an opensource software: you can redistribute it
 * and/or modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.lifelikelemon.hook.history

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import io.github.qauxv.bridge.AppRuntimeHelper
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.Toasts
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** No reader or chat file is created by the backfill task. */
internal class HistoryTranscriptDialog(
    private val activity: Activity,
    private val ctx: Context,
    private val group: HistorySource.Group,
    private val account: String,
    private var start: Long,
    private var end: Long,
    private val fixed: Boolean
) {
    private val handler = Handler(Looper.getMainLooper())
    private val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    private var options: AlertDialog? = null
    private var viewer: AlertDialog? = null
    private var busy: AlertDialog? = null
    private var picker: android.app.Dialog? = null
    @Volatile private var token = 0
    private var saveReport = false
    private var ticket = 0
    private var timeout: Runnable? = null

    private fun sameUser() = runCatching { AppRuntimeHelper.getAccount() == account }.getOrDefault(false)
    private fun dp(n: Int) = (ctx.resources.displayMetrics.density * n).toInt()
    private fun label(seconds: Long) = date.format(Date(seconds * 1000))
    private fun note(s: String) = TextView(ctx).apply {
        val colors = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        try {
            colors.getColorStateList(0)?.let { setTextColor(it) }
        } finally {
            colors.recycle()
        }
        textSize = 13f
        text = s
        setPadding(0, dp(4), 0, dp(10))
    }

    fun close() {
        cancel()
        picker?.dismiss()
        viewer?.dismiss()
        options?.dismiss()
    }

    private fun cancel() {
        token++
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
        busy?.dismiss()
        busy = null
    }

    private fun choose(seconds: Long, last: Boolean, apply: (Long) -> Unit) {
        val c = Calendar.getInstance().apply { timeInMillis = seconds * 1000 }
        picker = DatePickerDialog(activity, { _, year, month, day ->
            picker = TimePickerDialog(activity, { _, hour, minute ->
                c.set(year, month, day, hour, minute, if (last) 59 else 0)
                apply(c.timeInMillis / 1000)
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).also { it.show() }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).also { it.show() }
    }

    fun show() {
        val numbers = CheckBox(ctx).apply { text = "显示成员 QQ 号" }
        val replies = CheckBox(ctx).apply { text = "保留回复关系"; isChecked = true }
        val report = CheckBox(ctx).apply { text = "同时保存导出统计报告" }
        val tips = CheckBox(ctx).apply { text = "包含系统提示" }
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(TextView(ctx).apply { text = group.name; textSize = 16f })
            if (fixed) {
                addView(note("本次补齐范围\n" + label(start) + " 至 " + label(end)))
            } else {
                addView(note("点击下方时间调整导出范围，仅查询本地记录。"))
                addView(Button(ctx).apply {
                    text = "开始  " + label(start)
                    setOnClickListener { choose(start, false) { start = it; text = "开始  " + label(it) } }
                }, MATCH_PARENT, WRAP_CONTENT)
                addView(Button(ctx).apply {
                    text = "结束  " + label(end)
                    setOnClickListener { choose(end, true) { end = it; text = "结束  " + label(it) } }
                }, MATCH_PARENT, WRAP_CONTENT)
            }
            addView(numbers)
            addView(note("优先使用群昵称，其次使用 QQ 昵称。昵称及正文中的号码原样保留。"))
            addView(replies)
            addView(note("关联范围内的原始消息，显示编号及发送人。"))
            addView(tips)
            addView(note("包含系统及撤回提示，不导出撤回内容。"))
            addView(report)
            addView(note("长消息仅提取本地正文或预览，图片、语音、视频及文件仅保留类型标记。\n文件保存至 Download/QAuxiliary。未勾选时仅在结果页显示统计。"))
        }
        options = AlertDialog.Builder(ctx).setTitle(if (fixed) "导出本次补齐范围" else "自定义查看与导出")
            .setView(ScrollView(ctx).apply { addView(form) })
            .setPositiveButton("导出 TXT", null)
            .setNeutralButton("查看消息", null)
            .setNegativeButton("取消", null).show().also { dialog ->
                fun load(save: Boolean) {
                    saveReport = report.isChecked
                    val until = minOf(end, System.currentTimeMillis() / 1000)
                    if (start > until) return Toasts.error(activity, "开始时间不能晚于结束时间或现在")
                    read(HistoryTranscript(group.number, start, until, numbers.isChecked, replies.isChecked, tips.isChecked), save)
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { load(true) }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { load(false) }
            }
    }

    fun preview() = read(HistoryTranscript(group.number, start, end, false, true, false), false)

    private fun progress(text: String) {
        cancel()
        busy = AlertDialog.Builder(ctx).setTitle(text).setMessage("请稍候…")
            .setNegativeButton("取消") { _, _ -> cancel() }.setOnCancelListener { cancel() }
            .show().also { it.setCanceledOnTouchOutside(false) }
    }

    private fun valid(id: Int): Boolean {
        if (id != token) return false
        if (activity.isDestroyed || activity.isFinishing || !sameUser()) {
            close()
            return false
        }
        return true
    }

    private fun fail(id: Int, message: String) {
        if (!valid(id)) return
        cancel()
        Toasts.error(activity, message)
    }

    private fun read(data: HistoryTranscript, save: Boolean) {
        if (!sameUser()) return Toasts.error(activity, "登录账号已变化，请重新选群")
        val source = runCatching { HistorySource(group.number) }.getOrNull()
            ?: return Toasts.error(activity, "当前 QQ 无法读取本地记录")
        progress("读取本地记录")
        next(token, source, data, save)
    }

    private fun next(id: Int, source: HistorySource, data: HistoryTranscript, save: Boolean) {
        if (!valid(id)) return
        val request = ++ticket
        timeout = Runnable { fail(id, "读取超时，请缩短时间范围后重试") }.also { handler.postDelayed(it, 30000) }
        runCatching {
            source.queryLocal(data.cursor, HistorySource.INDEX_SIZE) { code, _, list ->
                handler.post callback@{
                    if (!valid(id) || request != ticket) return@callback
                    ticket++
                    timeout?.let { handler.removeCallbacks(it) }
                    timeout = null
                    if (code != 0 || list == null) return@callback fail(id, "QQ 未能读取本地消息，已停止")
                    SyncUtils.async {
                        val result = runCatching {
                            data.append(list)
                            if (data.done) data.render() else null
                        }
                        handler.post done@{
                            if (!valid(id)) return@done
                            val page = result.getOrElse {
                                val message = if (it is HistoryTranscript.Limit) "记录数量过多，请缩短时间范围"
                                    else "本地记录读取不完整，任务已停止"
                                return@done fail(id, message)
                            }
                            if (page == null) {
                                busy?.setMessage("已读取 " + data.count() + " 条消息")
                                next(id, source, data, save)
                            } else if (!save && page.lines.isEmpty()) {
                                fail(id, "所选时段内无可显示的消息")
                            } else {
                                cancel()
                                if (save) export(page, false) else display(page)
                            }
                        }
                    }
                }
            }
        }.onFailure { fail(id, "此版本 QQ 不支持读取本地消息") }
    }

    private fun display(page: HistoryTranscript.Result) {
        val list = ListView(ctx).apply {
            dividerHeight = dp(1)
            adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_list_item_1, page.lines) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val cell = convertView as? LinearLayout ?: LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = android.widget.AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                        setPadding(dp(6), dp(10), dp(6), dp(10))
                        addView(note("").apply { setPadding(0, 0, 0, dp(4)) })
                        addView(TextView(ctx).apply { textSize = 16f; setLineSpacing(dp(2).toFloat(), 1f) })
                    }
                    val line = page.lines[position]
                    (cell.getChildAt(0) as TextView).text = line.substringBefore('\n')
                    (cell.getChildAt(1) as TextView).text = line.substringAfter('\n')
                    return cell
                }
            }
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), 0)
            addView(note(group.name + "\n" + page.range + "\n按时间升序排列，仅导出当前列表。"))
            addView(list, MATCH_PARENT, dp(350))
        }
        viewer = AlertDialog.Builder(ctx).setTitle("本地消息 · " + page.lines.size + " 条")
            .setView(content).setNegativeButton("返回", null).setPositiveButton("导出 TXT", null)
            .setNeutralButton("跳至末尾", null).show().also { dialog ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { export(page, true) }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { list.setSelection(page.lines.lastIndex) }
                dialog.setOnDismissListener { viewer = null }
            }
    }

    private fun export(page: HistoryTranscript.Result, preview: Boolean) {
        if (!sameUser()) return Toasts.error(activity, "登录账号已变化，请重新选群")
        if (preview && viewer?.isShowing != true) return
        progress("正在保存聊天记录")
        val id = token
        val resolver = activity.applicationContext.contentResolver
        SyncUtils.async {
            val result = runCatching { HistoryReport.export(resolver, page, fixed, preview, saveReport) { id == token && sameUser() } }.getOrNull()
            handler.post {
                if (!valid(id)) return@post
                cancel()
                val path = result?.chatPath
                if (path != null) {
                    viewer?.dismiss()
                    options?.dismiss()
                }
                val title = when {
                    path != null -> "已导出 " + page.lines.size + " 条消息"
                    page.lines.isEmpty() -> "无可导出记录"
                    else -> "导出失败"
                }
                val details = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(22), dp(12), dp(22), 0)
                    addView(TextView(ctx).apply {
                        textSize = 15f
                        setLineSpacing(dp(4).toFloat(), 1f)
                        text = group.name + "\n" + page.range + "\n\n" + page.summary
                    })
                    addView(note(buildString {
                        if (path != null) appendLine("聊天记录已保存至 " + path)
                        else if (page.lines.isEmpty()) appendLine("当前时段及筛选条件下无消息，未生成聊天文件。")
                        else appendLine("未保存聊天记录，请检查存储空间及下载目录。")
                        if (saveReport) {
                            if (result?.reportPath == null) append("统计报告保存失败")
                            else append("统计报告已保存至 " + result.reportPath)
                        }
                    }).apply { setPadding(0, dp(12), 0, dp(8)) })
                }
                AlertDialog.Builder(ctx).setTitle(title)
                    .setView(ScrollView(ctx).apply { addView(details) })
                    .setPositiveButton("确定", null).show()
            }
        }
    }
}
