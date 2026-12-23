// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.hardware.SensorEvent;
import android.os.Build;
import android.view.Surface;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.lang.reflect.Field;

/** Xiaomi Compass 16.x / 17.x: the 16.2.7.1 and 17.1.7.1 builds omit display rotation on ruyi/bixi.
 * Correct the shared dial/text input only on the reversed cover. Remove when the OEM fixes these paths.
 * No sensor data, level readings, device identity or display configuration is changed.
 */
final class CoverCompass implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String PACKAGE = "com.miui.compass";
    private volatile boolean enabled;
    private Boolean versionSupported;
    private final Method screenType, displayRotation;
    private final Field windowConfiguration;
    private int lastType = Integer.MIN_VALUE, lastRotation = Integer.MIN_VALUE;
    private boolean lastApplied;

    private CoverCompass() throws ReflectiveOperationException {
        screenType = Configuration.class.getMethod("getScreenType");
        windowConfiguration = Configuration.class.getField("windowConfiguration");
        displayRotation = windowConfiguration.getType().getMethod("getDisplayRotation");
    }

    static void install(XposedInterface module, ClassLoader loader, SharedPreferences prefs)
            throws ReflectiveOperationException {
        if (!"ruyi".equals(Build.DEVICE) && !"bixi".equals(Build.DEVICE)) return;
        Class<?> screen = loader.loadClass("com.miui.compass.CompassScreen");
        Method direction = screen.getDeclaredMethod("setCompassDirection", float.class);
        Method sensorCallback = loader.loadClass("com.miui.compass.CompassActivity$m")
                .getDeclaredMethod("onSensorChanged", SensorEvent.class);
        if (!View.class.isAssignableFrom(screen) || direction.getReturnType() != void.class)
            throw new NoSuchMethodException("Unsupported CompassScreen contract");
        CoverCompass fix = new CoverCompass();
        // The small setter can be inlined into this verified caller by ART.
        if (!module.deoptimize(sensorCallback))
            throw new ReflectiveOperationException("Cannot deoptimize Compass direction caller");
        prefs.registerOnSharedPreferenceChangeListener(fix);
        fix.onSharedPreferenceChanged(prefs, null);
        module.hook(direction).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            View view = (View) chain.getThisObject();
            if (!fix.enabled || !view.isAttachedToWindow()) {
                fix.report(-2, -1, false);
                return chain.proceed();
            }
            // HyperOS rewrites app-side DisplayInfo in size-compat mode. The attached
            // window still reports screenType=1 and its true display rotation at any app scale.
            Configuration config = view.getResources().getConfiguration();
            int type = (int) fix.screenType.invoke(config);
            int rotation = (int) fix.displayRotation.invoke(fix.windowConfiguration.get(config));
            boolean apply = type == 1 && rotation == Surface.ROTATION_180 && fix.supportedVersion(view);
            fix.report(type, rotation, apply);
            if (!apply) return chain.proceed();
            float directionValue = (float) chain.getArg(0);
            if (!Float.isFinite(directionValue)) return chain.proceed();
            // Input is the OEM's normalized negative azimuth. Recompute from each raw input,
            // never from the previously corrected view value; 180 -> 0 restores on the next sample.
            return chain.proceed(new Object[]{(directionValue + 180f) % 360f});
        });
        NativeLog.info("v232 Cover Compass direction hook installed; attached-window configuration checks apply");
    }

    private boolean supportedVersion(View view) throws PackageManager.NameNotFoundException {
        if (versionSupported == null) {
            String version = view.getContext().getPackageManager().getPackageInfo(PACKAGE, 0).versionName;
            versionSupported = version != null && version.matches("(16|17)\\.[0-9].*");
            NativeLog.info("Cover Compass version=" + version + " supported=" + versionSupported);
        }
        return versionSupported;
    }

    private void report(int type, int rotation, boolean applied) {
        if (type == lastType && rotation == lastRotation && applied == lastApplied) return;
        lastType = type; lastRotation = rotation; lastApplied = applied;
        NativeLog.info("v232 Compass direction screenType=" + type + " rotation=" + rotation + " applied=" + applied);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (key == null || "enabled".equals(key)) enabled = prefs.getBoolean("enabled", true);
    }
}
