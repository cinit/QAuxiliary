/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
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
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>
 */

package io.github.nakixii.hook

import android.content.Context
import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.dexkit.GroupFileAdVM_LoadAd
import io.github.qauxv.util.requireMinQQVersion
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object HidePageBottomAd : CommonSwitchFunctionHook(
    targets = arrayOf(GroupFileAdVM_LoadAd)
) {

    private val GDT_BANNER_CLASSES = arrayOf(
        "com.tencent.gdtad.api.banner.GdtBannerAd",
        "com.tencent.gdtad.api.banner.GdtBannerAdKuikly",
    )

    private val VAS_AD_REQUEST_METHODS = setOf(
        "requestAd",
        "requestRecommendAd",
        "requestRecommendAdV2",
        "startAsyncCardAdRequest",
    )

    override val name = "隐藏页面底部广告"

    override val description = "隐藏群文件及其他页面底部的横幅与推荐广告"

    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.UI_MISC

    override val isAvailable: Boolean
        get() = requireMinQQVersion(QQVersion.QQ_9_1_0)

    override fun initOnce(): Boolean {
        var hooked = false

        DexKit.loadMethodFromCache(GroupFileAdVM_LoadAd)?.let { method ->
            hookBeforeIfEnabled(method) { param ->
                param.result = null
            }
            hooked = true
        }

        for (className in GDT_BANNER_CLASSES) {
            val clazz = Initiator.load(className) ?: continue
            clazz.declaredMethods.forEach { method ->
                if (Modifier.isStatic(method.modifiers)) return@forEach
                when {
                    method.name == "getErrorCode" &&
                        method.parameterTypes.size == 4 &&
                        method.returnType == Int::class.javaPrimitiveType -> {
                        hookBeforeIfEnabled(method) { param ->
                            param.result = 1
                        }
                        hooked = true
                    }
                    method.name == "render" &&
                        method.parameterTypes.size == 3 &&
                        method.parameterTypes[0] == Context::class.java -> {
                        hookBeforeIfEnabled(method) { param ->
                            param.result = null
                        }
                        hooked = true
                    }
                }
            }
        }

        Initiator.load("com.tencent.mobileqq.vas.adv.api.impl.VasAdvApiImpl")
            ?.declaredMethods
            ?.forEach { method ->
                if (!Modifier.isStatic(method.modifiers) &&
                    method.returnType == Void.TYPE &&
                    method.name in VAS_AD_REQUEST_METHODS
                ) {
                    hookBeforeIfEnabled(method) { param ->
                        param.result = null
                    }
                    hooked = true
                }
            }

        return hooked
    }
}
