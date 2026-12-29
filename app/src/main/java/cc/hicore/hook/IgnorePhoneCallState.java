/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2023 QAuxiliary developers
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

package cc.hicore.hook;

import android.content.Context;
import androidx.annotation.NonNull;
import cc.ioctl.util.HookUtils;
import cc.ioctl.util.Reflex;
import io.github.qauxv.base.annotation.FunctionHookEntry;
import io.github.qauxv.base.annotation.UiItemAgentEntry;
import io.github.qauxv.dsl.FunctionEntryRouter;
import io.github.qauxv.hook.CommonSwitchFunctionHook;
import io.github.qauxv.util.Initiator;
import java.lang.reflect.Method;

@FunctionHookEntry
@UiItemAgentEntry
public class IgnorePhoneCallState extends CommonSwitchFunctionHook {

    public static final IgnorePhoneCallState INSTANCE = new IgnorePhoneCallState();

    private IgnorePhoneCallState() {
    }

    @NonNull
    @Override
    public String getName() {
        return "忽略部分通话状态";
    }

    @NonNull
    @Override
    public String[] getUiItemLocation() {
        return FunctionEntryRouter.Locations.Auxiliary.MISC_CATEGORY;
    }

    private static boolean isCallSelfCaller() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (cls.startsWith("com.tencent.av.")
                    || cls.startsWith("com.tencent.qav.")
                    || cls.startsWith("com.tencent.mobileqq.activity.ChatActivityUtils")
                    || cls.startsWith("com.tencent.qqnt.pluspanel.processor.util.GroupVideoEntrance")
                    || cls.startsWith("com.tencent.qqnt.aio.toptip.VideoStatusTipsBar")
                    || cls.startsWith("com.tencent.mobileqq.activity.recent.bannerprocessor.MultiVideoBannerProcessor")
                    || cls.startsWith("com.tencent.qqnt.aio.helper.")) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean initOnce() throws Exception {
        boolean installed = false;
        Class<?> app = Initiator._QQAppInterface();
        if (app != null) {
            try {
                Method m = app.getDeclaredMethod("isVideoChatting");
                if (m.getReturnType() == boolean.class) {
                    HookUtils.hookBeforeIfEnabled(this, m, param -> {
                        if (!isCallSelfCaller()) {
                            param.setResult(false);
                        }
                    });
                    installed = true;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        Class<?> video = Initiator.load("com.tencent.mobileqq.kandian.glue.video.VideoVolumeControl");
        if (video != null) {
            try {
                Method m = video.getDeclaredMethod("isInPhoneCall", Context.class);
                if (m.getReturnType() == boolean.class) {
                    HookUtils.hookBeforeIfEnabled(this, m, param -> param.setResult(false));
                    installed = true;
                }
            } catch (NoSuchMethodException ignored) {
            }
        }
        Class<?> camera = Initiator.load("com.tencent.av.camera.QavCameraUsage");
        if (camera != null) {
            try {
                Method m = Reflex.findSingleMethod(camera, boolean.class, false, Context.class, boolean.class);
                HookUtils.hookBeforeIfEnabled(this, m, param -> param.setResult(false));
                installed = true;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return installed;
    }
}
