package com.alphi.qhmk.module;


import android.os.Message;
import androidx.annotation.NonNull;
import cc.ioctl.util.HookUtils;
import io.github.qauxv.base.annotation.FunctionHookEntry;
import io.github.qauxv.base.annotation.UiItemAgentEntry;
import io.github.qauxv.dsl.FunctionEntryRouter;
import io.github.qauxv.hook.CommonSwitchFunctionHook;
import io.github.qauxv.util.Initiator;
import io.github.qauxv.util.SyncUtils;
import java.lang.reflect.Method;
import io.github.qauxv.util.HostInfo;
import io.github.qauxv.util.PlayQQVersion;

/**
 * IDEA 2022/1/9
 */

@UiItemAgentEntry
@FunctionHookEntry
public class HookUpgrade extends CommonSwitchFunctionHook {

    public static final HookUpgrade INSTANCE = new HookUpgrade();

    private HookUpgrade() {
        super(SyncUtils.PROC_MAIN | SyncUtils.PROC_TOOL);
    }

    @NonNull
    @Override
    public String[] getUiItemLocation() {
        return FunctionEntryRouter.Locations.Simplify.UI_MISC;
    }

    @Override
    protected boolean initOnce() throws Exception {
        boolean installed = false;

        try {
            Class<?> shiplyUpgradeManagerClass = Initiator.loadClass("com.tencent.mobileqq.upgrade.a.a");
            Class<?> upgradeStrategyClass = Initiator.loadClass("com.tencent.upgrade.bean.UpgradeStrategy");
            Method getConfigUpgradeMethod = shiplyUpgradeManagerClass.getDeclaredMethod("c", upgradeStrategyClass, boolean.class);
            HookUtils.hookBeforeIfEnabled(this, getConfigUpgradeMethod, param -> param.setResult(null));
            installed = true;
        } catch (Exception ignored) {
        }

        Class<?> configHandlerClass = Initiator.load("com.tencent.mobileqq.app.ConfigHandler");
        if (configHandlerClass == null && HostInfo.requireRangePlayQQVersion(PlayQQVersion.PlayQQ_8_2_11, PlayQQVersion.PlayQQ_8_2_11))
            configHandlerClass = Initiator.load("ajsf");
        if (configHandlerClass != null) {
            for (Method m : configHandlerClass.getDeclaredMethods()) {
                Class<?>[] parameterTypes = m.getParameterTypes();
                if (m.getReturnType() == void.class && parameterTypes.length == 1 && parameterTypes[0].getSimpleName().equals("UpgradeDetailWrapper")) {
                    HookUtils.hookBeforeIfEnabled(this, m, param -> param.setResult(null));
                    installed = true;
                }
            }
        }

        Class<?> upgc = Initiator.load("com.tencent.mobileqq.upgrade.UpgradeController");
        if (upgc == null)
            upgc = Initiator.load("com.tencent.mobileqq.upgrade.k");
        if (upgc == null)
            upgc = Initiator.load("com.tencent.mobileqq.app.upgrade.UpgradeController");
        if (upgc == null && HostInfo.requireRangePlayQQVersion(PlayQQVersion.PlayQQ_8_2_11, PlayQQVersion.PlayQQ_8_2_11))
            upgc = Initiator.load("aksy");

        if (upgc != null) {
            for (Method m : upgc.getDeclaredMethods()) {
                if (m.getReturnType() == void.class) {
                    HookUtils.hookBeforeIfEnabled(this, m, param -> param.setResult(null));
                    installed = true;
                } else if (m.getReturnType() == boolean.class) {
                    HookUtils.hookBeforeIfEnabled(this, m, param -> param.setResult(false));
                    installed = true;
                }
            }
        } else {
            Class<?> ctl = Initiator.load("com.tencent.mobileqq.upgrade.control.d");
            Class<?> wrapper = Initiator.load("com.tencent.mobileqq.upgrade.control.UpgradeDetailWrapper");
            if (ctl != null && wrapper != null) {
                try {
                    if (ctl.getDeclaredMethod("h").getReturnType() == wrapper) {
                        Method tip = ctl.getDeclaredMethod("o");
                        if (tip.getReturnType() == void.class) {
                            HookUtils.hookBeforeIfEnabled(this, tip, param -> param.setResult(null));
                            installed = true;
                        }
                    }
                } catch (NoSuchMethodException ignored) {
                }
            }
            Class<?> banner = Initiator.load("com.tencent.mobileqq.upgrade.ui.banner.UpgradeBannerProcessor");
            if (banner != null) {
                try {
                    Method onMessage = banner.getDeclaredMethod("onMessage", Message.class, long.class, boolean.class);
                    if (onMessage.getReturnType() == void.class) {
                        HookUtils.hookBeforeIfEnabled(this, onMessage, param -> param.setResult(null));
                        installed = true;
                    }
                } catch (NoSuchMethodException ignored) {
                }
            }
        }

        return installed;
    }

    @NonNull
    @Override
    public String getName() {
        return "屏蔽更新";
    }
}
