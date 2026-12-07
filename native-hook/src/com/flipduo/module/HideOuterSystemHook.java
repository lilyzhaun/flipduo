// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.app.Application;
import android.content.AttributionSource;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * System-server half of HideOuter: per-caller posture/state spoofing for SettingsProvider and DeviceStateManagerService.
 * Covers both Java and native Rust/Flutter apps without requiring global system state changes.
 */
final class HideOuterSystemHook {
    private static final String AUTHORITY_SETTINGS = "settings";
    private static final String CALL_GET_GLOBAL = "GET_global";
    private static final String KEY_POSTURE = "device_posture";
    private static final String KEY_DEVICE_STATE = "current_device_state";
    private static final int STATE_CLOSED = 0;
    private static final int STATE_OPENED = 3;
    private static final int MAX_PID_CACHE = 2048;

    private volatile Set<String> hiddenApps = Set.of();
    private final ConcurrentHashMap<Integer, Boolean> uidMatches = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Integer> registeredPids = new ConcurrentHashMap<>();
    private SharedPreferences preferences;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;
    private final NativeModule module;
    private volatile PackageManager cachedPm;

    // Reflected DeviceStateInfo / DeviceState members (verified across ruyi-os3, bixi-os3, bixi-os4).
    private Field infoSupported, infoBase, infoCurrent, processPid;
    private Constructor<?> infoConstructor;
    private Method stateId;

    private HideOuterSystemHook(NativeModule module) {
        this.module = module;
    }

    static HideOuterSystemHook install(NativeModule module, ClassLoader loader) {
        HideOuterSystemHook hook = new HideOuterSystemHook(module);
        hook.bind(loader);
        return hook;
    }

    private void bind(ClassLoader loader) {
        boolean settingsHooked = installSettingsProviderHook(loader);
        boolean deviceStateHooked = installDeviceStateHook(loader);
        if (!settingsHooked && !deviceStateHooked) return;
        preferences = module.getRemotePreferences(DockConfig.GROUP);
        preferenceListener = (prefs, key) -> {
            if (key == null || HideOuterApp.KEY.equals(key) || "enabled".equals(key)) readPreference();
        };
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        readPreference();
        NativeModule.info("HideOuter system hooks installed; settings=" + settingsHooked + " deviceState=" + deviceStateHooked);
    }

