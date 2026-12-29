/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2023 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is non-free but opensource software: you can redistribute it
 * and/or modify it under the terms of the qwq233 Universal License
 * as published on https://github.com/qwq233/license; either
 * version 2 of the License, or any later version and our EULA as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the qwq233 Universal License for more details.
 *
 * See
 * <https://github.com/qwq233/license>
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */
package cc.ioctl.hook.ui.main

import android.view.ViewGroup
import cc.ioctl.util.HostInfo
import cc.ioctl.util.hookAfterIfEnabled
import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.config.ConfigItems
import io.github.qauxv.config.ConfigManager
import io.github.qauxv.dsl.FunctionEntryRouter.Locations.Simplify
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.step.Step
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.dexkit.DexDeobfsProvider.getCurrentBackend
import io.github.qauxv.util.dexkit.DexKitFinder
import io.github.qauxv.util.dexkit.impl.DexKitDeobfs
import io.github.qauxv.util.xpcompat.XC_MethodReplacement
import io.github.qauxv.util.xpcompat.XposedHelpers
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

@FunctionHookEntry
@UiItemAgentEntry
object HideMiniAppPullEntry : CommonSwitchFunctionHook(ConfigItems.qn_hide_msg_list_miniapp), DexKitFinder {

    override val name = "隐藏下拉小程序"
    override val description = "生成屏蔽下拉小程序解决方案"
    override val isApplicationRestartRequired = true
    override val isAvailable: Boolean get() = !HostInfo.isTim()
    override val uiItemLocation = Simplify.MAIN_UI_TITLE

    @Volatile
    private var floorRateField: Field? = null

    override fun initOnce(): Boolean {
        if (HostInfo.isTim()) {
            return false
        }
        val createEntryMethod = findCreateMiniAppEntryManager()
        if (createEntryMethod != null) {
            return initNtHook(createEntryMethod)
        }
        val methodName = initMiniAppObfsName
        if (methodName == null) {
            traceError(RuntimeException("getInitMiniAppObfsName() == null"))
            return false
        }
        XposedHelpers.findAndHookMethod(
            Initiator._Conversation(), methodName,
            XC_MethodReplacement.returnConstant(null)
        )
        return true
    }

    private fun initNtHook(createEntryMethod: Method): Boolean {
        // Intercept only MiniApp desktop host creation so Conversation.initMiniAppView()
        // still registers pull-to-refresh listeners and scroll listeners intact.
        val pullInterface = createEntryMethod.returnType
        val noOpProxy = if (pullInterface.isInterface) createNoOpProxy(pullInterface) else null
        hookBeforeIfEnabled(createEntryMethod) { param ->
            param.result = noOpProxy
        }

        // Prevent the chat list TwoLevelHeader from ever entering ReleaseToTwoLevel
        // by raising its mFloorRate threshold, without relying on obfuscated field names.
        val kTwoLevelHeader = Initiator.load("com.qqnt.widget.smartrefreshlayout.header.TwoLevelHeader")
            ?: Initiator.load("com.scwang.smart.refresh.header.TwoLevelHeader")
            ?: return true
        val chatHeaderClasses = listOfNotNull(
            Initiator.load("com.tencent.qqnt.chats.view.QQChatListTwoLevelHeader"),
            Initiator.load("com.tencent.qqnt.chats.view.MiniOldStyleHeaderNew"),
            Initiator.load("com.tencent.qqnt.chats.view.MiniOldStyleHeader")
        )
        val isChatHeader: (Any?) -> Boolean = { obj ->
            obj != null && (chatHeaderClasses.isEmpty() || chatHeaderClasses.any { it.isInstance(obj) })
        }

        kTwoLevelHeader.declaredConstructors.forEach { ctor ->
            hookAfterIfEnabled(ctor) { param ->
                val obj = param.thisObject ?: return@hookAfterIfEnabled
                val field = floorRateField ?: resolveFloorRateField(kTwoLevelHeader, obj)?.also {
                    floorRateField = it
                }
                if (field != null && isChatHeader(obj)) {
                    field.setFloat(obj, Float.MAX_VALUE)
                }
            }
        }

        runCatching {
            kTwoLevelHeader.getDeclaredMethod(
                "onMoving",
                java.lang.Boolean.TYPE,
                java.lang.Float.TYPE,
                java.lang.Integer.TYPE,
                java.lang.Integer.TYPE,
                java.lang.Integer.TYPE
            )
        }.getOrNull()?.let { onMoving ->
            hookBeforeIfEnabled(onMoving) { param ->
                val obj = param.thisObject ?: return@hookBeforeIfEnabled
                if (!isChatHeader(obj)) return@hookBeforeIfEnabled
                val field = floorRateField ?: resolveFloorRateField(kTwoLevelHeader, obj)?.also {
                    floorRateField = it
                } ?: return@hookBeforeIfEnabled
                if (field.getFloat(obj) != Float.MAX_VALUE) {
                    field.setFloat(obj, Float.MAX_VALUE)
                }
            }
        }
        return true
    }

