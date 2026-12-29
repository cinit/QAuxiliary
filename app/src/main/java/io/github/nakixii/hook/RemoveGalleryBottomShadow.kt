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

import android.graphics.drawable.GradientDrawable
import android.view.View
import cc.ioctl.util.hookAfterIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.SyncUtils
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object RemoveGalleryBottomShadow : CommonSwitchFunctionHook(
    targetProc = SyncUtils.PROC_MAIN or SyncUtils.PROC_PEAK
) {
    override val name = "去除查看图片下方阴影"
    override val description = "去除查看图片界面底部的黑色渐变阴影遮罩"
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.CHAT_OTHER
    override val isAvailable: Boolean
        get() = Initiator.getHostClassLoader() == null || resolveTarget() != null

    private fun resolveTarget(): Pair<Method, Field>? {
        val sectionClass = Initiator.load("com.tencent.richframework.gallery.section.QQLayerCommonBottomMaskSection")
            ?: return null
        val onInitView = sectionClass.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "onInitView" &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.contentEquals(arrayOf(View::class.java))
        } ?: return null
        val bottomMaskField = sectionClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "mBottomMask" &&
                it.type == View::class.java
        }?.apply { isAccessible = true } ?: return null
        return onInitView to bottomMaskField
    }

    override fun initOnce(): Boolean {
        val (onInitView, bottomMaskField) = resolveTarget() ?: return false
        hookAfterIfEnabled(onInitView) { param ->
            val maskView = bottomMaskField.get(param.thisObject) as? View ?: return@hookAfterIfEnabled
            if (maskView.javaClass == View::class.java && maskView.background is GradientDrawable) {
                maskView.background = null
            }
        }
        return true
    }
}
