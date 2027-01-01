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

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import cc.hicore.QApp.QAppUtils
import cc.ioctl.util.HookUtils.hookAfterAlways
import cc.ioctl.util.HookUtils.hookBeforeAlways
import cc.ioctl.util.hookAfterIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.bridge.AppRuntimeHelper
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.step.Step
import io.github.qauxv.util.HostSpecies
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.Toasts
import io.github.qauxv.util.dexkit.DexKitFinder
import io.github.qauxv.util.hostInfo
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier

@FunctionHookEntry
@UiItemAgentEntry
object BetterChatHistory : CommonSwitchFunctionHook(), DexKitFinder {
    override val name = "更好的查找聊天记录"
    override val description = "在群聊中查找「有人@我」和「有人回复我」\n仅在 QQ 9.3.50 测试通过"
    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.MESSAGE_CATEGORY
    override val isAvailable get() = hostInfo.hostSpecies == HostSpecies.QQ && QAppUtils.isQQnt()

    private const val MENU = "com.tencent.qqnt.chathistory.ui.widget.ChatHistoryMenuItemView"

    private val bindings get() = HistoryBindings.current
    override val isNeedFind get() = isAvailable && HistoryBindings.needsScan

    override fun doFind(): Boolean = runCatching { HistoryBindings.scan() }
        .onFailure { traceError(it) }.getOrDefault(false)

    override fun makePreparationSteps(): Array<Step>? {
        if (!isNeedFind) return null
        return arrayOf(object : Step {
            override fun step() = doFind()
            override fun isDone() = !isNeedFind
            override fun getPriority() = 0
            override fun getDescription() = "正在识别聊天记录页面"
        })
    }

    private const val KEY = "io.github.lifelikelemon.history.filter"
    private val labels = listOf("[有人@我]", "[有人回复我]")
    private val adapters = WeakHashMap<Any, Int>()
    private val pages = WeakHashMap<Any, WeakReference<SearchResults>>()

    private fun groupOf(model: Any): String? {
        if (bindings.type.invoke(model) != 2) return null
        return (bindings.peer.invoke(model) as? String)
            ?.takeIf { it.matches(Regex("[1-9][0-9]{4,11}")) }
    }

