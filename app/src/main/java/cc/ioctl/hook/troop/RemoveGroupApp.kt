/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2022 qwq233@qwq2333.top
 * https://github.com/cinit/QAuxiliary
 *
 * This software is non-free but opensource software: you can redistribute it
 * and/or modify it under the terms of the GNU Affero General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version and our eula as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * and eula along with this software.  If not, see
 * <https://www.gnu.org/licenses/>
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */
package cc.ioctl.hook.troop

import android.content.Context
import android.view.View
import cc.ioctl.util.hookBeforeIfEnabled
import com.github.kyuubiran.ezxhelper.utils.hookAfter
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.LicenseStatus
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.dexkit.CGroupAppActivity
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.isTim
import io.github.qauxv.util.requireMinQQVersion
import xyz.nextalone.util.method
import xyz.nextalone.util.replace
import xyz.nextalone.util.throwOrTrue
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap

//移除傻屌右划群应用
@FunctionHookEntry
@UiItemAgentEntry
object RemoveGroupApp : CommonSwitchFunctionHook(
    "kr_remove_group_app",
    if (requireMinQQVersion(QQVersion.QQ_8_9_63_BETA_11345)) emptyArray() else arrayOf(CGroupAppActivity),
) {

    override val name = "移除右划群应用"

    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.CHAT_GROUP_OTHER

    override val isAvailable: Boolean get() = !isTim()

    private val trackedControllers = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )

    override fun initOnce(): Boolean {
        if (requireMinQQVersion(QQVersion.QQ_8_9_63_BETA_11345)) {
            return initNt()
        }
        return throwOrTrue {
            DexKit.requireClassFromCache(CGroupAppActivity).method {
                it.returnType == View::class.java && it.parameterTypes.isEmpty()
            }!!.replace(this, null)
        }
    }

    private fun initNt(): Boolean {
        val groupDrawers = listOfNotNull(
            Initiator.load("com.tencent.mobileqq.activity.aio.drawer.TroopAppShortcutDrawer"),
            Initiator.load("com.tencent.mobileqq.activity.aio.drawer.TroopAppNewDrawer"),
            Initiator.load("com.tencent.mobileqq.activity.aio.drawer.TroopAiSummaryDrawer"),
        )
        if (groupDrawers.isEmpty()) return false
        val controllerClass = Initiator.load("com.tencent.aio.frame.drawer.AIOFrameDrawerController")
            ?: return false
        val providerBase = groupDrawers.first().superclass ?: return false
        val controllerBase = controllerClass.superclass ?: return false
        val initProviderMethod = providerBase.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.size == 3 &&
                it.parameterTypes[1] == Context::class.java &&
                it.parameterTypes[2] == controllerBase
        } ?: return false
        val setDrawerEnabledMethod = controllerClass.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return false

        initProviderMethod.hookAfter { param ->
            val provider = param.thisObject ?: return@hookAfter
            if (groupDrawers.none { it.isInstance(provider) }) return@hookAfter
            val controller = param.args.getOrNull(2) ?: return@hookAfter
            if (!controllerClass.isInstance(controller)) return@hookAfter
            trackedControllers.add(controller)
            if (isEnabled && !LicenseStatus.sDisableCommonHooks) {
                setDrawerEnabledMethod.invoke(controller, false)
            }
        }
        hookBeforeIfEnabled(setDrawerEnabledMethod) { param ->
            val controller = param.thisObject ?: return@hookBeforeIfEnabled
            if (trackedControllers.contains(controller)) {
                param.args[0] = false
            }
        }
        return true
    }
}
