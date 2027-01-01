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
import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import io.github.qauxv.bridge.AppRuntimeHelper
import io.github.qauxv.config.ConfigManager
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.Toasts
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Transient, foreground only. The picker and QQ services are loaded on explicit user actions. */
internal class HistoryDialog(private val activity: Activity, private val ctx: Context) : HistoryRun.Observer {

    private val scroll = ScrollView(ctx)
    private val actions = column().apply { visibility = View.GONE }
    private var reader: HistoryTranscriptDialog? = null
    private val form = column()
    private val panel = column()
    private val group = Button(ctx).apply { text = "选择群聊" }
    private val proceed = Button(ctx).apply {
        text = "继续补齐"
        visibility = View.GONE
        setOnClickListener { start(false) }
    }
    private val target = Button(ctx).apply { text = "最近 12 小时" }
    private val settingsKey = "group_history_paging_options"
    private val defaults = runCatching {
        val raw = ConfigManager.getDefaultConfig().getString(settingsKey, null)
        raw?.split(",")?.map { it.toInt() }?.takeIf {
            it.size == 3 && it[0] in 1..3600 && it[1] in it[0]..3600 && it[2] in 1..1440
        }
    }.getOrNull() ?: listOf(2, 4, 10)
    private val minWait = number(defaults[0])
    private val maxWait = number(defaults[1])
    private val limit = number(defaults[2])
    private val stats = TextView(ctx).apply { textSize = 15f; setLineSpacing(dp(3).toFloat(), 1f) }
    private val guide = note("")
    private val date = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
    private lateinit var dialog: AlertDialog
    private var selected: HistorySource.Group? = null
    private var account: String? = null
    private var duration = 12 * 3600L
    private var customTime: Long? = null
    private var run: HistoryRun? = null
    private var taskGroup: String? = null

