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
package cc.ioctl.hook.msg;

import static io.github.qauxv.util.HostInfo.requireMinQQVersion;
import static io.github.qauxv.util.HostInfo.requireMinTimVersion;
import static io.github.qauxv.util.Initiator._MessageRecord;
import static io.github.qauxv.util.Initiator._PicItemBuilder;
import static io.github.qauxv.util.Initiator.load;
import static io.github.qauxv.util.Initiator.loadClass;

import android.text.TextUtils;
import android.view.View;
import androidx.annotation.NonNull;
import cc.hicore.QApp.QAppUtils;
import cc.ioctl.util.HookUtils;
import cc.ioctl.util.Reflex;
import com.tencent.qqnt.kernel.nativeinterface.MsgRecord;
import io.github.qauxv.base.annotation.FunctionHookEntry;
import io.github.qauxv.base.annotation.UiItemAgentEntry;
import io.github.qauxv.dsl.FunctionEntryRouter.Locations.Auxiliary;
import io.github.qauxv.hook.CommonSwitchFunctionHook;
import io.github.qauxv.util.QQVersion;
import io.github.qauxv.util.TIMVersion;
import io.github.qauxv.util.dexkit.CBasePicDlProcessor;
import io.github.qauxv.util.dexkit.CFlashPicHelper;
import io.github.qauxv.util.dexkit.CItemBuilderFactory;
import io.github.qauxv.util.dexkit.DexKit;
import io.github.qauxv.util.dexkit.DexKitTarget;
import io.github.qauxv.util.xpcompat.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import top.linl.util.reflect.FieldUtils;

/**
 * Peak frequency: ~40 invocations per second
 */
@UiItemAgentEntry
@FunctionHookEntry
public class FlashPicHook extends CommonSwitchFunctionHook {

    public static final FlashPicHook INSTANCE = new FlashPicHook();

    private Field MsgRecord_msgtype = null;
    private Method MsgRecord_getExtInfoFromExtStr = null;
    private Field fBaseChatItemLayout = null;
    private Method setTailMessage = null;

    private String sn_ItemBuilderFactory = null;
    private String sn_BasePicDownloadProcessor = null;
    private String[] snarray_CheckStackClasses = null;

    private FlashPicHook() {
        super(new DexKitTarget[]{
                CFlashPicHelper.INSTANCE,
                CBasePicDlProcessor.INSTANCE,
                CItemBuilderFactory.INSTANCE
        });
    }

    private static final String KEY = "FlashPicHook.identity";

    private static final class Identity {

        final long msgId;
        final int chatType;
        final String peerUid;

        Identity(MsgRecord record) {
            this.msgId = record.getMsgId();
            this.chatType = record.getChatType();
            this.peerUid = record.getPeerUid();
        }
    }

    public static void NT_remember(MsgRecord record) {
        XposedHelpers.setAdditionalInstanceField(record, KEY, new Identity(record));
    }

    public boolean NT_isMarked(MsgRecord record) {
        Object raw = XposedHelpers.getAdditionalInstanceField(record, KEY);
        if (!(raw instanceof Identity)) {
            return false;
        }
        Identity identity = (Identity) raw;
        return identity.msgId == record.getMsgId() && identity.chatType == record.getChatType() && Objects.equals(identity.peerUid, record.getPeerUid());
    }

    public boolean isFlashPic(Object msgRecord) {
        try {
            int msgType = MsgRecord_msgtype.getInt(msgRecord);
            return (msgType == -2000 || msgType == -2006) && !TextUtils.isEmpty((String) MsgRecord_getExtInfoFromExtStr.invoke(msgRecord, "commen_flash_pic"));
        } catch (Exception e) {
            INSTANCE.traceError(e);
            return false;
        }
    }

