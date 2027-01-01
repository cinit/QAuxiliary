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
import android.content.Context
import android.view.View
import cc.hicore.QApp.QAppUtils
import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.R
import io.github.qauxv.base.IEntityAgent
import io.github.qauxv.base.ISwitchCellAgent
import io.github.qauxv.base.IUiItemAgent
import io.github.qauxv.base.RuntimeErrorTracer
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.core.HookInstaller
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.BaseFunctionHook
import io.github.qauxv.ui.CommonContextWrapper
import io.github.qauxv.util.HostSpecies
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.Toasts
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.dexkit.RecentPopup_onClickAction
import io.github.qauxv.util.hostInfo
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier
import kotlinx.coroutines.flow.StateFlow

@FunctionHookEntry
@UiItemAgentEntry
object GroupHistory : BaseFunctionHook("GroupHistoryMenu", targets = arrayOf(RecentPopup_onClickAction)),
    IUiItemAgent, BiConsumer<Activity, String>, BooleanSupplier {
    override val runtimeErrorDependentComponents: List<RuntimeErrorTracer>? = null
    private const val POPUP = "com.tencent.widget.PopupMenuDialog"
    private const val ITEM_ID = 0x514748
    private val owners = WeakHashMap<Any, WeakReference<Activity>>()
    override val isAvailable get() = hostInfo.hostSpecies == HostSpecies.QQ && QAppUtils.isQQnt()

    private val compatible by lazy {
        runCatching { HistorySource.checkHost() }.isSuccess
    }

    override fun getAsBoolean() = isAvailable && compatible

    // Only the shortcut needs a hook. The settings entry always opens the manual dialog.
    internal fun setShortcut(activity: Activity, enabled: Boolean) {
        isEnabled = enabled
        if (enabled && !isInitialized) HookInstaller.initializeHookForeground(activity, this)
    }

    override fun initOnce(): Boolean {
        if (!isAvailable || !SyncUtils.isMainProcess() || !compatible) return false
        val item = Initiator.loadClass(POPUP + "\$MenuItem")
        val constructor = item.getConstructor(Int::class.javaPrimitiveType, String::class.java, String::class.java, Int::class.javaPrimitiveType)
        val id = item.getField("id")
        val listener = Initiator.loadClass(POPUP + "\$OnClickActionListener")
        val build = Initiator.loadClass(POPUP).getDeclaredMethod(
            "conversationPlusBuild", Activity::class.java, List::class.java, listener, Initiator.loadClass(POPUP + "\$OnDismissListener")
        )
        val click = DexKit.requireMethodFromCache(RecentPopup_onClickAction)
        if (id.type != Int::class.javaPrimitiveType || build.returnType != build.declaringClass) return false
        if (click.parameterTypes.singleOrNull() != item || click.returnType != Void.TYPE) return false
        hookBeforeIfEnabled(click) { p ->
            val entry = p.args[0] ?: return@hookBeforeIfEnabled
            if (id.getInt(entry) != ITEM_ID) return@hookBeforeIfEnabled
            val owner = owners[entry] ?: return@hookBeforeIfEnabled
            p.result = null
            owner.get()?.let { open(it) }
        }
        hookBeforeIfEnabled(build) { p ->
            val activity = p.args[0] as? Activity ?: return@hookBeforeIfEnabled
            val entries = p.args[1] as? List<*> ?: return@hookBeforeIfEnabled
            if (!click.declaringClass.isInstance(p.args[2]) || activity.isFinishing || activity.isDestroyed) return@hookBeforeIfEnabled
            if (entries.any { !item.isInstance(it) || id.getInt(it) == ITEM_ID }) return@hookBeforeIfEnabled
            val entry = constructor.newInstance(ITEM_ID, "群消息补齐", "群消息补齐", R.drawable.ic_item_tool_72dp)
            owners[entry] = WeakReference(activity)
            p.args[1] = entries + entry
        }
        return true
    }

    override val titleProvider: (IEntityAgent) -> String = { "群消息补齐" }
    override val summaryProvider: (IEntityAgent, Context) -> String = { _, _ ->
        "按时段补齐群消息，支持导出 TXT\n仅在 QQ 9.3.50 测试通过"
    }
    override val extraSearchKeywordProvider: (IUiItemAgent, Context) -> Array<String> =
        { _, _ -> arrayOf("爬楼", "补拉", "群聊记录", "历史消息", "导出聊天记录") }
    override val valueState: StateFlow<String?>? = null
    override val validator: ((IUiItemAgent) -> Boolean)? = null
    override val switchProvider: ISwitchCellAgent? = null
    override val uiItemAgent: IUiItemAgent get() = this
    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.MESSAGE_CATEGORY
    override val onClickListener: (IUiItemAgent, Activity, View) -> Unit = { _, activity, _ -> open(activity) }

    // Optional entry for a group already selected in the native history screen.
    override fun accept(activity: Activity, group: String) {
        if (!group.matches(Regex("[1-9][0-9]{4,11}"))) return
        open(activity, group)
    }

    private fun open(activity: Activity, group: String? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!SyncUtils.isMainProcess() || !isAvailable) {
            Toasts.error(activity, "请在 QQ NT 主进程中使用")
        } else if (!compatible) {
            Toasts.error(activity, "未识别当前 QQ 的群聊或消息接口")
        } else {
            HistoryDialog(activity, CommonContextWrapper.createAppCompatContext(activity)).show(group)
        }
    }
}