    private fun clearResult() {
        reader?.close()
        reader = null
        taskGroup = null
        run = null
        proceed.visibility = View.GONE
        actions.visibility = View.GONE
        stats.text = ""
        guide.text = ""
    }
    private var warning: AlertDialog? = null
    private val primary get() = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
    private val pause get() = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
    private val close get() = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)

    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private fun number(value: Int) = EditText(ctx).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine()
        setText(value.toString())
        setSelectAllOnFocus(true)
    }

    private fun note(text: String) = TextView(ctx).apply {
        val attrs = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        try {
            attrs.getColorStateList(0)?.let { setTextColor(it) }
        } finally {
            attrs.recycle()
        }
        textSize = 13f
        setPadding(0, 0, 0, dp(8))
        this.text = text
    }

    private fun LinearLayout.action(title: String, hint: String, click: () -> Unit) {
        addView(Button(ctx).apply {
            text = title
            setOnClickListener { click() }
        }, MATCH_PARENT, WRAP_CONTENT)
        addView(note(hint))
    }

    private fun LinearLayout.field(title: String, view: View, hint: String) {
        addView(TextView(ctx).apply { textSize = 16f; text = title; setPadding(0, dp(6), 0, dp(2)) })
        addView(view, MATCH_PARENT, WRAP_CONTENT)
        addView(note(hint))
    }

    fun show(initialGroup: String? = null) {
        if (initialGroup != null) {
            val current = AppRuntimeHelper.getAccount()
            if (current.isNullOrBlank() || current == "0") return Toasts.error(activity, "请先登录 QQ")
            val chosen = runCatching {
                HistorySource.cachedGroups().firstOrNull { it.number == initialGroup }
            }.getOrNull()
            if (chosen == null || current != AppRuntimeHelper.getAccount()) {
                return Toasts.error(activity, "无法确认当前群聊，请重新打开查找聊天记录")
            }
            // Keep the regular 12-hour default. Only Start calculates the time range and starts loading.
            selected = chosen
            account = current
            group.text = chosen.toString()
        }
        group.setOnClickListener { pickGroup() }
        target.setOnClickListener { pickTime() }
        form.addView(group, MATCH_PARENT, WRAP_CONTENT)
        val rangeHint = if (initialGroup == null) {
            "按向上翻阅聊天记录的方式，向服务器请求所选时段内缺失的群消息。"
        } else {
            "向服务器请求待机期间缺失的群消息，补齐后可重新查找。"
        }
        form.field("补齐范围", target, rangeHint)
        form.action("检查本地完整性", "检查所选时段内的消息缺口，不加载历史消息。") { start(true) }
        form.action("自定义查看与导出", "仅查询本地记录，可另选时间范围并手动导出 TXT。") {
            transcript(false, false)
        }
        val search = "io.github.lifelikelemon.hook.history.search.BetterChatHistory"
        if (FunctionEntryRouter.queryAnnotatedUiItemAgentEntries().any { it.itemAgentProviderUniqueIdentifier == search }) {
            form.addView(note("快捷查找被@和被回复记录可在「聊天和消息」中开启更好的「查找聊天记录」"))
        }
        form.addView(CheckBox(ctx).apply {
            text = "在首页加号菜单中显示群消息补齐"
            isChecked = GroupHistory.isEnabled
            setOnCheckedChangeListener { _, enabled -> GroupHistory.setShortcut(activity, enabled) }
        })
        val settings = column().apply { visibility = View.GONE }
        form.addView(Button(ctx).apply {
            text = "高级设置"
            setOnClickListener {
                settings.visibility = if (settings.visibility == View.GONE) View.VISIBLE else View.GONE
                text = if (settings.visibility == View.VISIBLE) "收起设置" else "高级设置"
                if (settings.visibility == View.VISIBLE) settings.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }, MATCH_PARENT, WRAP_CONTENT)
        form.addView(settings)
        val range = LinearLayout(ctx).apply {
            minWait.contentDescription = "最短间隔（秒）"
            maxWait.contentDescription = "最长间隔（秒）"
            addView(minWait, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(ctx).apply { text = " 至 " })
            addView(maxWait, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        settings.field("翻页间隔（秒）", range, "为降低频繁请求触发 QQ 风控的风险，在指定范围内随机等待。本地读取不受影响。")
        limit.contentDescription = "耗时二次确认（分钟）"
        settings.field("耗时二次确认（分钟）", limit, "预计剩余耗时超过设定值时暂停补齐，确认后继续。每次任务仅确认一次。")
        settings.addView(Button(ctx).apply {
            text = "保存设置"
            setOnClickListener {
                if (saveSettings() != null) Toasts.info(activity, "设置已保存")
            }
        }, MATCH_PARENT, WRAP_CONTENT)
        form.addView(note("息屏或切至后台时暂停，关闭窗口后停止。可在「最近报告」中手动导出诊断报告。"))
        actions.addView(Button(ctx).apply {
            text = "查看本次消息"
            setOnClickListener { transcript(true, true) }
        }, MATCH_PARENT, WRAP_CONTENT)
        actions.addView(Button(ctx).apply {
            text = "导出本次补齐范围"
            setOnClickListener { transcript(true, false) }
        }, MATCH_PARENT, WRAP_CONTENT)
        actions.addView(note("按本次补齐的起止时间导出，包含原有消息。"))
        actions.action("自定义查看与导出", "可调整起止时间，仅查询本地记录。") {
            transcript(false, false)
        }
        panel.setPadding(dp(22), dp(12), dp(22), 0)
        panel.addView(form)
        panel.addView(stats)
        panel.addView(actions)
        panel.addView(guide)
        panel.addView(proceed, MATCH_PARENT, WRAP_CONTENT)
        guide.visibility = View.GONE
        stats.visibility = View.GONE
        dialog = AlertDialog.Builder(ctx).setTitle("群消息补齐")
            .setView(scroll.apply { addView(panel) })
            .setPositiveButton("开始补齐", null)
            .setNeutralButton("最近报告", null)
            .setNegativeButton("关闭", null)
            .create()
        // QQ's home Activity and the module settings may use different AndroidX class loaders.
        val observer = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(host: Activity) {
                if (host !== activity) return
                run?.pause()
                reader?.close()
                reader = null
            }

            override fun onActivityDestroyed(host: Activity) {
                if (host === activity) dialog.dismiss()
            }

            override fun onActivityStarted(host: Activity) = Unit
            override fun onActivityStopped(host: Activity) = Unit
            override fun onActivityResumed(host: Activity) = Unit
            override fun onActivityCreated(host: Activity, state: Bundle?) = Unit
            override fun onActivitySaveInstanceState(host: Activity, state: Bundle) = Unit
        }
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            activity.application.unregisterActivityLifecycleCallbacks(observer)
            reader?.close()
            warning?.dismiss()
            run?.stop()
            run = null
        }
        dialog.show()
        activity.application.registerActivityLifecycleCallbacks(observer)
        primary.setOnClickListener {
            when {
                run == null -> start()
                run?.finished == true -> {
                    clearResult()
                    scroll.scrollTo(0, 0)
                    form.visibility = View.VISIBLE
                    stats.visibility = View.GONE
                    guide.visibility = View.GONE
                    pause.text = "最近报告"
                    primary.text = "开始补齐"
                }
                else -> run?.stop()
            }
        }
        pause.setOnClickListener {
            val task = run
            when {
                task == null || task.finished -> showReport()
                task.paused -> task.resume()
                else -> task.pause()
            }
        }
    }

    private fun transcript(fixed: Boolean, preview: Boolean) {
        val chosen = selected ?: return Toasts.error(activity, "请先选择群聊")
        val user = account ?: return
        if (user != AppRuntimeHelper.getAccount()) return Toasts.error(activity, "登录账号已变化，请重新选群")
        if ((fixed || run != null) && (run?.finished != true || taskGroup != chosen.number)) {
            return Toasts.error(activity, "补齐任务已变更，请重新选择导出范围")
        }
        val range = run?.scan
        val end = range?.end ?: (System.currentTimeMillis() / 1000)
        val start = range?.start ?: customTime ?: (end - duration)
        reader?.close()
        reader = HistoryTranscriptDialog(activity, ctx, chosen, user, start, end, fixed).also {
            if (preview) it.preview() else it.show()
        }
    }

    private fun showReport() {
        val current = AppRuntimeHelper.getAccount()
        if (current.isNullOrBlank() || current == "0") return Toasts.error(activity, "请先登录 QQ")
        val report = try {
            ConfigManager.getExFriendCfg()?.getString(HistoryRun.REPORT)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
        if (report.isNullOrEmpty()) return Toasts.error(activity, "当前账号暂无补齐报告")
        val details = TextView(ctx).apply {
            textSize = 14f
            setTextIsSelectable(true)
            text = report
        }
        val content = column().apply {
            setPadding(dp(22), dp(12), dp(22), 0)
            addView(note("仅保留当前账号最近一次检查或补齐报告。清除记录不影响已保存的文件。"))
            addView(details)
        }
        if (current != AppRuntimeHelper.getAccount()) return
        AlertDialog.Builder(ctx).setTitle("补齐报告")
            .setView(ScrollView(ctx).apply { addView(content) })
            .setNegativeButton("关闭", null)
            .setPositiveButton("导出到下载") { _, _ ->
                if (current == AppRuntimeHelper.getAccount()) exportReport(report, current)
            }
            .setNeutralButton("清除记录") { _, _ ->
                runCatching {
                    if (current == AppRuntimeHelper.getAccount()) {
                        ConfigManager.getExFriendCfg()?.remove(HistoryRun.REPORT)?.apply()
                    }
                }.onFailure { Toasts.error(activity, "清除失败") }
            }.show()
    }

    private fun exportReport(report: String, owner: String) {
        val resolver = activity.applicationContext.contentResolver
        SyncUtils.async {
            val path = runCatching {
                HistoryReport.save(resolver, report) { owner == AppRuntimeHelper.getAccount() }
            }.getOrNull()
            SyncUtils.post {
                if (!activity.isDestroyed && dialog.isShowing && owner == AppRuntimeHelper.getAccount()) {
                    val result = if (path != null) "报告已保存到 $path" else "导出失败，可从最近报告重试"
                    if (path == null) Toasts.error(activity, result) else Toasts.info(activity, result)
                }
            }
        }
    }

    private fun pickGroup() {
        val groups = try {
            val current = AppRuntimeHelper.getAccount()
            if (current.isNullOrBlank() || current == "0") return Toasts.error(activity, "请先登录 QQ")
            val local = HistorySource.cachedGroups()
            if (account != current) {
                clearResult()
                selected = null
                group.text = "选择群聊"
            }
            account = current
            local
        } catch (_: Exception) {
            return Toasts.error(activity, "无法读取本地群列表")
        } catch (_: LinkageError) {
            return Toasts.error(activity, "群列表接口不兼容")
        }
        if (groups.isEmpty()) return Toasts.error(activity, "本地群列表为空，请稍后再试")
        val input = EditText(ctx).apply { hint = "搜索群名或群号"; setSingleLine() }
        val adapter = ArrayAdapter<HistorySource.Group>(ctx, android.R.layout.simple_list_item_1, ArrayList(groups))
        val list = ListView(ctx).apply { this.adapter = adapter }
        val content = column().apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, MATCH_PARENT, WRAP_CONTENT)
            addView(list, MATCH_PARENT, dp(310))
        }
        val picker = AlertDialog.Builder(ctx).setTitle("选择群聊").setView(content)
            .setNegativeButton("取消", null).create()
        input.doAfterTextChanged { editable ->
            val query = editable.toString().trim()
            adapter.setNotifyOnChange(false)
            adapter.clear()
            adapter.addAll(groups.filter { it.number.contains(query) || it.name.contains(query, true) })
            adapter.notifyDataSetChanged()
        }
        list.setOnItemClickListener { _, _, position, _ ->
            clearResult()
            selected = adapter.getItem(position)
            group.text = selected.toString()
            picker.dismiss()
        }
        picker.show()
    }

    private fun pickTime() {
        val choices = arrayOf("最近 30 分钟", "最近 1 小时", "最近 6 小时", "最近 12 小时", "最近 24 小时", "指定日期和时间")
        AlertDialog.Builder(ctx).setTitle("补齐范围").setItems(choices) { _, index ->
            if (index < choices.lastIndex) {
                duration = longArrayOf(30, 60, 360, 720, 1440)[index] * 60
                customTime = null
                target.text = choices[index]
            } else {
                val cal = Calendar.getInstance()
                cal.timeInMillis = customTime?.times(1000) ?: (System.currentTimeMillis() - duration * 1000)
                DatePickerDialog(activity, { _, year, month, day ->
                    TimePickerDialog(activity, { _, h, m ->
                        cal.set(year, month, day, h, m, 0)
                        customTime = cal.timeInMillis / 1000
                        target.text = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(cal.time)
                    }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
            }
        }.show()
    }

    private fun saveSettings(): Triple<Int, Int, Int>? {
        val minimum = minWait.text.toString().toIntOrNull() ?: 0
        val maximum = maxWait.text.toString().toIntOrNull() ?: 0
        val threshold = limit.text.toString().toIntOrNull() ?: 0
        if (minimum !in 1..3600 || maximum !in minimum..3600) {
            Toasts.error(activity, "间隔为 1 至 3600 秒，最短值不能大于最长值")
            return null
        }
        if (threshold !in 1..1440) {
            Toasts.error(activity, "二次确认时间为 1 至 1440 分钟")
            return null
        }
        val value = "$minimum,$maximum,$threshold"
        val saved = runCatching {
            val config = ConfigManager.getDefaultConfig()
            if (config.getString(settingsKey, null) != value) config.putString(settingsKey, value).apply()
            config.getString(settingsKey, null) == value
        }.getOrDefault(false)
        if (!saved) {
            Toasts.error(activity, "无法保存设置")
            return null
        }
        return Triple(minimum, maximum, threshold)
    }

    private fun start(checkOnly: Boolean = false) {
        val chosen = selected ?: return Toasts.error(activity, "请先选择群聊")
        val end = System.currentTimeMillis() / 1000
        val start = customTime ?: (end - duration)
        if (start >= end) return Toasts.error(activity, "请选择早于现在的时间")
        val (minimum, maximum, threshold) = saveSettings() ?: return
        val task = try {
            val user = AppRuntimeHelper.getAccount()
            if (user == null || user != account) return Toasts.error(activity, "账号已变化，请重新选群")
            HistoryRun(HistorySource(chosen.number), user, start, end, minimum, maximum, threshold, this)
        } catch (_: Exception) {
            return Toasts.error(activity, "QQ 消息服务不可用")
        } catch (_: LinkageError) {
            return Toasts.error(activity, "消息接口不兼容")
        }
        task.checkOnly = checkOnly
        proceed.visibility = View.GONE
        guide.visibility = View.GONE
        scroll.scrollTo(0, 0)
        reader?.close()
        reader = null
        taskGroup = chosen.number
        run = task
        form.visibility = View.GONE
        stats.visibility = View.VISIBLE
        primary.text = "停止"
        pause.visibility = View.VISIBLE
        close.visibility = View.GONE
        task.start()
    }

    override fun changed(message: String) {
        val task = run ?: return
        val scan = task.scan
        stats.text = buildString {
            appendLine(selected?.name)
            appendLine("选择范围  " + date.format(Date(scan.start * 1000)) + " 至 " + date.format(Date(scan.end * 1000)))
            appendLine()
            scan.oldest?.let { appendLine("最早记录  " + date.format(Date(it.seconds * 1000))) }
            appendLine()
            if (task.finished) {
                appendLine(task.overview)
            } else {
                appendLine("已读取 ${scan.ids.size} 条消息")
                appendLine("本地已有 ${scan.localCount} 条")
                appendLine()
                appendLine(message)
            }
        }
        pause.text = if (task.paused) "继续" else "暂停"
        if (task.finished) {
            if (task.checkOnly && task.inspection != null) proceed.visibility = View.VISIBLE
            actions.visibility = if (!task.checkOnly && scan.pages > 0) View.VISIBLE else View.GONE
            guide.text = if (task.checkOnly) "本次仅检查本地记录，可继续补齐缺失消息。"
                else "查看与导出包含所选时段内的全部本地消息，默认过滤系统及撤回提示。"
            guide.visibility = View.VISIBLE
            pause.text = "查看报告"
            close.visibility = View.VISIBLE
            primary.text = "返回"
        }
    }

    override fun warn(minutes: Long) {
        warning = AlertDialog.Builder(ctx).setTitle("耗时二次确认")
            .setMessage("预计还需约 ${minutes} 分钟，已超过设定时间。是否继续补齐？本次任务不再询问。")
            .setPositiveButton("继续补齐") { _, _ -> run?.resume() }
            .setNegativeButton("保持暂停", null).show()
    }
}
