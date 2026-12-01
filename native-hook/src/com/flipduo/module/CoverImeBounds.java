// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Point;
import android.graphics.Rect;
import android.inputmethodservice.InputMethodService;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Geometry in display pixels, never an Activity's bounds or a rotation-to-camera lookup table. */
record CoverImeBounds(int width, int height, int left, int top, int right, int bottom, int barLeft, int barRight) {
    static CoverImeBounds from(int w, int h, Rect frame, List<Rect> holes, Insets bars) {
        if (w >= h || !CutoutAppConfig.isCoverDisplay(w, h) || holes.size() != 1) return null;
        Rect hole = holes.get(0);
        if (hole.isEmpty() || hole.left < 0 || hole.top < 0 || hole.right > w || hole.bottom > h
                || (hole.left == 0) == (hole.right == w) || (hole.top == 0) == (hole.bottom == h)) return null;
        // A compatibility canvas can mix logical bounds with physical cutout pixels. Only accept
        // the full panel or its demonstrably side-inset window in the same coordinate system.
        if (frame.top != 0 || frame.bottom != h || !(frame.left == 0 && frame.right == w
                || frame.left == hole.right && frame.right == w || frame.left == 0 && frame.right == hole.left)) return null;
        CoverImeBounds result = new CoverImeBounds(w, h, hole.left, hole.top, hole.right, hole.bottom, bars.left, bars.right);
        return result.sideWidth() > 0 ? result : null;
    }

    boolean cameraAbove() { return top == 0; }
    int bottomStripHeight() { return height - bottom; }
    int fullWidth() { return width - barLeft - barRight; }
    int sideWidth() { return left == 0 ? width - barRight - Math.max(right, barLeft) : Math.min(left, width - barRight) - barLeft; }
    int sideGravity() { return left == 0 ? Gravity.RIGHT : Gravity.LEFT; }

    private static final int CAMERA_BEZEL_MARGIN = 20;

    /** The portrait space available to the docked keyboard, before system bars are fitted by the IME. */
    Rect contentFrame(boolean wide) {
        if (wide) return new Rect(0, 0, width, height);
        return left == 0 ? new Rect(right, 0, width, height) : new Rect(0, 0, left, height);
    }

    WindowMetrics keyboardMetrics(WindowMetrics actual, boolean wide) {
        return keyboardMetrics(actual, wide, 0);
    }

    WindowMetrics keyboardMetrics(WindowMetrics actual, boolean wide, int densityDpi) {
        Rect frame = contentFrame(wide), source = actual.getBounds();
        WindowInsets insets = withoutCamera(actual.getWindowInsets()).inset(
                Math.max(0, frame.left - source.left), Math.max(0, frame.top - source.top),
                Math.max(0, source.right - frame.right), Math.max(0, source.bottom - frame.bottom));
        return new WindowMetrics(frame, insets, densityDpi > 0 ? densityDpi / 160f : actual.getDensity());
    }

    boolean needsSide(Rect window, InputMethodService.Insets reported) {
        // Wait until WMS has actually delivered the widened window; never blame keyboard height on a stale frame.
        if (window.width() < fullWidth()) return false;
        if (window.height() >= height && reported.visibleTopInsets <= 0) return false;
        Rect overlap = new Rect(left, top, right, Math.max(top, bottom - CAMERA_BEZEL_MARGIN));
        if (overlap.isEmpty() || !overlap.intersect(window)) return false;
        overlap.offset(-window.left, -window.top);
        if (reported.visibleTopInsets < overlap.bottom) return true;
        return switch (reported.touchableInsets) {
            case InputMethodService.Insets.TOUCHABLE_INSETS_VISIBLE -> false;
            case InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT -> reported.contentTopInsets < overlap.bottom;
            case InputMethodService.Insets.TOUCHABLE_INSETS_REGION -> !reported.touchableRegion.quickReject(overlap);
            default -> true; // TOUCHABLE_INSETS_FRAME includes the camera even if the visible keys do not.
        };
    }

    static WindowInsets withoutCamera(WindowInsets original) {
        int camera = WindowInsets.Type.displayCutout();
        return new WindowInsets.Builder(original).setDisplayCutout(null).setInsets(camera, Insets.NONE)
                .setInsetsIgnoringVisibility(camera, Insets.NONE).build();
    }

    // WindowMetrics can still describe a compatibility canvas on first show. Accept a measured
    // window (including WRAP_CONTENT) only when its sides match the panel or the actual cutout.
    static CoverImeBounds fromAttachedWindow(int w, int h, Rect displayFrame, Rect windowFrame,
                                             DisplayCutout cutout, Insets bars) {
        if (cutout == null || displayFrame.left != 0 || displayFrame.top != 0 || displayFrame.right != w
                || displayFrame.bottom != h || windowFrame.isEmpty() || !displayFrame.contains(windowFrame)) return null;
        int left = windowFrame.left == bars.left ? 0 : windowFrame.left;
        int right = windowFrame.right == w - bars.right ? w : windowFrame.right;
        return from(w, h, new Rect(left, 0, right, h), cutout.getBoundingRects(), bars);
    }

    static final class Reader implements CoverImeClient.Geometry {
        private final Method screenType;
        private Method displayInfo;
        private Object manager;
        private Field rawCutout, rawRotation, rawWidth, rawHeight;
        private Method lastInsetsState, displayFrame, displayCutout;

