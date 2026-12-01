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

package cc.ioctl.hook.ui.title

import android.os.Message
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import me.hd.util.hookBeforeIfEnabled
import me.hd.util.isPublic
import me.hd.util.isStatic
import me.hd.util.name
import me.hd.util.parameterCount
import me.hd.util.parameters
import me.hd.util.returnType
import me.hd.util.singleMethod
import me.hd.util.toHostClass

@FunctionHookEntry
@UiItemAgentEntry
object RemoveQbossAD : CommonSwitchFunctionHook(key = "kr_remove_qboss_ad") {
    override val name = "移除消息列表顶栏横幅广告"
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.MAIN_UI_TITLE

    override fun initOnce(): Boolean {
        "cooperation.vip.qqbanner.manager.VasADBannerManager".toHostClass()
            .singleMethod {
                isPublic && !isStatic &&
                    returnType(Boolean::class.java) &&
                    parameterCount(0)
            }.hookBeforeIfEnabled(this) { param ->
                param.result = false
            }
        "com.tencent.mobileqq.activity.recent.bannerprocessor.RenewalsBannerProcessor".toHostClass()
            .singleMethod {
                returnType(Void.TYPE) &&
                    name("onMessage") &&
                    parameters(Message::class.java, Long::class.java, Boolean::class.java)
            }.hookBeforeIfEnabled(this) { param ->
                param.result = null
            }
        return true
    }
}
