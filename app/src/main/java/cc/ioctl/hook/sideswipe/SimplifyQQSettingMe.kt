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
package cc.ioctl.hook.sideswipe

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.forEach
import androidx.core.view.forEachIndexed
import androidx.core.view.get
import androidx.core.view.size
import cc.ioctl.util.HookUtils
import com.github.kyuubiran.ezxhelper.utils.findAllMethods
import com.github.kyuubiran.ezxhelper.utils.findMethod
import com.github.kyuubiran.ezxhelper.utils.getStaticObjectOrNull
import com.github.kyuubiran.ezxhelper.utils.hookAfter
import com.github.kyuubiran.ezxhelper.utils.hookReturnConstant
import com.github.kyuubiran.ezxhelper.utils.paramCount
import com.github.kyuubiran.ezxhelper.utils.setViewZeroSize
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.tlb.ConfigTable
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.Log
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.QQVersion.*
import io.github.qauxv.util.dexkit.DexKit
import io.github.qauxv.util.dexkit.QQSettingMeABTestHelper_isZPlanExpGroup_New
import io.github.qauxv.util.dexkit.QQSettingMeABTestHelper_isZplanExpGroup_Old
import io.github.qauxv.util.dexkit.QQ_SETTING_ME_CONFIG_CLASS
import io.github.qauxv.util.hostInfo
import io.github.qauxv.util.requireMinQQVersion
import io.github.qauxv.util.xpcompat.XC_MethodReplacement
import io.github.qauxv.util.xpcompat.XposedBridge
import xyz.nextalone.base.MultiItemDelayableHook
import xyz.nextalone.util.*
import java.lang.reflect.Array
import java.lang.reflect.Modifier
import java.util.SortedMap
import io.github.qauxv.util.PlayQQVersion
import io.github.qauxv.util.requireRangePlayQQVersion

private fun isV3DrawerOnly(): Boolean {
    if (!requireMinQQVersion(QQ_8_9_90)) return false
    if (Initiator.getHostClassLoader() == null) return false
    return Initiator.load("com.tencent.mobileqq.QQSettingMeView") == null &&
        Initiator.load("com.tencent.mobileqq.parts.QQSettingMeMenuPanelPartV3") != null
}

