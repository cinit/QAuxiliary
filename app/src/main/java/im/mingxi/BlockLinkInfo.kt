package im.mingxi

import cc.ioctl.util.hookBeforeIfEnabled
import io.github.qauxv.base.annotation.FunctionHookEntry
import io.github.qauxv.base.annotation.UiItemAgentEntry
import io.github.qauxv.dsl.FunctionEntryRouter
import io.github.qauxv.hook.CommonSwitchFunctionHook
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.requireMinQQVersion
import io.github.qauxv.util.xpcompat.XC_MethodHook
import io.github.qauxv.util.xpcompat.XposedBridge
import java.lang.reflect.Modifier

@FunctionHookEntry
@UiItemAgentEntry
object BlockLinkInfo : CommonSwitchFunctionHook() {

    override val name = "屏蔽链接信息"

    override val description = "去除链接下方的信息卡片，也可以用来防耗流量链接消息"

    override val uiItemLocation: Array<String> = FunctionEntryRouter.Locations.Auxiliary.CHAT_CATEGORY

    override fun initOnce(): Boolean {
        val linkInfoClass = Initiator.load("com.tencent.qqnt.kernel.nativeinterface.LinkInfo") ?: return false
        val msgRecordClass = Initiator.load("com.tencent.qqnt.kernel.nativeinterface.MsgRecord") ?: return false

        val msgExtMethod = Initiator.load("com.tencent.qqnt.msg.MsgExtKt")?.declaredMethods?.singleOrNull {
            Modifier.isStatic(it.modifiers) &&
                it.name == (if (requireMinQQVersion(QQVersion.QQ_9_1_70)) "S" else "T") &&
                it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(arrayOf(msgRecordClass))
        }
        if (msgExtMethod == null) {
            val aioExtClass = Initiator.load("com.tencent.mobileqq.aio.utils.AIOMsgItemExtKt")
            val hasGetLinkInfo = aioExtClass?.declaredMethods?.any {
                Modifier.isStatic(it.modifiers) && it.name == "b" &&
                    it.returnType == linkInfoClass &&
                    it.parameterTypes.contentEquals(arrayOf(msgRecordClass))
            } == true
            val shouldShowLinkCard = aioExtClass?.declaredMethods?.singleOrNull {
                Modifier.isStatic(it.modifiers) && it.name == "K" &&
                    it.returnType == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes.contentEquals(arrayOf(msgRecordClass))
            }
            if (hasGetLinkInfo && shouldShowLinkCard != null) {
                hookBeforeIfEnabled(shouldShowLinkCard) { it.result = false }
                return true
            }
        }

        val txtMsgRenderMethod = Initiator.load("com.tencent.mobileqq.aio.msg.TextMsgContent")?.declaredMethods?.firstOrNull {
            !Modifier.isStatic(it.modifiers) && !it.isSynthetic &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[1] == linkInfoClass
        }
        if (msgExtMethod == null && txtMsgRenderMethod == null) {
            return false
        }

        XposedBridge.hookAllConstructors(linkInfoClass, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isEnabled) {
                    param.result = null
                }
            }
        })
        msgExtMethod?.let { method ->
            hookBeforeIfEnabled(method) { it.result = false }
        }
        txtMsgRenderMethod?.let { method ->
            hookBeforeIfEnabled(method) { it.result = null }
        }

        return true
    }
}