    private boolean installSettingsProviderHook(ClassLoader loader) {
        try {
            Class<?> transport = loader.loadClass("android.content.ContentProvider$Transport");
            Method call = transport.getDeclaredMethod("call",
                    AttributionSource.class, String.class, String.class, String.class, Bundle.class);
            call.setAccessible(true);
            hook(call, chain -> {
                if (!AUTHORITY_SETTINGS.equals(chain.getArg(1)) || !CALL_GET_GLOBAL.equals(chain.getArg(2))) {
                    return chain.proceed();
                }
                Object key = chain.getArg(3);
                if (!KEY_POSTURE.equals(key) && !KEY_DEVICE_STATE.equals(key)) return chain.proceed();
                Set<String> targets = hiddenApps;
                if (targets.isEmpty()) return chain.proceed();
                Object rawSource = chain.getArg(0);
                String pkg = rawSource instanceof AttributionSource src ? src.getPackageName() : null;
                if (pkg == null || !targets.contains(pkg) || !HideOuterApp.isSelectable(pkg)) return chain.proceed();
                Object result = chain.proceed();
                if (!(result instanceof Bundle bundle)) return result;
                String current = bundle.getString("value");
                if (KEY_POSTURE.equals(key) && "1".equals(current)) {
                    Bundle copy = new Bundle(bundle);
                    copy.putString("value", "3");
                    return copy;
                }
                if (KEY_DEVICE_STATE.equals(key) && "0".equals(current)) {
                    Bundle copy = new Bundle(bundle);
                    copy.putString("value", "3");
                    return copy;
                }
                return result;
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("HideOuter SettingsProvider hook unavailable", error);
            return false;
        }
    }

    private boolean installDeviceStateHook(ClassLoader loader) {
        try {
            Class<?> infoClass = loader.loadClass("android.hardware.devicestate.DeviceStateInfo");
            Class<?> stateClass = loader.loadClass("android.hardware.devicestate.DeviceState");
            infoSupported = field(infoClass, "supportedStates");
            infoBase = field(infoClass, "baseState");
            infoCurrent = field(infoClass, "currentState");
            infoConstructor = infoClass.getDeclaredConstructor(ArrayList.class, stateClass, stateClass);
            infoConstructor.setAccessible(true);
            stateId = stateClass.getMethod("getIdentifier");

            Class<?> binderService = loader.loadClass("com.android.server.devicestate.DeviceStateManagerService$BinderService");
            Method getInfo = binderService.getDeclaredMethod("getDeviceStateInfo");
            getInfo.setAccessible(true);
            Class<?> callbackIface = loader.loadClass("android.hardware.devicestate.IDeviceStateManagerCallback");
            Method registerCb = binderService.getDeclaredMethod("registerCallback", callbackIface);
            registerCb.setAccessible(true);

            Class<?> processRecord = loader.loadClass("com.android.server.devicestate.DeviceStateManagerService$ProcessRecord");
            processPid = field(processRecord, "mPid");
            Method notifyAsync = processRecord.getDeclaredMethod("notifyDeviceStateInfoAsync", infoClass);
            notifyAsync.setAccessible(true);
            Method binderDied = processRecord.getDeclaredMethod("binderDied");
            binderDied.setAccessible(true);

            hook(getInfo, chain -> {
                Object result = chain.proceed();
                if (result == null || hiddenApps.isEmpty()) return result;
                int uid = Binder.getCallingUid();
                return matchesUid(uid) ? mapDeviceStateInfo(result) : result;
            });
            hook(registerCb, chain -> {
                int pid = Binder.getCallingPid();
                int uid = Binder.getCallingUid();
                if (isAppUid(uid)) {
                    if (registeredPids.size() >= MAX_PID_CACHE) registeredPids.clear();
                    registeredPids.put(pid, uid);
                }
                Object result = chain.proceed();
                if (result == null || hiddenApps.isEmpty()) return result;
                return matchesUid(uid) ? mapDeviceStateInfo(result) : result;
            });
            hook(notifyAsync, chain -> {
                Object info = chain.getArg(0);
                if (info == null || hiddenApps.isEmpty()) return chain.proceed();
                int pid = processPid.getInt(chain.getThisObject());
                Integer uid = registeredPids.get(pid);
                if (uid == null || !matchesUid(uid)) return chain.proceed();
                Object mapped = mapDeviceStateInfo(info);
                return mapped == info ? chain.proceed() : chain.proceed(new Object[]{mapped});
            });
            hook(binderDied, chain -> {
                registeredPids.remove(processPid.getInt(chain.getThisObject()));
                return chain.proceed();
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("HideOuter DeviceStateManagerService hook unavailable", error);
            return false;
        }
    }

    Object mapDeviceStateInfo(Object info) {
        if (info == null) return null;
        try {
            Object base = infoBase.get(info);
            Object current = infoCurrent.get(info);
            int baseId = base == null ? -1 : (int) stateId.invoke(base);
            int currentId = current == null ? -1 : (int) stateId.invoke(current);
            if (baseId != STATE_CLOSED && currentId != STATE_CLOSED) return info;
            @SuppressWarnings("unchecked")
            ArrayList<Object> supported = (ArrayList<Object>) infoSupported.get(info);
            if (supported == null) return info;
            Object opened = null;
            for (Object state : supported) {
                if (state != null && (int) stateId.invoke(state) == STATE_OPENED) {
                    opened = state;
                    break;
                }
            }
            if (opened == null) return info;
            return infoConstructor.newInstance(new ArrayList<>(supported),
                    baseId == STATE_CLOSED ? opened : base,
                    currentId == STATE_CLOSED ? opened : current);
        } catch (ReflectiveOperationException | RuntimeException error) {
            return info;
        }
    }

    private static boolean isAppUid(int uid) {
        return uid >= 0 && (uid % 100000) >= Process.FIRST_APPLICATION_UID;
    }

    private boolean matchesUid(int uid) {
        if (!isAppUid(uid)) return false;
        Set<String> targets = hiddenApps;
        if (targets.isEmpty()) return false;
        Boolean cached = uidMatches.get(uid);
        if (cached != null) return cached;
        PackageManager pm = packageManager();
        if (pm == null) return false;
        boolean matched = false;
        long token = Binder.clearCallingIdentity();
        try {
            String[] pkgs = pm.getPackagesForUid(uid);
            if (pkgs != null) {
                for (String pkg : pkgs) {
                    if (targets.contains(pkg) && HideOuterApp.isSelectable(pkg)) {
                        matched = true;
                        break;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
        if (uidMatches.size() >= MAX_PID_CACHE) uidMatches.clear();
        uidMatches.put(uid, matched);
        return matched;
    }

    private PackageManager packageManager() {
        PackageManager pm = cachedPm;
        if (pm != null) return pm;
        try {
            Application app = (Application) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            if (app != null) {
                pm = app.getPackageManager();
                cachedPm = pm;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return pm;
    }

    private synchronized void readPreference() {
        Set<String> next = HideOuterApp.read(preferences.getAll());
        if (!next.equals(hiddenApps)) {
            hiddenApps = next;
            uidMatches.clear();
        }
    }

    private void hook(Method method, XposedInterface.Hooker hooker) {
        module.hook(method).setPriority(10000).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(hooker);
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
