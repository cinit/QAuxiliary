/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2024 QAuxiliary developers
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
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package com.xiaoniu.hook

import com.github.kyuubiran.ezxhelper.utils.hookBefore
import com.github.kyuubiran.ezxhelper.utils.hookReturnConstant
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireMinQQVersion
import xyz.nextalone.util.method
import xyz.nextalone.util.set
import java.lang.reflect.Method

@FunctionHookEntry
@UiItemAgentEntry
object DisableTroopFlame : CommonSwitchFunctionHook() {
    override val name = "屏蔽群火苗"

    private fun resolveFlameMethod(): Method? =
        Initiator.load("com.tencent.mobileqq.troop.flame.api.impl.TroopFlameApiImpl")
            ?.declaredMethods
            ?.singleOrNull {
                it.name == "getFlameViewDataFromPB" &&
                    it.returnType != Void.TYPE &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0].simpleName == "GroupExtFlameData"
            }

    override fun initOnce(): Boolean {
        if (requireMinQQVersion(QQVersion.QQ_9_0_75)) {
            // Waiting for a better solution...
            val method = resolveFlameMethod() ?: return false
            method.hookBefore {
                it.args[0].set("switchState", 0)
                it.args[0].set("state", 0)
            }
            return true
        }
        "Lcom/tencent/mobileqq/troop/flame/api/impl/TroopFlameApiImpl;->getGroupExtFlameData(Lcom/tencent/mobileqq/data/troop/TroopInfoExt;)Ltencent/trpcprotocol/IqunFlameManageSvrPB\$GroupExtFlameData;"
            .method
            .hookReturnConstant(null)
        return true
    }

    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.CHAT_GROUP_OTHER

    override val isAvailable: Boolean
        get() = requireMinQQVersion(QQVersion.QQ_9_0_35) &&
            (!requireMinQQVersion(QQVersion.QQ_9_0_75) || resolveFlameMethod() != null)

}