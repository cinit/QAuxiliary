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
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.nakixii.hook

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import cc.ioctl.util.hookAfterIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireMinQQVersion
import java.lang.reflect.Method
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object FixSimpleUiInputBtnCenter : CommonSwitchFunctionHook() {

    private const val TAG_LISTENER = 0x7f716179

    override val name = "修复体验模式输入栏按钮居中"

    override val description = "修复体验模式下聊天输入栏语音、表情和加号按钮未相对输入框垂直居中的问题"

    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.CHAT_CATEGORY

    override val isAvailable: Boolean
        get() = requireMinQQVersion(QQVersion.QQ_8_9_63_BETA_11345) &&
            (Initiator.getHostClassLoader() == null || resolveTargetMethod() != null)

    private fun resolveTargetMethod(): Method? {
        val cls = Initiator.load("com.tencent.mobileqq.aio.input.simpleui.a") ?: return null
        return cls.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "handleUIState" &&
                it.parameterTypes.size == 1 &&
                it.returnType == Void.TYPE
        }
    }

    override fun initOnce(): Boolean {
        val handleMethod = resolveTargetMethod() ?: return false
        val updateStateClass = Initiator.load(
            "com.tencent.mobileqq.aio.input.simpleui.InputSimpleUIState\$UpdateSimpleUIState"
        ) ?: return false
        val enabledGetter = updateStateClass.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.isEmpty() &&
                it.returnType == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return false
        val containerFields = handleMethod.declaringClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && ViewGroup::class.java.isAssignableFrom(it.type)
        }.onEach { it.isAccessible = true }

        hookAfterIfEnabled(handleMethod) { param ->
            val state = param.args.getOrNull(0) ?: return@hookAfterIfEnabled
            if (!updateStateClass.isInstance(state)) return@hookAfterIfEnabled
            val holder = param.thisObject ?: return@hookAfterIfEnabled
            val container = containerFields.firstNotNullOfOrNull { f ->
                val vg = f.get(holder) as? ViewGroup ?: return@firstNotNullOfOrNull null
                if (findDirectEditText(vg) != null) vg else null
            } ?: return@hookAfterIfEnabled
            if (enabledGetter.invoke(state) == true) {
                attachCenterListener(container)
                alignSimpleUiButtons(container)
            } else {
                detachCenterListener(container)
            }
        }
        return true
    }

    private fun attachCenterListener(container: ViewGroup) {
        if (container.getTag(TAG_LISTENER) != null) return
        val listener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (isEnabled && v is ViewGroup) {
                alignSimpleUiButtons(v)
            }
        }
        container.setTag(TAG_LISTENER, listener)
        container.addOnLayoutChangeListener(listener)
    }

    private fun detachCenterListener(container: ViewGroup) {
        val listener = container.getTag(TAG_LISTENER) as? View.OnLayoutChangeListener ?: return
        container.removeOnLayoutChangeListener(listener)
        container.setTag(TAG_LISTENER, null)
    }

    private fun alignSimpleUiButtons(container: ViewGroup) {
        val editText = findDirectEditText(container) ?: return
        val editHeight = editText.height
        if (editHeight <= 0 || container.height <= 0) return

        val baseHeight = resolveSingleLineBaseHeight(editText, editHeight)
        val editBottomInset = ((container.height - container.paddingBottom) - editText.bottom).coerceAtLeast(0)

        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val target: View
            val iconBtn: ImageButton
            val outerBottomMargin: Int
            when {
                child is ImageButton -> {
                    target = child
                    iconBtn = child
                    outerBottomMargin = 0
                }
                child is FrameLayout && child.childCount > 0 -> {
                    val found = findDirectChildWithImageButton(child) ?: continue
                    target = found.first
                    iconBtn = found.second
                    outerBottomMargin = (child.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
                }
                else -> continue
            }
            val iconHeight = iconBtn.height.takeIf { it > 0 } ?: iconBtn.layoutParams?.height ?: continue
            if (iconHeight <= 0) continue
            val centerOffset = ((baseHeight - iconHeight) / 2).coerceAtLeast(0)
            val targetMargin = (editBottomInset - outerBottomMargin + centerOffset).coerceAtLeast(0)
            updateBottomMargin(target, targetMargin)
        }
    }

    private fun resolveSingleLineBaseHeight(editText: EditText, editHeight: Int): Int {
        val symmetricPadding = minOf(editText.paddingTop, editText.paddingBottom).coerceAtLeast(0) * 2
        val singleLineTextHeight = if (editText.lineHeight > 0) editText.lineHeight + symmetricPadding else 0
        val singleLineHeight = maxOf(editText.minimumHeight, editText.minHeight, singleLineTextHeight)
        return if (singleLineHeight > 0) singleLineHeight.coerceAtMost(editHeight) else editHeight
    }

    private fun findDirectChildWithImageButton(container: FrameLayout): Pair<View, ImageButton>? {
        for (i in 0 until container.childCount) {
            val directChild = container.getChildAt(i)
            val innerBtn = findFirstImageButton(directChild)
            if (innerBtn != null) return directChild to innerBtn
        }
        return null
    }

    private fun updateBottomMargin(view: View, targetMargin: Int) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.bottomMargin != targetMargin) {
            lp.bottomMargin = targetMargin
            view.post { view.requestLayout() }
        }
    }

    private fun findDirectEditText(container: ViewGroup): EditText? {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child is EditText) return child
        }
        return null
    }

    private fun findFirstImageButton(view: View): ImageButton? {
        if (view is ImageButton) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val hit = findFirstImageButton(view.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }
}
