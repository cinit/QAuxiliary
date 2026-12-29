/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is an opensource software: you can redistribute it
 * and/or modify it under the terms of the General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.nakixii.hook

import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import java.lang.reflect.Method
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object HideFriendTitleQmate : CommonSwitchFunctionHook() {
    override val name = "隐藏好友聊天顶栏秋秋人"
    override val description = "隐藏好友私聊标题栏右侧展示的秋秋人入口图标"
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.CHAT_OTHER
    override val isAvailable: Boolean
        get() = Initiator.getHostClassLoader() == null || resolveShowQmateIcon() != null

    private fun resolveShowQmateIcon(): Method? =
        Initiator.load("com.tencent.mobileqq.qmate.aio.QmateEntryIconManager")
            ?.declaredMethods
            ?.singleOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    it.returnType == Void.TYPE &&
                    it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
            }

    override fun initOnce(): Boolean {
        val showIconMethod = resolveShowQmateIcon() ?: return false
        hookBeforeIfEnabled(showIconMethod) { param ->
            param.result = null
        }
        return true
    }
}
