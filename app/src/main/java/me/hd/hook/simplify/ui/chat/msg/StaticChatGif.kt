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

package me.hd.hook.simplify.ui.chat.msg

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireMinQQVersion
import me.hd.util.hookBeforeIfEnabled
import me.hd.util.name
import me.hd.util.parameters
import me.hd.util.returnType
import me.hd.util.singleMethod
import me.hd.util.toHostClass

@FunctionHookEntry
@UiItemAgentEntry
object StaticChatGif : CommonSwitchFunctionHook() {
    override val name = "静态显示聊天 GIF"
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.UI_CHAT_MSG
    override val isAvailable = requireMinQQVersion(QQVersion.QQ_9_0_0)

    override fun initOnce(): Boolean {
        val optionClass = "com.tencent.libra.request.Option".toHostClass()
        val getParent = optionClass.getMethod("getParentOption")
        val getTarget = optionClass.getMethod("getTargetView")
        val gifClass = "com.tencent.libra.extension.gif.GifDrawable".toHostClass()
        val copyFrame = gifClass.singleMethod { parameters() && returnType == Bitmap::class.java }
        val chatViewClass = "com.tencent.mobileqq.qqui.widget.RoundBubbleImageView".toHostClass()
        "com.tencent.libra.LibraPicLoader".toHostClass().singleMethod {
            returnType(Void.TYPE) &&
                name("showInMain") &&
                parameters(optionClass, Drawable::class.java, Boolean::class.java)
        }.hookBeforeIfEnabled(this) { param ->
            val drawable = param.args[1] as? Drawable ?: return@hookBeforeIfEnabled
            if (!gifClass.isInstance(drawable)) return@hookBeforeIfEnabled
            val option = param.args[0] ?: return@hookBeforeIfEnabled
            val target = getTarget.invoke(getParent.invoke(option) ?: option) as? ImageView ?: return@hookBeforeIfEnabled
            if (!chatViewClass.isInstance(target)) return@hookBeforeIfEnabled
            param.args[1] = null
            val frame = copyFrame.invoke(drawable) as? Bitmap ?: return@hookBeforeIfEnabled
            if (frame.isRecycled) return@hookBeforeIfEnabled
            val width = drawable.intrinsicWidth
            val height = drawable.intrinsicHeight
            param.args[1] = object : BitmapDrawable(target.resources, frame) {
                override fun getIntrinsicWidth() = width
                override fun getIntrinsicHeight() = height
            }.apply {
                alpha = drawable.alpha
                colorFilter = drawable.colorFilter
            }
        }
        return true
    }
}
