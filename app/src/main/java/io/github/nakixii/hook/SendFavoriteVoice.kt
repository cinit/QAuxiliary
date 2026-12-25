/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2025 QAuxiliary developers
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

package io.github.nakixii.hook

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.View
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cc.ioctl.util.HostInfo
import com.github.kyuubiran.ezxhelper.utils.getFieldByType
import com.github.kyuubiran.ezxhelper.utils.hookAfter
import com.github.kyuubiran.ezxhelper.utils.hookBefore
import com.github.kyuubiran.ezxhelper.utils.paramCount
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.dsl.uiSwitchPreference
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.SyncUtils
import io.github.qauxv.util.data.ContactDescriptor
import io.github.qauxv.util.hostInfo
import io.github.qauxv.util.requireMinQQVersion
import me.ketal.base.PluginDelayableHook
import me.ketal.util.findClass
import nep.timeline.MessageUtils
import xyz.nextalone.util.isFinal
import xyz.nextalone.util.isPublic
import xyz.nextalone.util.method
import xyz.nextalone.util.set
import xyz.nextalone.util.throwOrTrue
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object SendFavoriteVoice : PluginDelayableHook("send_favorite_voice") {
    override val targetProcesses = SyncUtils.PROC_MAIN or SyncUtils.PROC_QQFAV
    override val pluginName = "qqfav.apk"
    override val preference = uiSwitchPreference {
        title = "允许发送收藏的语音"
    }
    override val uiItemLocation = FunctionEntryRouter.Locations.Auxiliary.MESSAGE_CATEGORY
    override val isAvailable = requireMinQQVersion(QQVersion.QQ_9_1_70)

    private var receiverRegistered = false

    override fun initOnce(): Boolean {
        check(!disablePluginDelayableHook) { "disablePluginDelayableHook" }
        if (SyncUtils.isTargetProcess(SyncUtils.PROC_MAIN)) {
            registerVoiceReceiver()
        }
        if (Initiator.load("com.qqfav.activity.FavoritesListActivity") != null) {
            return throwOrTrue { startHook(Initiator.getHostClassLoader()) }
        }
        if (SyncUtils.isTargetProcess(SyncUtils.PROC_QQFAV)) {
            return super.initOnce()
        }
        return true
    }

    private fun registerVoiceReceiver() {
        if (receiverRegistered) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val filePath = intent.getStringExtra("file_path") ?: return
                MessageUtils.sendVoice(filePath, ContactDescriptor().apply {
                    uin = intent.getStringExtra("uin")
                    uinType = intent.getIntExtra("uinType", -1)
                })
            }
        }
        val intentFilter = IntentFilter().apply {
            addAction("io.github.nakixii.SEND_VOICE_MESSAGE")
        }
        ContextCompat.registerReceiver(
            hostInfo.application, receiver, intentFilter,
            SyncUtils.getDynamicReceiverNotExportedPermission(hostInfo.application),
            null, ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun startHook(classLoader: ClassLoader): Boolean {
        val favoriteServiceClass = "com.qqfav.FavoriteService".findClass(classLoader)
        favoriteServiceClass.method {
            it.returnType == "com.qqfav.data.FavoriteData".findClass(classLoader)
                && it.parameterTypes.contentEquals(arrayOf(Long::class.java, Boolean::class.java))
        }?.hookAfter {
            it.result.set("mSecurityBeat", 0)
        }

        val favoritesListActivity = "com.qqfav.activity.FavoritesListActivity".findClass(classLoader)
        val favoritesListAdapter = favoritesListActivity.declaredFields.first {
            it.type.superclass != null && it.type.superclass == BaseAdapter::class.java
        }.apply { isAccessible = true }

        val itemViewFactoryFLA = favoritesListAdapter.type.declaredFields
            .singleOrNull { it.isPublic && !Modifier.isStatic(it.modifiers) }
            ?.apply { isAccessible = true }
            ?: favoritesListAdapter.type.declaredFields.first { it.isPublic }.apply { isAccessible = true }

        val audioItemViewHolder = "com.qqfav.activity.AudioItemViewHolder".findClass(classLoader)
        val checkBox = try {
            audioItemViewHolder.getFieldByType(CheckBox::class.java).apply { isAccessible = true }
        } catch (_: NoSuchFieldException) {
            null
        }

        val getUin: Method?
        val getUinType: Method?
        if (checkBox != null) {
            getUin = itemViewFactoryFLA.type.method {
                it.returnType == String::class.java && it.paramCount == 0
            }?.apply { isAccessible = true }
            getUinType = itemViewFactoryFLA.type.method {
                it.returnType == Int::class.java && it.paramCount == 0
            }?.apply { isAccessible = true }
        } else {
            getUin = itemViewFactoryFLA.type.declaredMethods.singleOrNull {
                it.name == "c" && it.paramCount == 0 && it.returnType == String::class.java
            }?.apply { isAccessible = true }
            getUinType = itemViewFactoryFLA.type.declaredMethods.singleOrNull {
                it.name == "b" && it.paramCount == 0 && it.returnType == Int::class.javaPrimitiveType
            }?.apply { isAccessible = true }
        }

        val qfavAppInterface = favoritesListActivity.getFieldByType(
            "com.qqfav.QfavAppInterface".findClass(classLoader)
        ).apply { isAccessible = true }
        val getFavoriteService = qfavAppInterface.type.method("getFavoriteService")
        val getFilePath = favoriteServiceClass.method {
            it.isPublic && it.isFinal && it.returnType == String::class.java &&
                it.parameterTypes.contentEquals(arrayOf(Long::class.java))
        }?.apply { isAccessible = true }

        // 收藏列表批量转发
        val batchForward = favoritesListActivity.declaredMethods.singleOrNull {
            Modifier.isPrivate(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.contentEquals(arrayOf(ArrayList::class.java))
        } ?: favoritesListActivity.method {
            it.parameterTypes.contentEquals(arrayOf(ArrayList::class.java))
        }
        if (batchForward != null && getUin != null && getUinType != null &&
            getFavoriteService != null && getFilePath != null
        ) {
            batchForward.hookBefore { it ->
                val favIds = it.args.getOrNull(0) as? ArrayList<*> ?: return@hookBefore
                if (favIds.isEmpty()) return@hookBefore
                val adapter = favoritesListAdapter.get(it.thisObject) ?: return@hookBefore
                val itemViewFactory = itemViewFactoryFLA.get(adapter) ?: return@hookBefore
                val uin = (getUin.invoke(itemViewFactory) as? String)?.takeIf { s -> s.isNotEmpty() } ?: return@hookBefore
                val uinType = getUinType.invoke(itemViewFactory) as? Int ?: return@hookBefore
                val favoriteService = getFavoriteService.invoke(qfavAppInterface.get(it.thisObject)) ?: return@hookBefore

                var hasOtherTypes = false
                for (favId in favIds) {
                    val filePath = getFilePath.invoke(favoriteService, favId) as? String
                    if (!filePath.isNullOrEmpty()) {
                        sendVoiceMsgBroadcast(filePath, uin, uinType)
                    } else {
                        hasOtherTypes = true
                    }
                }

                if (!hasOtherTypes) {
                    (it.thisObject as Activity).finish()
                    it.result = null
                }
            }
            // 多选转发时，这个方法会导致提示有部分内容不能转发（实际上可以）
            favoritesListAdapter.type.method {
                it.returnType == Int::class.java && it.parameterTypes.contentEquals(arrayOf(java.util.List::class.java))
            }?.hookBefore { it.result = 0 }
        }

        hookSearchVoiceItem(
            classLoader = classLoader,
            audioItemViewHolder = audioItemViewHolder,
            checkBox = checkBox,
            itemViewFactoryFLA = itemViewFactoryFLA,
            getUin = getUin,
            getUinType = getUinType,
            qfavAppInterface = qfavAppInterface,
            getFavoriteService = getFavoriteService,
            getFilePath = getFilePath,
        )

        return true
    }

    private fun hookSearchVoiceItem(
        classLoader: ClassLoader,
        audioItemViewHolder: Class<*>,
        checkBox: Field?,
        itemViewFactoryFLA: Field,
        getUin: Method?,
        getUinType: Method?,
        qfavAppInterface: Field,
        getFavoriteService: Method?,
        getFilePath: Method?,
    ) {
        val parent = audioItemViewHolder.superclass ?: return
        val itemViewFactoryIVH = if (checkBox != null) {
            parent.declaredFields.firstOrNull { it.type.name.contains("com.qqfav.activity") }
        } else {
            parent.declaredFields.singleOrNull { it.type == itemViewFactoryFLA.type }
        }?.apply { isAccessible = true } ?: return

        val favoriteData = runCatching {
            audioItemViewHolder.getFieldByType("com.qqfav.data.FavoriteData".findClass(classLoader))
                .apply { isAccessible = true }
        }.getOrNull() ?: return
        val getFavId = runCatching {
            favoriteData.type.getMethod("getId").apply { isAccessible = true }
        }.getOrNull() ?: return

        val activityField = parent.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && Activity::class.java.isAssignableFrom(it.type)
        }?.apply { isAccessible = true } ?: runCatching {
            audioItemViewHolder.getFieldByType("mqq.app.BaseActivity".findClass(Initiator.getHostClassLoader()))
                .apply { isAccessible = true }
        }.getOrNull() ?: return

        val appInterfaceInHolder = parent.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.type == qfavAppInterface.type
        }?.apply { isAccessible = true }

        val multiSelectCallbackField: Field?
        val isMultiSelectMethod: Method?
        if (checkBox == null) {
            multiSelectCallbackField = itemViewFactoryFLA.type.declaredFields.singleOrNull { field ->
                !Modifier.isStatic(field.modifiers) && field.type.isInterface &&
                    hasMultiSelectCallbackShape(field.type)
            }?.apply { isAccessible = true } ?: return
            isMultiSelectMethod = multiSelectCallbackField.type.declaredMethods.singleOrNull {
                it.name != "onItemClick" &&
                    it.parameterTypes.isEmpty() &&
                    it.returnType == Boolean::class.javaPrimitiveType
            }?.apply { isAccessible = true } ?: return
        } else {
            multiSelectCallbackField = null
            isMultiSelectMethod = null
        }

        val onClickMethod = audioItemViewHolder.declaredMethods.singleOrNull {
            it.name == "onClick" &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.contentEquals(arrayOf(View::class.java))
        } ?: return

        // 搜索结果列表 & 单条点击发送
        onClickMethod.hookBefore { it ->
            val clickedView = it.args.getOrNull(0) as? View ?: return@hookBefore
            if (checkBox != null) {
                // 不绕过其他 View 会导致无法在收藏界面播放语音
                if (clickedView !is FrameLayout) return@hookBefore
                // 绕过收藏列表，否则无法多选发送；收藏列表的语音在上面处理
                val checkBoxObj = checkBox.get(it.thisObject) as? CheckBox ?: return@hookBefore
                if (checkBoxObj.isVisible) return@hookBefore
            } else {
                if (clickedView.tag !== it.thisObject) return@hookBefore
            }

            val itemViewFactory = itemViewFactoryIVH.get(it.thisObject) ?: return@hookBefore
            if (multiSelectCallbackField != null && isMultiSelectMethod != null) {
                val callback = multiSelectCallbackField.get(itemViewFactory) ?: return@hookBefore
                val isMultiSelect = isMultiSelectMethod.invoke(callback) as? Boolean ?: return@hookBefore
                if (isMultiSelect) return@hookBefore
            }

            val uin = (getUin?.invoke(itemViewFactory) as? String)?.takeIf { s -> s.isNotEmpty() } ?: return@hookBefore
            val uinType = getUinType?.invoke(itemViewFactory) as? Int ?: return@hookBefore

            val favoriteDataObj = favoriteData.get(it.thisObject) ?: return@hookBefore
            val favId = getFavId.invoke(favoriteDataObj) as? Long ?: return@hookBefore

            val activityObj = activityField.get(it.thisObject) as? Activity ?: return@hookBefore
            val appObj = appInterfaceInHolder?.get(it.thisObject)
                ?: runCatching { qfavAppInterface.get(activityObj) }.getOrNull()
                ?: return@hookBefore
            val favoriteService = getFavoriteService?.invoke(appObj) ?: return@hookBefore
            val filePath = getFilePath?.invoke(favoriteService, favId) as? String
            if (filePath.isNullOrEmpty()) return@hookBefore

            sendVoiceMsgBroadcast(filePath, uin, uinType)
            activityObj.finish()
            it.result = null
        }
    }

    private fun hasMultiSelectCallbackShape(iface: Class<*>): Boolean {
        val methods = iface.declaredMethods
        val hasOnItemClick = methods.any {
            it.name == "onItemClick" &&
                it.parameterTypes.isEmpty() &&
                it.returnType == Boolean::class.javaPrimitiveType
        }
        val hasLongBool = methods.any {
            it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType))
        }
        val hasLong = methods.any {
            it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType))
        }
        return hasOnItemClick && hasLongBool && hasLong
    }

    private fun sendVoiceMsgBroadcast(filePath: String, uin: String, uinType: Int) {
        val intent = Intent("io.github.nakixii.SEND_VOICE_MESSAGE")
        intent.putExtra("file_path", filePath)
        intent.putExtra("uin", uin)
        intent.putExtra("uinType", uinType)
        intent.setPackage("com.tencent.mobileqq")
        HostInfo.getApplication().sendBroadcast(intent)
    }
}
