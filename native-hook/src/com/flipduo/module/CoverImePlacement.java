// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.view.Gravity;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager.LayoutParams;

/** Owns only the ordinary, bottom-docked IME's width, horizontal anchor, cutout mode, and cutout fit-insets. */
final class CoverImePlacement {
    private record Values(int width, int gravity, int cutout, int fitTypes) {
        Values(LayoutParams p) { this(p.width, p.gravity, p.layoutInDisplayCutoutMode, p.getFitInsetsTypes()); }
    }
    private Values original, applied;
    private boolean writing;

    boolean isWriting() { return writing; }

    private Values hostValues(LayoutParams params) {
        Values live = new Values(params);
        if (applied == null) return live;
        // A keyboard may change its own window (e.g. float) while it is visible.
        return new Values(live.width == applied.width ? original.width : live.width,
                live.gravity == applied.gravity ? original.gravity : live.gravity,
                live.cutout == applied.cutout ? original.cutout : live.cutout,
                live.fitTypes == applied.fitTypes ? original.fitTypes : live.fitTypes);
    }

    private boolean isDockedParams(LayoutParams p, Values v) {
        return p.type == LayoutParams.TYPE_INPUT_METHOD && v.width == LayoutParams.MATCH_PARENT
                && (v.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM && p.x == 0 && p.y == 0
                && (p.height == LayoutParams.WRAP_CONTENT || p.height == LayoutParams.MATCH_PARENT);
    }

    boolean docked(Window window) {
        LayoutParams p = window.getAttributes();
        return isDockedParams(p, hostValues(p));
    }

    /** Prevents the IME host (e.g. Gboard's cutout listener or SoftInputWindow.setLayout) from reverting
     * cutout/width/gravity while cover placement is active, while letting real floating-mode transitions through. */
    boolean enforceOnIncoming(LayoutParams incoming) {
        if (applied == null || incoming == null) return true;
        Values host = hostValues(incoming);
        if (!isDockedParams(incoming, host)) {
            applied = null; original = null;
            return false;
        }
        original = host;
        int fitTypes = host.fitTypes & ~WindowInsets.Type.displayCutout();
        if (fitTypes != applied.fitTypes) applied = new Values(applied.width, applied.gravity, applied.cutout, fitTypes);
        incoming.width = applied.width;
        incoming.gravity = applied.gravity;
        incoming.layoutInDisplayCutoutMode = applied.cutout;
        incoming.setFitInsetsTypes(applied.fitTypes);
        return true;
    }

    void apply(Window window, CoverImeBounds bounds, boolean wide) {
        original = hostValues(window.getAttributes());
        int gravity = wide ? original.gravity : (original.gravity & ~Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) | bounds.sideGravity();
        int fitTypes = original.fitTypes & ~WindowInsets.Type.displayCutout();
        // Explicit width on the safe side. The opposite region is used by the original app,
        // not covered with a module view. Height, editor insets and touch handling stay native.
        applied = new Values(wide ? LayoutParams.MATCH_PARENT : bounds.sideWidth(), gravity,
                LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, fitTypes);
        write(window, applied);
    }

    void restore(Window window) {
        if (applied != null) {
            Values restore = hostValues(window.getAttributes());
            applied = null; original = null;
            write(window, restore);
        }
    }

    private void write(Window window, Values v) {
        LayoutParams p = window.getAttributes();
        if (p.width == v.width && p.gravity == v.gravity && p.layoutInDisplayCutoutMode == v.cutout
                && p.getFitInsetsTypes() == v.fitTypes) return;
        p.width = v.width; p.gravity = v.gravity; p.layoutInDisplayCutoutMode = v.cutout;
        p.setFitInsetsTypes(v.fitTypes);
        writing = true;
        try { window.setAttributes(p); }
        finally { writing = false; }
    }
}
