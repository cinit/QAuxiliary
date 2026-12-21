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
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package me.hd.hook

import cc.ioctl.util.hookBeforeIfEnabled
import com.github.kyuubiran.ezxhelper.utils.hookBefore
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireMinQQVersion
import io.github.qauxv.util.xpcompat.XposedHelpers
import xyz.nextalone.util.clazz
import xyz.nextalone.util.method
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object ChangeGroupStatus : CommonSwitchFunctionHook() {
    override val name = "更改群聊状态"
    override val description = """
        查看已退出、被停用或解散群聊的消息
        在群聊列表长按置顶, 即可显示群聊在消息列表
        可能导致 QQ 界面卡顿, 若非必要请保持关闭状态
    """.trimIndent()
    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.GROUP_CATEGORY
    override val isAvailable: Boolean
        get() = requireMinQQVersion(QQVersion.QQ_8_9_88) &&
            (Initiator.getHostClassLoader() == null ||
                !requireMinQQVersion(QQVersion.QQ_9_1_50) ||
                resolveLegacy9150Targets() != null ||
                resolveModernTargets() != null)

    private data class ModernTargets(
        val troopInfoUnreadable: Method,
        val troopListIsExit: Method,
        val joinStateChangeCtor: Constructor<*>,
        val settingRespHandler: Method,
        val respErrCodeGetter: Method,
    )

    private fun findExactMethod(
        className: String,
        methodName: String,
        returnType: Class<*>,
        vararg paramTypes: Class<*>,
    ): Method? = Initiator.load(className)?.declaredMethods?.singleOrNull {
        it.name == methodName && it.returnType == returnType && it.parameterTypes.contentEquals(paramTypes)
    }

    private fun resolveLegacy9150Targets(): List<Pair<Method, Any?>>? {
        val is9170 = requireMinQQVersion(QQVersion.QQ_9_1_70)
        val mReply = findExactMethod(
            "com.tencent.mobileqq.aio.input.reply.i",
            if (is9170) "l" else "m",
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        val mComponent = findExactMethod(
            "com.tencent.mobileqq.aio.msglist.holder.component.b",
            "r",
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        val mTroopInfo = findExactMethod(
            "com.tencent.mobileqq.data.troop.TroopInfo",
            "isUnreadableBlock",
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        val mSettingVm = findExactMethod(
            "com.tencent.mobileqq.troop.troopsetting.vm.TroopSettingViewModel",
            if (is9170) "a3" else "Q2",
            Void.TYPE
        ) ?: return null
        val mTroopRepo = findExactMethod(
            "com.tencent.qqnt.troop.TroopListRepo",
            "isExit",
            Boolean::class.javaPrimitiveType!!,
            String::class.java,
            String::class.java,
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        return listOf(
            mReply to false,
            mComponent to false,
            mTroopInfo to false,
            mSettingVm to null,
            mTroopRepo to false,
        )
    }

    private fun resolveModernTargets(): ModernTargets? {
        val troopInfoUnreadable = findExactMethod(
            "com.tencent.mobileqq.data.troop.TroopInfo",
            "isUnreadableBlock",
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        val troopListIsExit = findExactMethod(
            "com.tencent.qqnt.troop.TroopListRepo",
            "isExit",
            Boolean::class.javaPrimitiveType!!,
            String::class.java,
            String::class.java,
            Boolean::class.javaPrimitiveType!!
        ) ?: return null
        val joinStateChangeCtor = Initiator.load(
            "com.tencent.mobileqq.aio.input.joinstate.GroupJoinStateIntent\$GroupJoinStateChange"
        )?.declaredConstructors?.singleOrNull {
            it.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType))
        } ?: return null
        val settingVmClass = Initiator.load("com.tencent.mobileqq.troop.troopsetting.vm.TroopSettingViewModel")
            ?: return null
        val settingRespHandler = settingVmClass.declaredMethods.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == settingVmClass &&
                it.parameterTypes[1] == String::class.java &&
                it.parameterTypes[2].name.startsWith("com.tencent.qqnt.troopmemberlist.datasync.")
        } ?: return null
        val respErrCodeGetter = settingRespHandler.parameterTypes[2].declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.isEmpty() &&
                it.returnType == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return null
        return ModernTargets(
            troopInfoUnreadable = troopInfoUnreadable,
            troopListIsExit = troopListIsExit,
            joinStateChangeCtor = joinStateChangeCtor,
            settingRespHandler = settingRespHandler,
            respErrCodeGetter = respErrCodeGetter,
        )
    }

    override fun initOnce(): Boolean {
        if (requireMinQQVersion(QQVersion.QQ_9_1_50)) {
            val legacyTargets = resolveLegacy9150Targets()
            if (legacyTargets != null) {
                for ((method, retVal) in legacyTargets) {
                    hookBeforeIfEnabled(method) {
                        it.result = retVal
                    }
                }
                return true
            }
            val modern = resolveModernTargets() ?: return false
            hookBeforeIfEnabled(modern.troopInfoUnreadable) { it.result = false }
            hookBeforeIfEnabled(modern.troopListIsExit) { it.result = false }
            hookBeforeIfEnabled(modern.joinStateChangeCtor) { it.args[0] = true }
            hookBeforeIfEnabled(modern.settingRespHandler) { param ->
                val resp = param.args.getOrNull(2) ?: return@hookBeforeIfEnabled
                val errCode = modern.respErrCodeGetter.invoke(resp) as? Int ?: return@hookBeforeIfEnabled
                // 72: 非群成员错误码，阻止退群提示、清缓存与退出群设置页
                if (errCode == 72) {
                    param.result = null
                }
            }
            return true
        } else if (requireMinQQVersion(QQVersion.QQ_9_0_8)) {
            "Lcom/tencent/qqnt/aio/helper/TroopBlockHelper\$groupListener\$1;->a(Ljava/util/List;)V".method.hookBefore {
                val list = it.args[0] as List<*>
                list.forEach { troopInfo -> XposedHelpers.setBooleanField(troopInfo, "isTroopBlocked", false) }
            }
        } else {
            "Lcom/tencent/qqnt/aio/helper/TroopBlockHelper\$groupListener\$1;->onGroupListUpdate(Lcom/tencent/qqnt/kernel/nativeinterface/GroupListUpdateType;Ljava/util/ArrayList;)V".method.hookBefore {
                val arrayList = it.args[1] as ArrayList<*>
                val fieldEnable = XposedHelpers.getStaticObjectField("Lcom/tencent/qqnt/kernel/nativeinterface/GroupStatus;".clazz, "KENABLE")
                arrayList.forEach { groupSimpleInfo -> XposedHelpers.callMethod(groupSimpleInfo, "setGroupStatus", fieldEnable) }
            }
        }
        return true
    }
}
