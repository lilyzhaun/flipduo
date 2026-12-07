// SPDX-License-Identifier: AGPL-3.0-only
// Base posture/device-state/MIUIX rules adapted from HideOuterHook.kt by parallelcc, MixFlipMod commit 6b02e8cec6497efd2a07b9ba1307fb9c2f979867.
// https://github.com/parallelcc/MixFlipMod
package com.flipduo.module;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;

/** Installed only in a selected app process. Never writes posture, system properties, or display configuration. */
final class HideOuterHook implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String KEY_POSTURE = "device_posture";
    private static final String KEY_DEVICE_STATE = "current_device_state";
    private static final String PROP_MULTI_DISPLAY = "persist.sys.multi_display_type";
    private static final String PROP_MUILT_DISPLAY = "persist.sys.muiltdisplay_type";
    private static final int DEVICE_PHONE_TYPE = 1;
    private static final int DEVICE_FLIP_TYPE = 4;

    private final String pkg;
    private volatile boolean enabled;

    HideOuterHook(HideOuterApp app) { this(app.pkg); }
    HideOuterHook(String pkg) { this.pkg = pkg; }

    void install(XposedInterface module, ClassLoader loader, SharedPreferences prefs) {
        if (!HideOuterApp.enabled(prefs, pkg)) return; // Many apps cache device type in <clinit>; opt-in applies on restart.
        prefs.registerOnSharedPreferenceChangeListener(this);
        enabled = HideOuterApp.enabled(prefs, pkg);

        // 1. Settings.Global: device_posture (1 -> 3) & current_device_state (0 -> 3), covering int and String overloads.
        optional(module, loader, "android.provider.Settings$Global", "getInt", int.class, chain -> {
            Object result = chain.proceed();
            return mapIntSetting(enabled, chain.getArg(1), result);
        }, ContentResolver.class, String.class, int.class);
        optional(module, loader, "android.provider.Settings$Global", "getInt", int.class, chain -> {
            Object result = chain.proceed();
            return mapIntSetting(enabled, chain.getArg(1), result);
        }, ContentResolver.class, String.class);
        optional(module, loader, "android.provider.Settings$Global", "getString", String.class, chain -> {
            Object result = chain.proceed();
            return mapStringSetting(enabled, chain.getArg(1), result);
        }, ContentResolver.class, String.class);

        // 2. DeviceStateManager: closed (0) -> opened (3).
        optional(module, loader, "android.hardware.devicestate.DeviceStateManager", "getCurrentState", int.class, chain -> {
            Object result = chain.proceed();
            return enabled && Integer.valueOf(0).equals(result) ? 3 : result;
        });

        // 3. MiuiMultiDisplayTypeInfo: cached bootclasspath device type queried by major music/system/third-party apps.
        optional(module, loader, "miui.util.MiuiMultiDisplayTypeInfo", "isFlipDevice", boolean.class, chain ->
                enabled ? Boolean.FALSE : chain.proceed());
        optional(module, loader, "miui.util.MiuiMultiDisplayTypeInfo", "getDeviceType", int.class, chain -> {
            Object result = chain.proceed();
            return enabled && Integer.valueOf(DEVICE_FLIP_TYPE).equals(result) ? DEVICE_PHONE_TYPE : result;
        });

        // 4. android.os.SystemProperties: both official and legacy misspelled multi-display properties.
        optional(module, loader, "android.os.SystemProperties", "getInt", int.class, chain ->
                enabled && isMultiDisplayProp(chain.getArg(0)) ? DEVICE_PHONE_TYPE : chain.proceed(),
                String.class, int.class);
        optional(module, loader, "android.os.SystemProperties", "get", String.class, chain ->
                enabled && isMultiDisplayProp(chain.getArg(0)) ? "1" : chain.proceed(),
                String.class);
        optional(module, loader, "android.os.SystemProperties", "get", String.class, chain ->
                enabled && isMultiDisplayProp(chain.getArg(0)) ? "1" : chain.proceed(),
                String.class, String.class);

        // 5. miuix.core.util.SystemProperties: MIUIX apps and miuix.os.Build.<clinit>.
        optional(module, loader, "miuix.core.util.SystemProperties", "getInt", int.class, chain ->
                enabled && isMultiDisplayProp(chain.getArg(0)) ? DEVICE_PHONE_TYPE : chain.proceed(),
                String.class, int.class);
        optional(module, loader, "miuix.core.util.SystemProperties", "get", String.class, chain ->
                enabled && isMultiDisplayProp(chain.getArg(0)) ? "1" : chain.proceed(),
                String.class, String.class);
    }

    static boolean isMultiDisplayProp(Object key) {
        return PROP_MULTI_DISPLAY.equals(key) || PROP_MUILT_DISPLAY.equals(key);
    }

    static Object mapIntSetting(boolean active, Object key, Object result) {
        if (!active) return result;
        if (KEY_POSTURE.equals(key) && Integer.valueOf(1).equals(result)) return 3;
        if (KEY_DEVICE_STATE.equals(key) && Integer.valueOf(0).equals(result)) return 3;
        return result;
    }

    static Object mapStringSetting(boolean active, Object key, Object result) {
        if (!active) return result;
        if (KEY_POSTURE.equals(key) && "1".equals(result)) return "3";
        if (KEY_DEVICE_STATE.equals(key) && "0".equals(result)) return "3";
        return result;
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || HideOuterApp.KEY.equals(key) || "enabled".equals(key)) enabled = HideOuterApp.enabled(prefs, pkg);
    }

    private void optional(XposedInterface module, ClassLoader loader, String owner, String name,
                          Class<?> returnType, XposedInterface.Hooker hooker, Class<?>... params) {
        try {
            Method method = Class.forName(owner, false, loader).getDeclaredMethod(name, params);
            if (method.getReturnType() != returnType) return;
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(hooker);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
            // Optional reader absent in this app or ROM; keep remaining readers active.
        }
    }
}