    /** Only extend the ordinary seven-item group pager. Its original resource ID list stays untouched. */
    private fun installPager() {
        val adapter = bindings.adapter
        val member = bindings.member
        val vm = bindings.vm
        val create = member.getDeclaredConstructor()
        val setArgs = member.getMethod("setArguments", Bundle::class.java)
        val count = adapter.getDeclaredMethod("getCount")
        val titles = bindings.titles
        val position = Int::class.javaPrimitiveType
        val first = bindings.firstAction
        val more = bindings.moreAction
        val build = bindings.build
        val created = member.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java)
        val pageTitle = adapter.getDeclaredMethod("getPageTitle", position)
        val item = adapter.getDeclaredMethod("getItem", position)
        val intent = vm.declaredMethods.single { it.name == "handleIntent" && it.parameterTypes.size == 1 }
        check(count.returnType == Int::class.javaPrimitiveType && pageTitle.returnType == CharSequence::class.java)
        check(item.returnType.isAssignableFrom(member) && intent.returnType == Void.TYPE)
        check(intent.parameterTypes.single().isAssignableFrom(first) && intent.parameterTypes.single().isAssignableFrom(more))
        SearchResults.checkBindings()
        // Only creation of new pagers follows the live switch. ViewPager requires the same
        // item count and factories for the lifetime of each already extended adapter.
        hookBeforeAlways(this, intent) { p ->
            val action = p.args[0]
            if (!first.isInstance(action) && !more.isInstance(action)) return@hookBeforeAlways
            val ref = pages[p.thisObject] ?: return@hookBeforeAlways
            // Leave the third action (QQ's original click-to-locate) completely intact.
            p.result = null
            ref.get()?.request(more.isInstance(action))
        }
        hookBeforeAlways(this, created) { p ->
            val host = p.thisObject
            val args = member.getMethod("getArguments").invoke(host) as? Bundle ?: return@hookBeforeAlways
            val mode = args.getInt(KEY, -1)
            if (mode !in labels.indices) return@hookBeforeAlways
            val model = bindings.model.invoke(host) ?: return@hookBeforeAlways
            val root = p.args[0] as ViewGroup
            val page = SearchResults(host, root, groupOf(model), mode == 1)
            pages[model] = WeakReference(page)
            page.attach()
        }
        hookAfterAlways(this, count) { p ->
            adapters[p.thisObject]?.let { p.result = it + labels.size }
        }
        hookAfterAlways(this, titles) { p ->
            if (adapters.containsKey(p.thisObject)) {
                @Suppress("UNCHECKED_CAST")
                val names = p.result as Array<String>
                p.result = names + labels
            }
        }
        hookBeforeAlways(this, pageTitle) { p ->
            val base = adapters[p.thisObject] ?: return@hookBeforeAlways
            labels.getOrNull((p.args[0] as Int) - base)?.let { p.result = it }
        }
        hookBeforeAlways(this, item) { p ->
            val base = adapters[p.thisObject] ?: return@hookBeforeAlways
            val mode = (p.args[0] as Int) - base
            if (mode !in labels.indices) return@hookBeforeAlways
            val page = create.newInstance()
            setArgs.invoke(page, Bundle().apply {
                putInt(KEY, mode)
                putStringArrayList("key_troop_member_uids", arrayListOf<String>())
            })
            p.result = page
        }
        hookAfterIfEnabled(build) { p ->
            val pager = p.result ?: return@hookAfterIfEnabled
            if (adapter.isInstance(pager) && !adapters.containsKey(pager) && groupOf(p.thisObject) != null && count.invoke(pager) == 7) {
                adapters[pager] = 7
            }
        }
    }

    override fun initOnce(): Boolean {
        // The saved switch may still be enabled after changing the QQ version.
        if (!isAvailable) return false
        if (HistoryBindings.needsScan) return false
        val fragment = Initiator.loadClass("com.tencent.qqnt.chathistory.ui.menu.ChatHistoryMenuFragment")
        val created = fragment.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java)
        if (runCatching { LocalHistoryQuery.checkHost() }.isFailure) return false
        installPager()
        hookAfterIfEnabled(created) { p ->
            val host = p.thisObject
            val model = bindings.model.invoke(host) ?: return@hookAfterIfEnabled
            val group = groupOf(model) ?: return@hookAfterIfEnabled
            val activity = host.javaClass.getMethod("requireActivity").invoke(host) as Activity
            val root = p.args[0] as View
            val account = AppRuntimeHelper.getAccount()?.takeIf { it.toLongOrNull() != null } ?: return@hookAfterIfEnabled
            val menu = findMenu(root) ?: return@hookAfterIfEnabled
            runCatching { install(menu, activity, model, account, group) }.onFailure { traceError(it) }
            val action = recovery() ?: return@hookAfterIfEnabled
            if (action is BooleanSupplier && !action.asBoolean) return@hookAfterIfEnabled
            installRecovery(host, View.OnClickListener { view ->
                if (!isEnabled || activity.isFinishing || activity.isDestroyed || !view.isAttachedToWindow) return@OnClickListener
                if (account != AppRuntimeHelper.getAccount() || runCatching { groupOf(model) }.getOrNull() != group) {
                    Toasts.error(activity, "会话已变化，请重新打开聊天记录")
                    return@OnClickListener
                }
                runCatching { action.accept(activity, group) }
                    .onFailure { Toasts.error(activity, "无法打开群消息补齐") }
            })
        }
        return true
    }

    // The two features can be built separately. Never load the recovery implementation by reflection.
    @Suppress("UNCHECKED_CAST")
    private fun recovery(): BiConsumer<Activity, String>? {
        val feature = "io.github.lifelikelemon.hook.history.GroupHistory"
        return FunctionEntryRouter.queryAnnotatedUiItemAgentEntries()
            .firstOrNull { it.itemAgentProviderUniqueIdentifier == feature } as? BiConsumer<Activity, String>
    }

    private fun installRecovery(host: Any, click: View.OnClickListener) {
        val nav = Initiator.loadClass("com.tencent.biz.qui.quisecnavbar.QUISecNavBar")
        val action = Initiator.loadClass("com.tencent.biz.qui.quisecnavbar.BaseAction")
        val field = host.javaClass.declaredFields.singleOrNull { it.type == nav } ?: return
        val bar = field.apply { isAccessible = true }.get(host) ?: return
        val right = action.getField("ACTION_RIGHT_TEXT").get(null) ?: return
        val type = nav.getMethod("setRightType", Int::class.javaPrimitiveType)
        val text = nav.getMethod("setRightText", CharSequence::class.java)
        val listener = nav.getMethod("setBaseClickListener", action, View.OnClickListener::class.java)
        // QQ 9.3.50 uses mode 1 for a text action. The group menu has no visible right icon.
        type.invoke(bar, 1)
        text.invoke(bar, "补齐")
        listener.invoke(bar, right, click)
    }

    private fun findMenu(view: View): ViewGroup? {
        if (view !is ViewGroup) return null
        if (view.javaClass.name == MENU) return view
        for (i in 0 until view.childCount) findMenu(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun install(menu: ViewGroup, activity: Activity, model: Any, account: String, group: String) {
        val row = menu.getChildAt(1) as? LinearLayout ?: return
        val cells = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<LinearLayout>()
        val columns = cells.filter {
            if (HistoryBindings.exact) it.javaClass.name == MENU + "\$b" else it.getChildAt(0) is TextView
        }
        if (columns.map { it.childCount } != listOf(3, 2, 2)) return
        val dividers = cells.filter {
            if (HistoryBindings.exact) it.javaClass.name == MENU + "\$d" else it !in columns
        }
        if (dividers.size != 2 || dividers.any { it.childCount != 2 }) return
        if (!HistoryBindings.exact && columns.any { col -> (0 until col.childCount).any { col.getChildAt(it) !is TextView } }) return
        val item = columns.first().getChildAt(2) as? TextView ?: return
        val constructor = item.javaClass.getDeclaredConstructor(
            Context::class.java, String::class.java, View.OnClickListener::class.java
        ).apply { isAccessible = true }
        val separator = dividers.first().getChildAt(0).javaClass
            .getDeclaredConstructor(Context::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
        val category = bindings.category
        val selection = bindings.selection
        val open = bindings.open
        val additions = labels.mapIndexed { index, label ->
            val listener = View.OnClickListener {
                if (!isEnabled || activity.isFinishing || activity.isDestroyed) return@OnClickListener
                if (account != AppRuntimeHelper.getAccount() || runCatching { groupOf(model) }.getOrNull() != group) {
                    Toasts.error(activity, "会话已变化，请重新打开聊天记录")
                    return@OnClickListener
                }
                runCatching { open.invoke(model, activity, category, selection.newInstance(7 + index)) }
                    .onFailure { Toasts.error(activity, "无法打开分类查找") }
            }
            constructor.newInstance(item.context, label, listener) as TextView
        }
        val lines = dividers.map {
            val sample = it.getChildAt(0)
            val color = (sample.background as? android.graphics.drawable.ColorDrawable)?.color ?: 0x33808080
            separator.newInstance(sample.context, color) as View
        }
        additions.forEachIndexed { index, button ->
            columns[index + 1].addView(button)
            dividers[index].addView(lines[index])
        }
    }
}
