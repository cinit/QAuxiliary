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

package io.github.lifelikelemon.hook

import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.hostInfo
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireRangeQQVersion

@FunctionHookEntry
@UiItemAgentEntry
object CustomEmojiReaction : CommonSwitchFunctionHook() {
    override val name = "自选表情回应"
    override val description = "点按直接回应或取消回应，长按扩展表情收藏，收藏下方可搜索"
    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.MESSAGE_CATEGORY
    // 9.5.5 is the newest inspected build. QQ also gates the native menu on the server.
    override val isAvailable = requireRangeQQVersion(QQVersion.QQ_9_0_8, 17600L)

    override fun initOnce(): Boolean {
        if (!isAvailable) return false
        ReactionPicker.install(Initiator.getHostClassLoader(), hostInfo.application) { isEnabled }
        return true
    }
}
