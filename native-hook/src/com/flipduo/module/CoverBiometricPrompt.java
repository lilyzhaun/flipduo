// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.app.KeyguardManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.util.DisplayMetrics;
import android.view.Display;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import static io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE;

/** Allow the native biometric dialog on the unlocked cover for side fingerprint, face, or device credential requests. */
final class CoverBiometricPrompt {
    private static final String AUTH_CONTROLLER = "com.android.systemui.biometrics.AuthController";
    private static final String CONFIGS = "com.miui.utils.configs.MiuiConfigs";
    private final Field sideFpsProps, faceProps, sensorIdsArg, sensorIdField;
    private final ThreadLocal<Decision> decision = new ThreadLocal<>();

    static void install(XposedInterface module, ClassLoader loader) throws ReflectiveOperationException {
        new CoverBiometricPrompt(module, loader);
    }

    private CoverBiometricPrompt(XposedInterface module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> controller = loader.loadClass(AUTH_CONTROLLER);
        Class<?> someArgs = loader.loadClass("com.android.internal.os.SomeArgs");
        Class<?> promptViewModel = loader.loadClass("com.android.systemui.biometrics.ui.viewmodel.PromptViewModel");
        Class<?> sensorProps = loader.loadClass("android.hardware.biometrics.SensorPropertiesInternal");
        Class<?> configs = loader.loadClass(CONFIGS);
        Method showDialog = controller.getDeclaredMethod("showDialog", someArgs, boolean.class, promptViewModel);
        Method flipTinyScreen = configs.getDeclaredMethod("isFlipTinyScreen", Context.class);
        sideFpsProps = CoverLandscapeShade.field(controller, "mSidefpsProps");
        faceProps = CoverLandscapeShade.field(controller, "mFaceProps");
        sensorIdsArg = someArgs.getField("arg3");
        sensorIdField = sensorProps.getField("sensorId");
        // Do not let ART inline MiuiConfigs.isFlipTinyScreen into AuthController.showDialog.
        if (!module.deoptimize(showDialog))
            throw new ReflectiveOperationException("Cannot isolate the cover biometric dialog check");

        String configsName = configs.getName();
        module.hook(flipTinyScreen).setExceptionMode(PROTECTIVE).intercept(chain -> {
            Decision current = decision.get();
            if (current == null || current.consumed || !current.directCaller(configsName)) return chain.proceed();
            if (!coverUnlocked((Context) chain.getArg(0))) return chain.proceed();
            current.consumed = true;
            return false;
        });

        // Arm the entry last so a partially installed hook never alters system predicates.
        module.hook(showDialog).setExceptionMode(PROTECTIVE).intercept(chain -> {
            if (!enabled() || !eligibleRequest(chain.getThisObject(), chain.getArg(0))) return chain.proceed();
            Decision previous = decision.get();
            decision.set(new Decision(controller.getName(), showDialog.getName()));
            try { return chain.proceed(); }
            finally {
                if (previous == null) decision.remove();
                else decision.set(previous);
            }
        });
    }

    private static boolean enabled() {
        DockConfig config = NativeModule.config();
        return config.enabled && config.coverBiometricPrompt;
    }

    private boolean eligibleRequest(Object controller, Object args) throws IllegalAccessException {
        if (args == null) return false;
        Object raw = sensorIdsArg.get(args);
        if (raw == null) return true; // Device credential only.
        if (!(raw instanceof int[] sensorIds)) return false;
        if (sensorIds.length == 0) return true; // Device credential only.
        return matchesAny(sensorIds, sideFpsProps.get(controller)) || matchesAny(sensorIds, faceProps.get(controller));
    }

    private boolean matchesAny(int[] sensorIds, Object props) throws IllegalAccessException {
        if (!(props instanceof List<?> list) || list.isEmpty()) return false;
        for (int id : sensorIds) {
            for (Object item : list) {
                if (item != null && sensorIdField.getInt(item) == id) return true;
            }
        }
        return false;
    }

    private static boolean coverUnlocked(Context context) {
        if (context == null) return false;
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked()) return false;
        DisplayManager displays = context.getSystemService(DisplayManager.class);
        Display display = displays == null ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null || display.getState() != Display.STATE_ON) return false;
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        return CutoutAppConfig.isCoverDisplay(metrics.widthPixels, metrics.heightPixels);
    }

    private static final class Decision {
        final String callerClass, callerMethod;
        boolean consumed;

        Decision(String callerClass, String callerMethod) {
            this.callerClass = callerClass;
            this.callerMethod = callerMethod;
        }

        boolean directCaller(String configsName) {
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                String owner = frame.getClassName(), method = frame.getMethodName();
                if (owner.equals(configsName) && method.equals("isFlipTinyScreen")) continue;
                // Ignore module/ART bridge frames. Only the direct check in AuthController.showDialog matches;
                // nested UI, MIUIX AlertDialog, or other SystemUI checks keep the native cover state.
                if (owner.startsWith("com.android.systemui.") || owner.startsWith("com.miui.") || owner.startsWith("miuix."))
                    return owner.equals(callerClass) && method.equals(callerMethod);
            }
            return false;
        }
    }
}
