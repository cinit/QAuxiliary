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
package cc.ioctl.hook.ui.title

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import cc.ioctl.util.HookUtils
import cc.ioctl.util.HostInfo
import com.github.kyuubiran.ezxhelper.utils.getObjectAs
import com.github.kyuubiran.ezxhelper.utils.hookAfter
import com.github.kyuubiran.ezxhelper.utils.setViewZeroSize
import io.github.qauxv.util.xpcompat.XposedBridge
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.hostInfo
import io.github.qauxv.util.isTim
import io.github.qauxv.util.requireMinQQVersion
import java.lang.reflect.Field
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object RemoveDailySign : CommonSwitchFunctionHook("kr_remove_daily_sign") {

    override val name = "移除侧滑栏左上角打卡"
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.SLIDING_UI

    override val isAvailable: Boolean get() = !isTim()

    override fun initOnce(): Boolean {
        if (hostInfo.packageName != HostInfo.PACKAGE_NAME_QQ) return false
        var installed = false

        // QQ 9.1.70+ V3 侧滑栏导航栏
        Initiator.load("com.tencent.mobileqq.parts.QQSettingMeNavigationPartV3")?.let { part ->
            val onInitView = part.declaredMethods.singleOrNull {
                it.name == "onInitView" &&
                    it.returnType == Void.TYPE &&
                    it.parameterTypes.contentEquals(arrayOf(View::class.java))
            }
            val linearFields = part.declaredFields.filter {
                it.type == LinearLayout::class.java && !Modifier.isStatic(it.modifiers)
            }
            if (onInitView != null && linearFields.isNotEmpty()) {
                linearFields.forEach { it.isAccessible = true }
                HookUtils.hookAfterIfEnabled(this, onInitView) { param ->
                    val sign = linearFields.mapNotNull { it.get(param.thisObject) as? LinearLayout }
                        .singleOrNull {
                            it.childCount == 2 &&
                                it.getChildAt(0).javaClass.name == "com.tencent.image.URLImageView" &&
                                it.getChildAt(1) is TextView
                        }
                        ?: linearFields.singleOrNull { it.name == "i" }?.get(param.thisObject) as? LinearLayout
                        ?: return@hookAfterIfEnabled
                    val panel = sign.parent
                    if (panel is FrameLayout &&
                        panel.javaClass.name == "com.tencent.mobileqq.widget.RoundFrameLayout" &&
                        panel.childCount == 2 && panel.getChildAt(1) === sign &&
                        panel.getChildAt(0).javaClass.name == "com.tencent.qui.quiblurview.QQBlurViewWrapper"
                    ) {
                        // 9.3.55+ 胶囊背景为同级 QQBlurViewWrapper，隐藏直接圆角父层并保留外层定位锚点
                        panel.visibility = View.GONE
                    } else {
                        sign.setViewZeroSize()
                    }
                }
                installed = true
            }
        }

        val callback = HookUtils.afterIfEnabled(this) { param ->
            // em_drawer_sign_up
            val dailySignName = when {
                requireMinQQVersion(QQVersion.QQ_9_1_70) -> "k0" // 9.1.70
                requireMinQQVersion(QQVersion.QQ_9_1_50) -> "g0" // 9.1.50
                requireMinQQVersion(QQVersion.QQ_9_1_30) -> "c0" // 9.1.30 ~ 9.1.35
                requireMinQQVersion(QQVersion.QQ_9_0_90) -> "b0" // 9.0.90 ~ 9.1.25
                requireMinQQVersion(QQVersion.QQ_9_0_85) -> "d0" // 9.0.85
                requireMinQQVersion(QQVersion.QQ_9_0_35) -> "c0" // 9.0.35 ~ 9.0.81
                requireMinQQVersion(QQVersion.QQ_9_0_20) -> "a0" // 9.0.20 ~ 9.0.30
                requireMinQQVersion(QQVersion.QQ_9_0_0) -> "b0"  // 9.0.0 ~ 9.0.17
                requireMinQQVersion(QQVersion.QQ_8_9_90) -> "e0"
                requireMinQQVersion(QQVersion.QQ_8_9_88) -> "h0"
                requireMinQQVersion(QQVersion.QQ_8_9_70) -> "h0"
                requireMinQQVersion(QQVersion.QQ_8_9_68) -> "h0"
                requireMinQQVersion(QQVersion.QQ_8_9_28) -> "i0"
                requireMinQQVersion(QQVersion.QQ_8_9_25) -> "h0"
                // gap
                requireMinQQVersion(QQVersion.QQ_8_9_3) -> "d0"
                requireMinQQVersion(QQVersion.QQ_8_8_93) -> "c0"
                requireMinQQVersion(QQVersion.QQ_8_8_17) -> "O"
                requireMinQQVersion(QQVersion.QQ_8_8_11) -> "N"
                hostInfo.versionCode == QQVersion.QQ_8_6_0 -> "b"
                else -> "a"
            }
            param.thisObject.getObjectAs<LinearLayout>(dailySignName, LinearLayout::class.java).setViewZeroSize()
        }
        Initiator.load(
            if (requireMinQQVersion(QQVersion.QQ_8_9_90)) {
                "com.tencent.mobileqq.QQSettingMeView"
            } else if (requireMinQQVersion(QQVersion.QQ_8_9_25)) {
                "com.tencent.mobileqq.activity.QQSettingMeView"
            } else {
                "com.tencent.mobileqq.activity.QQSettingMe"
            }
        )?.let { legacyClass ->
            if (XposedBridge.hookAllConstructors(legacyClass, callback).isNotEmpty()) {
                installed = true
            }
        }
        // for NT QQ 8.9.68.11450
        val clazz = Initiator.load(
            if (requireMinQQVersion(QQVersion.QQ_8_9_90))
                "com.tencent.mobileqq.QQSettingMeViewV9"
            else "com.tencent.mobileqq.activity.QQSettingMeViewV9"
        )
        if (clazz != null) {
            val partType = clazz.declaredFields.firstOrNull { f ->
                val cz = f.type
                // private final com.tencent.mobileqq.bizParts.a F;
                if (cz.name.contains(
                        when {
                            requireMinQQVersion(QQVersion.QQ_8_9_90) -> "com.tencent.mobileqq.bizParts"
                            else -> "com.tencent.mobileqq.activity.qqsettingme.bizParts"
                        }
                    )
                ) {
                    cz.declaredFields.count { it.type == LinearLayout::class.java } > 2
                } else {
                    false
                }
            }?.type
            partType?.declaredMethods?.firstOrNull { it.name == "onInitView" }?.let { onInitView ->
                onInitView.hookAfter {
                    val fields = arrayListOf<Field>()
                    for (f in it.thisObject.javaClass.declaredFields) {
                        if (f.type == LinearLayout::class.java) {
                            fields.add(f)
                        }
                    }
                    // private LinearLayout g;
                    val target = fields.getOrNull(1) ?: return@hookAfter
                    it.thisObject.getObjectAs<LinearLayout>(target.name, LinearLayout::class.java).setViewZeroSize()
                }
                installed = true
            }
        }
        return installed
    }
}
