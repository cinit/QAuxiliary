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

package me.teble.hook

import android.content.Context
import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.dexkit.ForwardSendPicUtil
import io.github.qauxv.util.xpcompat.XC_MethodHook
import io.github.qauxv.util.xpcompat.XposedBridge
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object CancelPicCompress : CommonSwitchFunctionHook(
    SyncUtils.PROC_MAIN or SyncUtils.PROC_PEAK,
    arrayOf(ForwardSendPicUtil)
) {

    override val name = "分享图片不压缩"

    override val description: CharSequence = "通过QQ分享图片时以原图发送"

    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.CHAT_CATEGORY

    override val isApplicationRestartRequired = true

    private val activeOriginPaths = ThreadLocal<ArrayDeque<String>>()

    override fun initOnce(): Boolean {
        val util = DexKit.loadClassFromCache(ForwardSendPicUtil) ?: return false
        val legacyCompress = util.declaredMethods.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.returnType == String::class.java &&
                it.parameterTypes.contentEquals(
                    arrayOf(Context::class.java, String::class.java, Int::class.java, Boolean::class.java)
                )
        } ?: util.declaredMethods.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.returnType == String::class.java &&
                it.parameterTypes.size >= 2 &&
                it.parameterTypes[0] == Context::class.java &&
                it.parameterTypes[1] == String::class.java
        }
        if (legacyCompress != null) {
            hookBeforeIfEnabled(legacyCompress) { param ->
                param.result = param.args[1] as String?
            }
            return true
        }

        val qqAppClass = Initiator.load("com.tencent.mobileqq.app.QQAppInterface") ?: return false
        val sendPicTo = util.declaredMethods.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(
                    arrayOf(
                        qqAppClass,
                        String::class.java,
                        Int::class.java,
                        String::class.java,
                        Int::class.java,
                        String::class.java,
                        Boolean::class.java,
                        Context::class.java,
                        Int::class.java,
                    )
                )
        } ?: return false

        val hookedOperator = hookCompressOperator()
        val hookedImageUtil = hookImageUtilCompress()
        if (!hookedOperator && !hookedImageUtil) {
            return false
        }

        XposedBridge.hookMethod(sendPicTo, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val path = if (isEnabled) (param.args.getOrNull(1) as? String).orEmpty() else ""
                val stack = activeOriginPaths.get() ?: ArrayDeque<String>().also { activeOriginPaths.set(it) }
                stack.addLast(path)
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                val stack = activeOriginPaths.get() ?: return
                if (stack.isNotEmpty()) stack.removeLast()
                if (stack.isEmpty()) activeOriginPaths.remove()
            }
        })
        return true
    }

    private fun currentOriginPath(): String? =
        activeOriginPaths.get()?.lastOrNull()?.takeIf { it.isNotEmpty() }

    private fun hookCompressOperator(): Boolean {
        val opClass = Initiator.load("com.tencent.mobileqq.pic.api.impl.CompressOperatorImpl") ?: return false
        val infoClass = Initiator.load("com.tencent.mobileqq.pic.CompressInfo") ?: return false
        val startMethod = opClass.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "start" &&
                it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(arrayOf(infoClass))
        } ?: return false
        val srcField = infoClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.name == "o" && it.type == String::class.java
        }?.apply { isAccessible = true } ?: return false
        val bizField = infoClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.name == "e" && it.type == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return false
        val flagField = infoClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.name == "D" && it.type == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return false
        val dstField = infoClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.name == "s" && it.type == String::class.java
        }?.apply { isAccessible = true } ?: return false

        hookBeforeIfEnabled(startMethod) { param ->
            val originPath = currentOriginPath() ?: return@hookBeforeIfEnabled
            val info = param.args.getOrNull(0) ?: return@hookBeforeIfEnabled
            if (srcField.get(info) == originPath &&
                bizField.getInt(info) == 1009 &&
                flagField.getBoolean(info)
            ) {
                dstField.set(info, originPath)
                param.result = true
            }
        }
        return true
    }

    private fun hookImageUtilCompress(): Boolean {
        val imageInfoClass = Initiator.load("com.tencent.mobileqq.activity.photo.ImageInfo") ?: return false
        val outField = runCatching { imageInfoClass.getField("m") }.getOrNull()
            ?.takeIf { !Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            ?.apply { isAccessible = true } ?: return false
        val expectedParams = arrayOf(
            Int::class.java,
            Context::class.java,
            String::class.java,
            String::class.java,
            Boolean::class.java,
            imageInfoClass,
            Int::class.java,
        )
        val candidates = listOf(
            Initiator.load("com.tencent.mobileqq.utils.ImageUtil") to "compressPic",
            Initiator.load("com.tencent.mobileqq.utils.ba") to "c",
        )
        var hooked = false
        for ((clz, methodName) in candidates) {
            val target = clz?.declaredMethods?.singleOrNull {
                Modifier.isStatic(it.modifiers) &&
                    it.name == methodName &&
                    it.returnType == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes.contentEquals(expectedParams)
            } ?: continue
            hookBeforeIfEnabled(target) { param ->
                val originPath = currentOriginPath() ?: return@hookBeforeIfEnabled
                if (param.args.getOrNull(2) != originPath) return@hookBeforeIfEnabled
                val imageInfo = param.args.getOrNull(5) ?: return@hookBeforeIfEnabled
                outField.set(imageInfo, originPath)
                param.result = true
            }
            hooked = true
        }
        return hooked
    }
}