        Reader() throws ReflectiveOperationException {
            screenType = Configuration.class.getMethod("getScreenType");
            // Some HyperOS size-compat clients receive NO_CUTOUT from both public getters.
            // Read only the IME client's DisplayInfo, outside window/layout hooks in system_server.
            try {
                Class<?> global = Class.forName("android.hardware.display.DisplayManagerGlobal");
                Class<?> info = Class.forName("android.view.DisplayInfo");
                manager = global.getMethod("getInstance").invoke(null);
                rawCutout = info.getField("displayCutout"); rawRotation = info.getField("rotation");
                rawWidth = info.getField("logicalWidth"); rawHeight = info.getField("logicalHeight");
                displayInfo = global.getMethod("getDisplayInfo", int.class);
            } catch (ReflectiveOperationException unavailable) {
                NativeModule.warning("IME raw cutout unavailable; using window and display insets", unavailable);
            }
            try {
                Class<?> state = Class.forName("android.view.InsetsState");
                displayFrame = state.getMethod("getDisplayFrame");
                displayCutout = state.getMethod("getDisplayCutout");
                lastInsetsState = Class.forName("android.view.InsetsController").getMethod("getLastDispatchedState");
            } catch (ReflectiveOperationException unavailable) {
                NativeModule.warning("IME attached-window geometry unavailable; using display metrics", unavailable);
            }
        }

        @Override public CoverImeBounds read(InputMethodService ime) throws ReflectiveOperationException {
            return readIncoming(ime, ime.getResources().getConfiguration(), null, -1);
        }

        @Override public CoverImeBounds readIncoming(InputMethodService ime, Configuration config, Rect configBounds, int expectedRotation) throws ReflectiveOperationException {
            if (config == null || (int) screenType.invoke(config) != 1 || config.orientation != Configuration.ORIENTATION_PORTRAIT
                    || config.keyboard != Configuration.KEYBOARD_NOKEYS && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO) return null;
            Display display = ime.getDisplay();
            if (display == null || display.getState() != Display.STATE_ON) return null;
            int rotation = display.getRotation();
            if (rotation != Surface.ROTATION_0 && rotation != Surface.ROTATION_180) return null;
            if (expectedRotation >= 0 && expectedRotation != rotation) return null;
            Display.Mode mode = display.getMode();
            int w = Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight());
            int h = Math.max(mode.getPhysicalWidth(), mode.getPhysicalHeight());
            if (!CutoutAppConfig.isCoverDisplay(w, h)) return null;
            WindowManager wm = ime.getSystemService(WindowManager.class);
            WindowMetrics window = wm == null ? null : wm.getCurrentWindowMetrics();
            Rect frame = configBounds != null ? configBounds : (window == null ? null : window.getBounds());
            Insets bars = window == null ? Insets.NONE : window.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
            Point real = new Point(); display.getRealSize(real);
            DisplayCutout cutout = real.x == w && real.y == h ? display.getCutout() : null;
            if ((cutout == null || cutout.getBoundingRects().isEmpty()) && window != null && window.getBounds().equals(new Rect(0, 0, w, h)))
                cutout = window.getWindowInsets().getDisplayCutout();
            if ((cutout == null || cutout.getBoundingRects().isEmpty()) && displayInfo != null) {
                Object info = displayInfo.invoke(manager, display.getDisplayId());
                if (info != null && rawRotation.getInt(info) == rotation && rawWidth.getInt(info) == w && rawHeight.getInt(info) == h)
                    cutout = (DisplayCutout) rawCutout.get(info);
            }
            CoverImeBounds bounds = cutout == null || frame == null ? null : from(w, h, frame, cutout.getBoundingRects(), bars);
            // An incoming token configuration may precede rotation/unfold: never pair it with an old decor.
            if (bounds != null || configBounds != null) return bounds;
            View decor = ime.getWindow().getWindow().getDecorView();
            if (!decor.isAttachedToWindow() || !decor.isLaidOut()
                    || decor.getDisplay().getDisplayId() != display.getDisplayId()) return null;
            WindowInsets root = decor.getRootWindowInsets();
            if (root == null) return null;
            int[] xy = new int[2];
            decor.getLocationOnScreen(xy);
            Rect measured = new Rect(xy[0], xy[1], xy[0] + decor.getWidth(), xy[1] + decor.getHeight());
            Rect physical = new Rect(0, 0, w, h);
            Insets panelBars = physical.equals(frame) ? bars : root.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
            bounds = fromAttachedWindow(w, h, physical, measured, cutout, panelBars);
            if (bounds != null || lastInsetsState == null) return bounds;

            // A narrow IME may receive no public cutout; the last dispatched state still has its display frame.
            Object controller = decor.getWindowInsetsController();
            if (!lastInsetsState.getDeclaringClass().isInstance(controller)) return null;
            try {
                Object state = lastInsetsState.invoke(controller);
                if (state == null) return null;
                Rect panel = (Rect) displayFrame.invoke(state);
                return fromAttachedWindow(w, h, panel, measured, (DisplayCutout) displayCutout.invoke(state), panelBars);
            } catch (ReflectiveOperationException unavailable) {
                lastInsetsState = null;
                NativeModule.warning("Cannot read IME attached-window geometry; retaining display metrics", unavailable);
                return null;
            }
        }
    }
}
