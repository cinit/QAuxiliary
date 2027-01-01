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

package io.github.lifelikelemon.hook.history.search

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import com.tencent.qqnt.kernel.nativeinterface.QueriedMsgInfo
import io.github.qauxv.bridge.AppRuntimeHelper
import io.github.qauxv.bridge.ntapi.RelationNTUinAndUidApi
import io.github.qauxv.util.LicenseStatus
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.Toasts

/** Feed original QQ summary objects to the member-history page without replacing its row clicks. */
internal class SearchResults(
    private val host: Any,
    private val root: ViewGroup,
    private val peer: String?,
    private val replies: Boolean
) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnWindowFocusChangeListener {
    companion object {
        private val bindings = HistoryBindings.current
        private val constructor = bindings.source.getDeclaredConstructor().apply { isAccessible = true }
        private val convert = bindings.convert
        private val first = bindings.first
        private val more = bindings.more
        private val title = bindings.title
        private val reset = bindings.reset
        private val cursor = bindings.cursor

        fun checkBindings() {
            check(first.returnType == Void.TYPE && more.returnType == Void.TYPE)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val account = AppRuntimeHelper.getAccount()
    private val mapper = constructor.newInstance()
    private val status = TextView(root.context)
    private val batch = ArrayList<QueriedMsgInfo>()
    private var query: LocalHistoryQuery? = null
    private var waiting = false
    private var loading = false
    private var closed = false
    private var initial = true
    private var pages = 0
    private var ticket = 0
    private var total = 0
    private val timeout = Runnable { fail("本地检索超时") }

    fun attach() {
        root.addOnAttachStateChangeListener(this)
        val bar = title.get(host) as? View
        val column = bar?.parent as? LinearLayout
        if (bar == null || column == null) {
            closed = true
            Toasts.error(root.context, "当前 QQ 版本的聊天记录布局不兼容")
            return
        }
        bar.visibility = View.GONE
        val pad = (8 * root.resources.displayMetrics.density).toInt()
        status.apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
        }
        column.addView(status, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus && !closed) valid()
    }

    override fun onViewAttachedToWindow(v: View) {
        v.viewTreeObserver.addOnWindowFocusChangeListener(this)
        if (valid() && waiting) watch()
    }

    override fun onViewDetachedFromWindow(v: View) {
        closed = true
        ticket++
        main.removeCallbacksAndMessages(null)
        unwatch()
        if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnWindowFocusChangeListener(this)
        root.removeOnAttachStateChangeListener(this)
    }

    private fun valid(): Boolean {
        if (closed) return false
        if (BetterChatHistory.isEnabled && !LicenseStatus.sDisableCommonHooks &&
            account != null && account == AppRuntimeHelper.getAccount()) return true
        // Keep the existing tab position, but never start a native unfiltered query on a disabled page.
        closed = true
        ticket++
        main.removeCallbacksAndMessages(null)
        unwatch()
        batch.clear()
        query = null
        val column = status.parent as? LinearLayout ?: return false
        for (i in 0 until column.childCount) column.getChildAt(i).visibility = View.GONE
        status.setOnClickListener(null)
        status.text = "功能已关闭或账号已变化，请重新打开查找聊天记录"
        status.visibility = View.VISIBLE
        return false
    }

    private fun visible(): Boolean {
        val bounds = Rect()
        return root.hasWindowFocus() && root.isShown && root.getGlobalVisibleRect(bounds) &&
            bounds.width() * 2 > root.width
    }

    private fun watch() {
        unwatch()
        root.viewTreeObserver.addOnPreDrawListener(this)
        root.invalidate()
    }

    private fun unwatch() {
        val observer = root.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
    }

    override fun onPreDraw(): Boolean {
        if (waiting && valid() && visible()) {
            waiting = false
            unwatch()
            main.post { next() }
        }
        return true
    }

    fun request(older: Boolean) {
        main.post {
            if (!valid() || loading || query?.end == true || (!older && total > 0)) return@post
            loading = true
            pages = 0
            batch.clear()
            next()
        }
    }

    private fun next() {
        if (!valid()) return
        if (!visible()) {
            waiting = true
            if (root.isAttachedToWindow) watch()
            return
        }
        status.visibility = View.VISIBLE
        status.text = "正在查找本地记录…"
        status.setOnClickListener(null)
        status.isClickable = false
        val id = ++ticket
        main.postDelayed(timeout, 15000)
        runCatching {
            val local = query ?: LocalHistoryQuery(requireNotNull(peer), requireNotNull(account).toLong(),
                runCatching { RelationNTUinAndUidApi.getUidFromUin(account) }.getOrNull(), replies
            ).also { query = it }
            local.request { code, _, records ->
                main.post response@{
                    if (id != ticket || !valid()) return@response
                    main.removeCallbacks(timeout)
                    val work = ++ticket
                    if (code != 0 || records == null) {
                        fail("无法读取本地记录")
                        return@response
                    }
                    SyncUtils.async {
                        val result = runCatching { local.accept(records) }
                        main.post render@{
                            if (work != ticket || !valid()) return@render
                            val rows = result.getOrNull() ?: return@render fail("消息结构或会话不匹配")
                            batch.addAll(rows)
                            pages++
                            if (!local.end && batch.size < 30 && pages < 20) next()
                            else runCatching { publish(local.end) }.onFailure { fail("无法显示查找结果") }
                        }
                    }
                }
            }
        }.onFailure { fail("当前 QQ 无法调用本地检索") }
    }

    private fun publish(end: Boolean) {
        val sparse = !end && batch.size < 15
        if (batch.isNotEmpty() || end) {
            val rows = convert.invoke(null, mapper, batch) as List<*>
            if (initial) {
                reset.invoke(null, host)
                cursor.invoke(null, host, 0L)
                first.invoke(null, host, rows)
            } else {
                more.invoke(null, host, rows)
            }
            initial = false
            total += rows.size
        }
        batch.clear()
        loading = false
        status.visibility = if (sparse) View.VISIBLE else View.GONE
        if (sparse) {
            status.text = "已找到 ${total} 条，点击继续查找更早的记录"
            status.setOnClickListener { request(true) }
        }
    }

    private fun fail(reason: String) {
        ticket++
        main.removeCallbacks(timeout)
        loading = false
        status.visibility = View.VISIBLE
        status.text = "$reason，请重新打开查找页面"
        status.setOnClickListener(null)
    }
}