//侧滑栏精简
@FunctionHookEntry
@UiItemAgentEntry
object SimplifyQQSettingMe :
    MultiItemDelayableHook(
        "SimplifyQQSettingMe",
        targets = if (isV3DrawerOnly()) {
            arrayOf(QQSettingMeABTestHelper_isZPlanExpGroup_New)
        } else {
            arrayOf(
                QQ_SETTING_ME_CONFIG_CLASS,
                QQSettingMeABTestHelper_isZPlanExpGroup_New,
                QQSettingMeABTestHelper_isZplanExpGroup_Old,
            )
        }
    ) {

    const val MidContentName = "SimplifyQQSettingMe::MidContentName"

    override val preferenceTitle: String = "侧滑栏精简"
    override val description: String = "可能需要重启 QQ 后生效"
    override val allItems = setOf<String>()
    override val uiItemLocation = FunctionEntryRouter.Locations.Simplify.SLIDING_UI
    override val isAvailable = requireMinQQVersion(QQ_8_4_1) || requireRangePlayQQVersion(PlayQQVersion.PlayQQ_8_2_11, PlayQQVersion.PlayQQ_8_2_11)
    override val enableCustom = false

    //Form 8.4.1
    //Body = [0,1,0,0,0,1,4] || [0,1,0,0,0,1,4,0]
    override var items: MutableList<String> = mutableListOf(
        "夜间模式",            //夜间模式 [0,1,0,0,0,1,6,1]
        "登录达人",          //登录达人 [0,1,0,0,0,1,6,2]
        "当前温度",         //当前温度 [0,1,0,0,0,1,6,3]
        "开播啦鹅",         //开播啦鹅 [0,1,0,0,0,1,4,0,1] || [0,1,0,0,0,1,4,0,1,1,1] || d_qq_shopping 大概?
        "我的小世界",        //我的小世界 [0,1,0,0,0,1,4,0,2] || [0,1,0,0,0,1,4,0,1,2,1] || d_smallworld
        "开通会员",         //开通会员 [0,1,0,0,0,1,4,0,3] || [0,1,0,0,0,1,4,0,1,3,1] || d_vip_identity
        "我的钱包",         //我的钱包 [0,1,0,0,0,1,4,0,4] || [0,1,0,0,0,1,4,0,1,4,1] || d_qqwallet
        "个性装扮",         //个性装扮 [0,1,0,0,0,1,4,0,5] || [0,1,0,0,0,1,4,0,1,5,1] || d_decoration
        "情侣空间",         //情侣空间 [0,1,0,0,0,1,4,0,6] || [0,1,0,0,0,1,4,0,1,6,1] || d_lovespace
        "我的收藏",         //我的收藏 [0,1,0,0,0,1,4,0,7] || [0,1,0,0,0,1,4,0,1,7,1] || d_favorite
        "我的相册",         //我的相册 [0,1,0,0,0,1,4,0,8] || [0,1,0,0,0,1,4,0,1,8,1] || d_album
        "我的文件",         //我的文件 [0,1,0,0,0,1,4,0,9] || [0,1,0,0,0,1,4,0,1,9,1] || d_document
        "我的日程",         //我的日程 [0,1,0,0,0,1,4,0,10] || [0,1,0,0,0,1,4,0,1,10,1] || 未知，可能已被移除
        "我的视频",         //我的视频 [0,1,0,0,0,1,4,0,11] || [0,1,0,0,0,1,4,0,1,11,1] || d_video
        "小游戏",          //小游戏 [0,1,0,0,0,1,4,0,12] || [0,1,0,0,0,1,4,0,1,12,1] || d_minigame
        "腾讯文档",         //腾讯文档 [0,1,0,0,0,1,4,0,13] || [0,1,0,0,0,1,4,0,1,13,1] || d_tencent_document
        "每日打卡",         //每日打卡 [0,1,0,0,0,1,4,0,14] || [0,1,0,0,0,1,4,0,1,14,1]
        "王卡免流量特权",   //开通王卡 [0,1,0,0,0,1,4,0,15] || [0,1,0,0,0,1,4,0,1,15,1] || d_vip_card
        "厘米秀", // d_cmshow
        "超级QQ秀", // d_zplan
        "游戏", // d_my_game
        "下拉形象展示",
        "等级",
        "亲密空间",
        "财富小金库",
    )

    var items2Hide: MutableMap<String, String> = mutableMapOf(
        Pair("开播啦鹅", "d_qq_shopping"),       //开播啦鹅 [0,1,0,0,0,1,4,0,1] || [0,1,0,0,0,1,4,0,1,1,1] || d_qq_shopping 大概?
        Pair("我的小世界", "d_smallworld"),        //我的小世界 [0,1,0,0,0,1,4,0,2] || [0,1,0,0,0,1,4,0,1,2,1] || d_smallworld
        Pair("开通会员", "d_vip_identity"),       //开通会员 [0,1,0,0,0,1,4,0,3] || [0,1,0,0,0,1,4,0,1,3,1] || d_vip_identity
        Pair("我的钱包", "d_qqwallet"),        //我的钱包 [0,1,0,0,0,1,4,0,4] || [0,1,0,0,0,1,4,0,1,4,1] || d_qqwallet
        Pair("个性装扮", "d_decoration"),        //个性装扮 [0,1,0,0,0,1,4,0,5] || [0,1,0,0,0,1,4,0,1,5,1] || d_decoration
        Pair("情侣空间", "d_lovespace"),    //情侣空间 [0,1,0,0,0,1,4,0,6] || [0,1,0,0,0,1,4,0,1,6,1] || d_lovespace
        Pair("我的收藏", "d_favorite"),     //我的收藏 [0,1,0,0,0,1,4,0,7] || [0,1,0,0,0,1,4,0,1,7,1] || d_favorite
        Pair("我的相册", "d_album"),     //我的相册 [0,1,0,0,0,1,4,0,8] || [0,1,0,0,0,1,4,0,1,8,1] || d_album
        Pair("我的文件", "d_document"),     //我的文件 [0,1,0,0,0,1,4,0,9] || [0,1,0,0,0,1,4,0,1,9,1] || d_document
        Pair("我的视频", "d_video"),        //我的视频 [0,1,0,0,0,1,4,0,11] || [0,1,0,0,0,1,4,0,1,11,1] || d_video
        Pair("小游戏", "d_minigame"),    //小游戏 [0,1,0,0,0,1,4,0,12] || [0,1,0,0,0,1,4,0,1,12,1] || d_minigame
        Pair("腾讯文档", "d_tencent_document"),     //腾讯文档 [0,1,0,0,0,1,4,0,13] || [0,1,0,0,0,1,4,0,1,13,1] || d_tencent_document
        Pair("王卡免流量特权", "d_vip_card"),   //开通王卡 [0,1,0,0,0,1,4,0,15] || [0,1,0,0,0,1,4,0,1,15,1] || d_vip_card
        Pair("厘米秀", "d_cmshow"),  // d_cmshow
        Pair("超级QQ秀", "d_zplan"), // d_zplan
        Pair("游戏", "d_my_game"),
        Pair("亲密空间", "d_intimate_space"),
        Pair("财富小金库", "d_financial"),
    )

    private val keyWords: SortedMap<String, String> = sortedMapOf(
        "级" to "等级",
        "间" to "夜间模式",
        "等级" to "登录达人",
        "达" to "登录达人",
        "天" to "登录达人",
        "播" to "开播啦鹅",
        "世界" to "我的小世界",
        "会员" to "开通会员",
        "vip" to "开通会员",
        "VIP" to "开通会员",
        "钱包" to "我的钱包",
        "装扮" to "个性装扮",
        "情侣" to "情侣空间",
        "相册" to "我的相册",
        "收藏" to "我的收藏",
        "文件" to "我的文件",
        "日程" to "我的日程",
        "视频" to "我的视频",
        "文档" to "腾讯文档",
        "打卡" to "每日打卡",
        "王卡" to "王卡免流量特权",
        "流量" to "王卡免流量特权",
        "送12个月" to "王卡免流量特权",
        "厘米" to "厘米秀",
        "亲密空间" to "亲密空间",
        "财富" to "财富小金库",
    )

    @Throws(Exception::class)
    override fun initOnce() = throwOrTrue {
        hookV3Menu()
        hookV3Footer()
        hookLegacy()

        // 关闭下拉形象展示abtest开关
        if (activeItems.contains("下拉形象展示")) {
            val target = if (requireMinQQVersion(QQ_9_0_20)) {
                QQSettingMeABTestHelper_isZPlanExpGroup_New
            } else {
                QQSettingMeABTestHelper_isZplanExpGroup_Old
            }
            DexKit.loadMethodFromCache(target)?.hookReturnConstant(false)
        }
    }

    private fun hookV3Footer() {
        hookV3FooterItem("com.tencent.mobileqq.widget.WeatherSettingItem", "当前温度")
        hookV3FooterItem("com.tencent.mobileqq.widget.NightModeSettingItem", "夜间模式")
    }

    private fun hookV3FooterItem(className: String, optionName: String) {
        val itemClass = Initiator.load(className) ?: return
        val getRootView = itemClass.methods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.declaringClass != Any::class.java &&
                it.parameterTypes.isEmpty() &&
                it.returnType == View::class.java
        } ?: return

        fun hideFooterView(view: View) {
            if (!activeItems.contains(optionName)) return
            val parent = view.parent as? ViewGroup
            if (parent != null && parent.childCount == 1 && parent.getChildAt(0) === view) {
                parent.visibility = View.GONE
            } else {
                view.visibility = View.GONE
            }
        }

        HookUtils.hookAfterIfEnabled(this, getRootView) { param ->
            if (!itemClass.isInstance(param.thisObject)) return@hookAfterIfEnabled
            if (!activeItems.contains(optionName)) return@hookAfterIfEnabled
            val view = param.result as? View ?: return@hookAfterIfEnabled
            hideFooterView(view)
            if (view.getTag(0x7f716178) != true) {
                view.setTag(0x7f716178, true)
                view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        hideFooterView(v)
                    }

                    override fun onViewDetachedFromWindow(v: View) = Unit
                })
            }
        }
    }

    private fun hookV3Menu() {
        val beanClass = Initiator.load("com.tencent.mobileqq.activity.qqsettingme.config.QQSettingMeBizBean") ?: return
        val configClass = Initiator.load("com.tencent.mobileqq.activity.qqsettingme.config.QQSettingMeMenuConfigBeanV3") ?: return
        val panelClass = Initiator.load("com.tencent.mobileqq.parts.QQSettingMeMenuPanelPartV3") ?: return
        val getBizId = kotlin.runCatching { beanClass.getMethod("n") }.getOrNull()
            ?.takeIf { it.parameterTypes.isEmpty() && it.returnType == String::class.java } ?: return

        fun hiddenBizIds(): Set<String> = activeItems.mapNotNull { items2Hide[it] }.toSet()

        // 默认菜单：()[[QQSettingMeBizBean
        configClass.declaredMethods.singleOrNull {
            it.isPublic &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.isEmpty() &&
                it.returnType.componentType?.componentType == beanClass
        }?.let { defaultMenuMethod ->
            HookUtils.hookAfterIfEnabled(this, defaultMenuMethod) { param ->
                val rawGroups = param.result ?: return@hookAfterIfEnabled
                val hidden = hiddenBizIds()
                if (hidden.isEmpty()) return@hookAfterIfEnabled
                val filteredGroups = mutableListOf<Any?>()
                var changed = false
                for (g in 0 until Array.getLength(rawGroups)) {
                    val rawGroup = Array.get(rawGroups, g)
                    if (rawGroup == null) {
                        filteredGroups.add(null)
                        continue
                    }
                    val groupLen = Array.getLength(rawGroup)
                    val kept = mutableListOf<Any?>()
                    for (i in 0 until groupLen) {
                        val item = Array.get(rawGroup, i)
                        val itemId = item?.let { kotlin.runCatching { getBizId.invoke(it) as? String }.getOrNull() }
                        if (itemId == null || itemId !in hidden) {
                            kept.add(item)
                        } else {
                            changed = true
                        }
                    }
                    if (kept.size == groupLen) {
                        filteredGroups.add(rawGroup)
                    } else if (kept.isNotEmpty()) {
                        val groupArr = Array.newInstance(beanClass, kept.size)
                        for (i in kept.indices) {
                            Array.set(groupArr, i, kept[i])
                        }
                        filteredGroups.add(groupArr)
                    }
                }
                if (changed) {
                    val out = Array.newInstance(defaultMenuMethod.returnType.componentType!!, filteredGroups.size)
                    for (i in filteredGroups.indices) {
                        Array.set(out, i, filteredGroups[i])
                    }
                    param.result = out
                }
            }
        }

        // 下发菜单：private (List):ArrayList
        panelClass.declaredMethods.singleOrNull {
            Modifier.isPrivate(it.modifiers) &&
                !Modifier.isStatic(it.modifiers) &&
                it.parameterTypes.contentEquals(arrayOf(List::class.java)) &&
                it.returnType == ArrayList::class.java
        }?.let { convertMethod ->
            HookUtils.hookBeforeIfEnabled(this, convertMethod) { param ->
                val rawGroups = param.args[0] as? List<*> ?: return@hookBeforeIfEnabled
                val hidden = hiddenBizIds()
                if (hidden.isEmpty()) return@hookBeforeIfEnabled
                val filteredGroups = ArrayList<List<Any?>>(rawGroups.size)
                var changed = false
                for (groupObj in rawGroups) {
                    val group = groupObj as? List<*> ?: return@hookBeforeIfEnabled
                    val kept = ArrayList<Any?>(group.size)
                    for (item in group) {
                        if (item != null && beanClass.isInstance(item)) {
                            val itemId = kotlin.runCatching { getBizId.invoke(item) as? String }.getOrNull()
                            if (itemId != null && itemId in hidden) {
                                changed = true
                                continue
                            }
                        }
                        kept.add(item)
                    }
                    if (kept.isNotEmpty() || group.isEmpty()) {
                        filteredGroups.add(kept)
                    }
                }
                if (changed) {
                    param.args[0] = filteredGroups
                }
            }
        }
    }

    private fun hookLegacy() {
        val kQQSettingMeView = Initiator.load(
            if (requireMinQQVersion(QQVersion.QQ_8_9_90)) "com.tencent.mobileqq.QQSettingMeView"
            else if (requireMinQQVersion(QQVersion.QQ_8_9_25)) "com.tencent.mobileqq.activity.QQSettingMeView"
            else "com.tencent.mobileqq.activity.QQSettingMe"
        ) ?: return
        XposedBridge.hookAllConstructors(kQQSettingMeView, HookUtils.afterIfEnabled(this) { param ->
            //中间部分(QQ会员 我的钱包等)
            val midContentName = ConfigTable.getConfig<String>(MidContentName)
            val midContentListLayout = if (requireMinQQVersion(QQ_9_0_85)) {
                param.thisObject::class.java.declaredFields.firstOrNull {
                    it.modifiers and (Modifier.STATIC or Modifier.FINAL or Modifier.PRIVATE) == Modifier.PRIVATE
                        && it.type == LinearLayout::class.java
                }?.let {
                    it.isAccessible = true
                    it.get(param.thisObject) as LinearLayout?
                }
            } else if (requireMinQQVersion(QQ_8_6_5)) {
                param.thisObject.get(midContentName, LinearLayout::class.java)
            } else {
                param.thisObject.get(midContentName, View::class.java) as LinearLayout
            }
            val midRemovedList: MutableList<Int> = mutableListOf()
            midContentListLayout?.forEach {
                val child = it as LinearLayout
                val tv = (if (child.size == 1) {
                    (child[0] as LinearLayout)[1]
                } else if (requireMinQQVersion(QQ_9_0_20) && child.size > 2) {
                    child[2]
                } else {
                    child[1]
                }) as TextView
                val text = tv.text.toString()
                if (stringHit(text)) {
                    midRemovedList.add(midContentListLayout.indexOfChild(child))
                }
            }
            midRemovedList.sorted().forEachIndexed { index, i ->
                if (requireMinQQVersion(QQ_8_8_11)) {
                    midContentListLayout?.removeViewAt(i - index)
                } else {
                    midContentListLayout?.getChildAt(i)?.hide()
                }
            }
            //底端部分 设置 夜间模式 达人 等
            val vg = param.args.last()
            val id = "${hostInfo.packageName}.R\$id".clazz?.getStaticObjectOrNull("drawer_bottom_container")
            val underSettingsLayout = if (id is Int && vg is ViewGroup) {
                vg.findViewById(id)
            } else if (requireMinQQVersion(QQ_8_6_5)) {
                val parent = midContentListLayout?.parent?.parent as ViewGroup?
                var ret: LinearLayout? = null
                parent?.forEach {
                    if (it is LinearLayout && it[0] is LinearLayout) {
                        ret = it
                    }
                }
                ret
            } else {
                val underSettingsName = if (requireMinQQVersion(QQ_8_6_0)) "l" else "h"
                param.thisObject.get(underSettingsName, View::class.java) as? LinearLayout
            }
            val correctUSLayout: LinearLayout? =
                if (requireMinQQVersion(QQ_8_9_23)) {
                    (underSettingsLayout as LinearLayout?)?.get(0) as LinearLayout?
                } else {
                    underSettingsLayout
                }
            correctUSLayout?.forEachIndexed { i, v ->
                val tv = (v as LinearLayout)[1] as TextView
                val text = tv.text
                if (stringHit(text.toString()) || i == 3 && activeItems.contains("当前温度")) {
                    v.setViewZeroSize()
                }
            }
        })

        XposedBridge.hookAllMethods(ViewTreeObserver::class.java, "dispatchOnGlobalLayout", object : XC_MethodReplacement() {
            override fun replaceHookedMethod(param: MethodHookParam) {
                try {
                    XposedBridge.invokeOriginalMethod(param.method, param.thisObject, param.args)
                } catch (e: Exception) {
                    if (e.stackTraceToString().contains("QQSettingMe")) {
                        Log.d("SimplifyQQSettingMe: have prevented crash")
                    } else {
                        throw e
                    }
                }
            }
        })

        // for NT QQ 8.9.68.11450
        val clazz = Initiator.load(
            if (requireMinQQVersion(QQ_9_0_20)) "com.tencent.mobileqq.ab"
            else if (requireMinQQVersion(QQVersion.QQ_8_9_88)) "com.tencent.mobileqq.QQSettingMeViewV9"
            else "com.tencent.mobileqq.activity.QQSettingMeViewV9"
        )

        // 转化为View之前删除数据
        if (requireMinQQVersion(QQVersion.QQ_8_9_90)) {
            val m = DexKit.loadClassFromCache(QQ_SETTING_ME_CONFIG_CLASS)?.declaredMethods
                ?.firstOrNull { it.isPublic && it.returnType.componentType?.simpleName == "QQSettingMeBizBean" }
            m?.hookAfter { param ->
                val qqSettingMeBizBeanArray = param.result
                val cSettingMeBizBean = qqSettingMeBizBeanArray::class.java.componentType!!
                // 先初始化一个可变列表
                val purifiedList = mutableListOf<Any>()
                // 遍历这个数组
                for (i in 0 until Array.getLength(param.result) - 1) {
                    // 获取单个QQSettingMeBizBean
                    val item = Array.get(qqSettingMeBizBeanArray, i)!!
                    val itemId: String? = (item.get(String::class.java)
                        ?: (item::class.java.getMethod("n").invoke(item))) as String?
                    // 获取需要被删掉的列表  ( 超级QQ秀直接删除有bug[空指针(QQ你怎么不校验一下，哭)]，应该在View里面隐藏
                    // 更新：9.0.20可以直接移除
                    val del = items2Hide.filter { activeItems.contains(it.key) }.values.toMutableList()
                        .apply { if (!requireMinQQVersion(QQVersion.QQ_9_0_20)) remove("d_zplan") }
                    // 如果不为需要删除的，就添加到返回列表
                    if (itemId == null || !del.contains(itemId)) {
                        purifiedList.add(item)
                    }
                }
                val returnArray = Array.newInstance(cSettingMeBizBean, purifiedList.size)
                for (i in purifiedList.indices) {
                    Array.set(returnArray, i, purifiedList[i])
                }
                param.result = returnArray
            }
        }

        // QQ 9.0.80 在xml布局中固定了14个item，这里将上面步骤完成后还未初始化的item隐藏
        if (requireMinQQVersion(QQVersion.QQ_9_0_80)) {
            "com.tencent.mobileqq.bizParts.QQSettingMeMenuPanelPart".clazz?.method("onInitView")?.hookAfter { param ->
                val parent = param.thisObject.javaClass.declaredFields.lastOrNull {
                    it.type == ViewGroup::class.java
                }?.let {
                    it.isAccessible = true
                    it.get(param.thisObject)
                } as? ViewGroup ?: return@hookAfter
                parent.children.forEach {
                    if (!it.isClickable) it.setViewZeroSize()
                }
            }
        }

        if (requireMinQQVersion(QQVersion.QQ_9_0_0)) {
            // View层隐藏超级QQ秀  （到这里应该只需要处理 超级QQ秀 了
            // 9.0.20起此段代码无效果，且该版本起超级QQ秀可以在上面移除，所以不再执行
            if (clazz != null && !requireMinQQVersion(QQVersion.QQ_9_0_20)) {
                val cz = clazz.superclass.superclass
                val m = cz.findMethod { returnType == View::class.java && paramCount == 1 && parameterTypes[0] == String::class.java }
                m.hookAfter {
                    for (activeItem in activeItems) {
                        if (items2Hide[activeItem] == it.args[0]) {
                            if (it.result != null) {
                                val view = it.result as View
                                view.setViewZeroSize()
                            }
                        }
                    }
                }
            }
        } else {
            clazz?.findAllMethods { paramCount == 1 && parameterTypes[0].name.contains("com.tencent.mobileqq.activity.qqsettingme") }?.hookAfter {
                val cz = clazz.superclass.superclass
                val m = cz.findMethod { returnType == View::class.java && paramCount == 1 && parameterTypes[0] == String::class.java }
                for (activeItem in activeItems) {
                    if (items2Hide.contains(activeItem)) {
                        val viewObj = m.invoke(null, items2Hide[activeItem])
                        if (viewObj != null) {
                            val view = viewObj as View
                            view.setViewZeroSize()
                        }
                    }
                }
            }
        }
    }

    private fun stringHit(string: String): Boolean {
        val mActiveItems = activeItems
        for (pair in keyWords) {
            if (string.contains(pair.key) && mActiveItems.contains(pair.value)) {
                return true
            }
        }
        return false
    }
}