    @Override
    public boolean initOnce() throws Exception {
        // 闪照SubMsgType(8194 -> 2, 12288 -> 4096)
        if (QAppUtils.isQQnt() || requireMinTimVersion(TIMVersion.TIM_4_0_95_BETA)) {
            if (requireMinQQVersion(QQVersion.QQ_9_0_15) || requireMinTimVersion(TIMVersion.TIM_4_0_95_BETA)) {
                Class<?> AIOMsgItem = loadClass("com.tencent.mobileqq.aio.msg.AIOMsgItem");
                HookUtils.hookAfterIfEnabled(this, AIOMsgItem.getDeclaredMethod("getMsgRecord"), param -> {
                    MsgRecord msgRecord = (MsgRecord) param.getResult();
                    int subMsgType = msgRecord.getSubMsgType();
                    if ((subMsgType & 8192) != 0) {
                        NT_remember(msgRecord);
                        FieldUtils.setField(msgRecord, "subMsgType", subMsgType & ~8192);
                    }
                });
            } else {
                HookUtils.hookAfterIfEnabled(this, MsgRecord.class.getDeclaredMethod("getSubMsgType"), param -> {
                    int subMsgType = (int) param.getResult();
                    if ((subMsgType & 8192) != 0) {
                        NT_remember((MsgRecord) param.thisObject);
                        param.setResult(subMsgType & ~8192);
                    }
                });
            }
            return true;
        }
        Class<?> clz = DexKit.loadClassFromCache(CFlashPicHelper.INSTANCE);
        Objects.requireNonNull(clz, "CFLASH_PIC_HELPER.INSTANCE");
        Method isFlashPic = null;
        for (Method mi : clz.getDeclaredMethods()) {
            if (mi.getReturnType().equals(boolean.class) && mi.getParameterTypes().length == 1) {
                String name = mi.getName();
                if (name.equals("c") || name.equals("a") || name.equals("z") || name.equals("W")) {
                    isFlashPic = mi;
                    break;
                }
            }
        }
        setTailMessage = XposedHelpers.findMethodExact(
                load("com.tencent.mobileqq.activity.aio.BaseChatItemLayout"),
                "setTailMessage", boolean.class, CharSequence.class,
                View.OnClickListener.class);
        Objects.requireNonNull(setTailMessage, "setTailMessage not found");
        setTailMessage.setAccessible(true);
        Class<?> kItemBuilderFactory = DexKit.loadClassFromCache(CItemBuilderFactory.INSTANCE);
        Objects.requireNonNull(kItemBuilderFactory, "CItemBuilderFactory.INSTANCE");
        sn_ItemBuilderFactory = kItemBuilderFactory.getName();
        Objects.requireNonNull(sn_ItemBuilderFactory, "sn_ItemBuilderFactory not found");
        sn_BasePicDownloadProcessor = DexKit.requireClassFromCache(CBasePicDlProcessor.INSTANCE).getName();
        Objects.requireNonNull(sn_BasePicDownloadProcessor, "sn_BasePicDownloadProcessor not found");
        snarray_CheckStackClasses = new String[]{
                Objects.requireNonNull(sn_ItemBuilderFactory, "sn_ItemBuilderFactory not found"),
                Objects.requireNonNull(sn_BasePicDownloadProcessor, "sn_BasePicDownloadProcessor not found"),
                "FlashPicItemBuilder"
        };
        MsgRecord_msgtype = _MessageRecord().getField("msgtype");
        Objects.requireNonNull(MsgRecord_msgtype, "MsgRecord_msgtype not found");
        MsgRecord_msgtype.setAccessible(true);
        MsgRecord_getExtInfoFromExtStr = _MessageRecord()
                .getMethod("getExtInfoFromExtStr", String.class);
        Objects.requireNonNull(MsgRecord_getExtInfoFromExtStr, "MsgRecord_getExtInfoFromExtStr not found");
        MsgRecord_getExtInfoFromExtStr.setAccessible(true);
        HookUtils.hookBeforeIfEnabled(this, isFlashPic, 52, param -> {
            // TODO 2022-03-10 find a better way instead of checking the stack to improve performance
            if (checkIsCallingFromClass(snarray_CheckStackClasses, 4, 10)) {
                // possible caller: (wrong)
                // getItemViewType
                // RecentBaseData.buildMessageBody
                // EmoticonFromGroupManager
                // com.tencent.mobileqq.activity.aio.core.msglist.a.a.b
                // com.tencent.mobileqq.transfile.ChatImageDownloader.decodeByGif
                param.setResult(false);
            }
        });
        Method m = null;
        for (Method mi : _PicItemBuilder().getDeclaredMethods()) {
            if (mi.getReturnType().equals(View.class) && mi.getParameterTypes().length == 5) {
                m = mi;
                break;
            }
        }
        HookUtils.hookAfterIfEnabled(this, m, param -> {
            Object viewHolder = param.args[1];
            if (viewHolder == null) {
                return;
            }
            if (fBaseChatItemLayout == null) {
                // should only have on field with name with given type BaseChatItemLayout
                fBaseChatItemLayout = Reflex.getFirstNSFFieldByType(viewHolder.getClass(),
                        load("com.tencent.mobileqq.activity.aio.BaseChatItemLayout"));
                fBaseChatItemLayout.setAccessible(true);
            }
            Object baseChatItemLayout = fBaseChatItemLayout.get(viewHolder);
            setTailMessage.invoke(baseChatItemLayout, isFlashPic(param.args[0]), "闪照", null);
        });
        return true;
    }

    @NonNull
    @Override
    public String[] getUiItemLocation() {
        return Auxiliary.MESSAGE_CATEGORY;
    }

    @NonNull
    @Override
    public String getName() {
        return "以图片方式打开闪照";
    }

    private static boolean checkIsCallingFromClass(@NonNull String[] className, int start, int maxDepth) {
        int end;
        if (maxDepth < 0) {
            end = Integer.MAX_VALUE;
        } else {
            end = maxDepth + start;
        }
        StackTraceElement[] stackTrace = new Throwable().getStackTrace();
        end = Math.min(end, stackTrace.length);
        for (int i = start; i < end; i++) {
            String cn = stackTrace[i].getClassName();
            for (String name : className) {
                if (cn.contains(name)) {
                    return true;
                }
            }
        }
        return false;
    }
}
