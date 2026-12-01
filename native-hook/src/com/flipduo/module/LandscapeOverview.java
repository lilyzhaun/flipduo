package com.flipduo.module;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Main-thread entry into the real FlipLauncher state, including its task window and blur controller. */
final class LandscapeOverview {
    private static final String LAUNCHER = "com.miui.fliphome.FlipLauncher";
    private final Method getLauncher, stateManager, isInState, recentsContainer, goToState, reapplyState;
    private final Field overview;
    private int pendingDisplay = Display.INVALID_DISPLAY;
    private long deadline;

    LandscapeOverview(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> launcher = loader.loadClass(LAUNCHER);
        Class<?> state = loader.loadClass("com.miui.fliphome.LauncherState");
        overview = state.getField("OVERVIEW");
        getLauncher = loader.loadClass("com.miui.fliphome.FlipApplication").getMethod("getLauncher");
        stateManager = launcher.getMethod("getStateManager");
        isInState = launcher.getMethod("isInState", state);
        recentsContainer = launcher.getMethod("getRecentsContainer");
        goToState = stateManager.getReturnType().getMethod("goToState", state, boolean.class);
        reapplyState = stateManager.getReturnType().getMethod("reApplyState");
        module.hook(launcher.getDeclaredMethod("onWindowFocusChanged", boolean.class)).intercept(chain -> {
            Object result = chain.proceed();
            if ((boolean) chain.getArg(0) && pending()) focused((Activity) chain.getThisObject());
            return result;
        });
    }

    boolean pending() {
        if (pendingDisplay != Display.INVALID_DISPLAY && SystemClock.uptimeMillis() >= deadline) {
            pendingDisplay = Display.INVALID_DISPLAY;
            NativeLog.info("Cover overview request expired before FlipLauncher gained focus");
        }
        return pendingDisplay != Display.INVALID_DISPLAY;
    }

    void open(Context app, int displayId) throws ReflectiveOperationException {
        Activity launcher = (Activity) getLauncher.invoke(null);
        if (onDisplay(launcher, displayId)) {
            View container = (View) recentsContainer.invoke(launcher);
            if (container != null && container.isShown() && container.hasWindowFocus() && (boolean) isInState.invoke(launcher, overview.get(null))) return;
            if (launcher.hasWindowFocus()) { enter(launcher); return; }
        }
        // No command in the intent: an ordinary app opening this exported Home cannot request overview.
        // Only our in-process button press arms the next foreground handoff, including a cold Home start.
        pendingDisplay = displayId;
        deadline = SystemClock.uptimeMillis() + 3000;
        ActivityOptions options = ActivityOptions.makeBasic();
        options.setLaunchDisplayId(displayId);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME)
                .setClassName("com.miui.fliphome", LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { app.startActivity(home, options.toBundle()); }
        catch (RuntimeException error) { pendingDisplay = Display.INVALID_DISPLAY; throw error; }
    }

    private void focused(Activity launcher) {
        int displayId = pendingDisplay;
        pendingDisplay = Display.INVALID_DISPLAY;
        if (!onDisplay(launcher, displayId)) return;
        try {
            // The launcher may rotate the cover back to its native orientation, or the phone may unfold.
            NativeNavigation.checkCover(launcher, displayId);
            NativeNavigation.checkOverviewAllowed(launcher);
            enter(launcher);
        } catch (ReflectiveOperationException | RuntimeException error) { NativeNavigation.failed(launcher, error); }
    }

    private static boolean onDisplay(Activity launcher, int displayId) {
        if (launcher == null || launcher.isFinishing() || launcher.isDestroyed()) return false;
        Display display = launcher.getWindow().getDecorView().getDisplay();
        return display != null && display.getDisplayId() == displayId;
    }

    private void enter(Activity launcher) throws ReflectiveOperationException {
        // setState on the ROM's controllers owns visibility, card transforms and the wallpaper blur.
        View container = (View) recentsContainer.invoke(launcher);
        if (container == null || !container.isAttachedToWindow()) throw new IllegalStateException("FlipLauncher task window is unavailable");
        Object target = overview.get(null);
        Object manager = stateManager.invoke(launcher);
        if (!(boolean) isInState.invoke(launcher, target)) goToState.invoke(manager, target, false);
        else if (!container.isShown()) reapplyState.invoke(manager);
        else return;
        NativeLog.info("Entered integrated FlipLauncher overview on cover button request");
    }
}