    private fun resolveFloorRateField(kTwoLevelHeader: Class<*>, instance: Any): Field? {
        // TwoLevelHeader initializes float fields to: mPercent=0f, mFloorBottomDragLayoutRate=1/6f,
        // mRefreshRate=1.0f, mFloorRate=1.9f (later configured to ~1.8f), mMaxRate=2.5f (later screenHeight).
        // mFloorRate is uniquely in (1.0f, 2.5f).
        for (field in kTwoLevelHeader.declaredFields) {
            if (field.type != java.lang.Float.TYPE || Modifier.isStatic(field.modifiers)) continue
            field.isAccessible = true
            val v = field.getFloat(instance)
            if (v > 1.0f && v < 2.5f) {
                return field
            }
        }
        return null
    }

    private fun createNoOpProxy(interfaceClass: Class<*>): Any =
        Proxy.newProxyInstance(interfaceClass.classLoader, arrayOf(interfaceClass)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "QAuxvNoOpMiniAppPull"
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Byte.TYPE -> 0.toByte()
                    java.lang.Short.TYPE -> 0.toShort()
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    java.lang.Character.TYPE -> '\u0000'
                    else -> null
                }
            }
        }

    private fun findCreateMiniAppEntryManager(): Method? {
        val serviceImpl = Initiator.load("com.tencent.mobileqq.mini.api.impl.MiniAppServiceImpl") ?: return null
        val refreshOp = Initiator.load("com.tencent.mobileqq.mini.entry.IRefreshOperator") ?: return null
        return runCatching {
            serviceImpl.getDeclaredMethod("createMiniAppEntryManager", refreshOp, ViewGroup::class.java)
        }.getOrNull()
    }

    private val initMiniAppObfsName: String?
        /**
         * Fast fail for legacy non-NT QQ
         */
        get() {
            val cache = ConfigManager.getCache()
            val lastVersion = cache.getIntOrDefault("qn_hide_miniapp_v2_version_code", 0)
            val methodName = cache.getString("qn_hide_miniapp_v2_method_name")
            return if (HostInfo.getVersionCode() == lastVersion) {
                methodName
            } else null
        }

    private val mStep: Step = object : Step {

        override fun step(): Boolean {
            return doFind()
        }

        override fun isDone(): Boolean {
            return !isNeedFind
        }

        override fun getPriority() = 0

        override fun getDescription() = "生成隐藏下拉小程序解决方案"

    }

    override fun makePreparationSteps() = arrayOf(mStep)

    override val isNeedFind: Boolean
        get() = findCreateMiniAppEntryManager() == null && initMiniAppObfsName == null

    override fun doFind(): Boolean {
        if (findCreateMiniAppEntryManager() != null) {
            return true
        }
        (getCurrentBackend() as DexKitDeobfs).use { dexKitDeobfs ->
            val clz = Initiator._Conversation() ?: return false
            val conversationClassName = clz.name
            val strings = arrayOf(
                "initMiniAppEntryLayout.",
                "initMicroAppEntryLayout.",
                "init Mini App, cost="
            )
            val fnVerifyAndSaveResult: (MethodData) -> Boolean = { methodData ->
                if (methodData.className == conversationClassName && "()V" == methodData.methodSign) {
                    val cache = ConfigManager.getCache()
                    cache.putInt("qn_hide_miniapp_v2_version_code", HostInfo.getVersionCode())
                    cache.putString("qn_hide_miniapp_v2_method_name", methodData.name)
                    cache.save()
                    true
                } else {
                    false
                }
            }
            val map: MutableMap<String, Set<String>> = HashMap(16)
            for (i in strings.indices) {
                val set: MutableSet<String> = HashSet(1)
                set.add(strings[i])
                map["Conversation_$i"] = set
            }
            val res = dexKitDeobfs.getDexKitBridge()
                .batchFindMethodUsingStrings {
                    groups(map)
                }
            for (methods in res.values) {
                for (methodData in methods) {
                    if (fnVerifyAndSaveResult(methodData)) {
                        return true
                    }
                }
            }
            return false
        }
    }

}
