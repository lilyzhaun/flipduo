// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.function.BooleanSupplier;
import static com.flipduo.module.NativeModule.warning;

/** SystemUI's installation order, startup and configuration dispatch. No FlipHome window ownership. */
final class SystemUiHost {
    private static volatile Context systemUiApp;

    static void install(NativeModule module, ClassLoader loader) {
        // Receipt capability levels only record what happened; they never change install order or fallbacks.
        try { BlurFillSource.install(module, loader); HostCapabilities.installed("blur_source", true); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("blur_source", false); warning("Live blur-fill unavailable; native controls retained", error); }
        try { CoverCameraShortcutPolicy.install(module, loader); HostCapabilities.installed("camera_shortcut", true); HostCapabilities.started("camera_shortcut"); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("camera_shortcut", false); warning("Cover camera shortcut policy unavailable; native shortcut retained", error); }
        try { ControlCenterLandscape.install(module, loader); HostCapabilities.installed("control_center", true); HostCapabilities.started("control_center"); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("control_center", false); warning("Cover control-center adaptation unavailable; native panel retained", error); }
        try { CameraStatusSource.install(module, loader); HostCapabilities.installed("camera_status", true); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("camera_status", false); warning("Camera icon binding callbacks unavailable; collection snapshots retained", error); }
        try { FocusEventBridge.install(module, loader); HostCapabilities.installed("event_bridge", true); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("event_bridge", false); warning("Native focus integration unavailable; original reminders retained", error); }
        try { MiniWindowBridge.install(module, loader); HostCapabilities.installed("mini_window", true); HostCapabilities.started("mini_window"); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { HostCapabilities.installed("mini_window", false); warning("Native mini window slot unavailable; long-pressed recents is ignored", error); }
        try { CoverStatusPolicy.install(module, loader); HostCapabilities.installed("status_bar", true); }
        catch (Throwable error) { HostCapabilities.installed("status_bar", false); warning("Cover statusbar policy unavailable; status source and tools kept", error); }
        try { CoverNotificationLayout.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover notification layout unavailable; native shade retained", error); }
        try { CoverNotificationLongPress.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover notification long-press menu unavailable; native interaction retained", error); }
        try { CoverBiometricPrompt.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover biometric prompt unavailable; native policy retained", error); }
        try { CoverNotificationScroll.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover notification scroll repair unavailable; native interaction retained", error); }
        try { CoverLandscapeShade.installNotifications(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover landscape notification interaction unavailable", error); }
        try { CoverLandscapeDismiss.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover landscape notification clear-button layout unavailable", error); }
        try { CoverNotificationClock.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover notification clock reflow unavailable; native clock retained", error); }
        try { CoverBellShadeReturn.install(module, loader); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { warning("Cover bell return unavailable; native shade retained", error); }
        try {
            // HyperOS 4 does not expose the AOSP SystemUIApplication class name.
            module.hook(Application.class.getDeclaredMethod("attach", Context.class)).intercept(chain -> {
                Object result = chain.proceed();
                Application application = (Application) chain.getThisObject();
                if (!"com.android.systemui".equals(application.getPackageName())) return result;
                // Run after handleBindApplication finishes onCreate, independent of OEM Application/Instrumentation.
                new Handler(Looper.getMainLooper()).post(() -> start(application));
                return result;
            });
            module.log(Log.INFO, "FlipDuoNative", "Universal SystemUI application entry hooked");
        } catch (Throwable error) { module.log(Log.ERROR, "FlipDuoNative", "Cannot install SystemUI state hook", error); }
    }

    private static void start(Application application) {
        startSystemUi("blur_source", () -> { BlurFillSource.start(application); return true; });
        // The status source retries on its own handler; it reports readiness only after registration.
        try { SystemStatusSource.start(application); }
        catch (RuntimeException | LinkageError error) { HostCapabilities.startFailed("status_source"); warning("SystemUI status source startup failed", error); }
        startSystemUi("tools", () -> { SystemTools.start(application); return true; });
        startSystemUi("status_bar", () -> { CoverStatusPolicy.start(application); return true; });
        startSystemUi("event_bridge", () -> FocusEventBridge.start(application));
        startSystemUi("camera_status", () -> { CameraStatusSource.start(application); return true; });
        systemUiApp = application;
        // CoverStatusPolicy normally sends the receipt; without it, still report so optional failures are visible.
        reportSystemUiFallback();
    }

    private static void startSystemUi(String id, BooleanSupplier start) {
        HostCapabilities.start(id, start, error -> warning("SystemUI startup failed: " + id, error));
    }

    static void refresh(DockConfig before, DockConfig after) {
        boolean master = before.enabled != after.enabled;
        boolean landscape = before.landscapeCompat != after.landscapeCompat;
        boolean status = master || landscape || before.hideStatus != after.hideStatus || before.statusBarHeight != after.statusBarHeight;
        if (master || before.hideCoverCamera != after.hideCoverCamera) CoverCameraShortcutPolicy.refresh();
        if (master || before.background != after.background) BlurFillSource.refresh();
        if (master || landscape || before.eventIsland != after.eventIsland) FocusEventBridge.refresh();
        if (status || before.fixControlCenterRotation != after.fixControlCenterRotation) ControlCenterLandscape.refresh();
        if ((before.enabled && before.coverFusionControlCenter) != (after.enabled && after.coverFusionControlCenter))
            CoverFusionControlCenter.refresh();
        if (master || before.coverNotificationLongPress != after.coverNotificationLongPress) {
            CoverSliderLongPress.refresh();
            CoverControlCenterDetail.refresh();
        }
        if (status) CoverStatusPolicy.refresh(); // Includes notification insets, clock, and the receipt.
        else {
            if (before.notificationFullscreen != after.notificationFullscreen || before.coverNotificationLongPress != after.coverNotificationLongPress)
                CoverNotificationLayout.refresh();
            CoverStatusPolicy.report();
        }
        reportSystemUiFallback();
    }

    private static void reportSystemUiFallback() {
        Context app = systemUiApp;
        if (app != null && !CoverStatusPolicy.reporting()) RuntimeReport.applied(app, "systemui", NativeModule.config());
    }

    private SystemUiHost() {}
}
