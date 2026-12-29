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

import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.dexkit.AIOPinnedEmojiUseCase_GetPinnedEmojis
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.requireMinQQVersion

@FunctionHookEntry
@UiItemAgentEntry
object HidePinnedEmojiReaction : CommonSwitchFunctionHook(
    targets = arrayOf(AIOPinnedEmojiUseCase_GetPinnedEmojis)
) {

    override val name = "隐藏消息引导表情回应"

    override val description = "隐藏群图片等消息下方无人点击却自动出现的推荐表情回应，保留真实表情回应"

    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.UI_CHAT_MSG

    override val isAvailable: Boolean
        get() = requireMinQQVersion(QQVersion.QQ_9_1_0)

    override fun initOnce(): Boolean {
        val method = DexKit.loadMethodFromCache(AIOPinnedEmojiUseCase_GetPinnedEmojis) ?: return false
        hookBeforeIfEnabled(method) { param ->
            param.result = emptyList<Any>()
        }
        return true
    }
}
