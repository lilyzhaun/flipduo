// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.graphics.Rect;

/** A rectangular reading column outside the display's actual cutout and system bars. */
final class CoverDetailGeometry {
    static Rect area(int width, int height, int left, int top, int right, int bottom, float density) {
        int gap = Math.round(12 * density);
        Rect result = new Rect(left + gap, top + gap, width - right - gap, height - bottom - gap);
        return result.width() > 0 && result.height() > 0 ? result : null;
    }

    record SliderLayout(Rect bounds, float scale) { }

    static SliderLayout fitSliderPanel(Rect safe, int stockWidth, int stockHeight) {
        if (stockWidth <= 0 || stockHeight <= 0) return null;
        // Use the same compact density as other details, then fit both axes. Brightness has a
        // rotated internal seek bar, so the two axes must use the same layout ratio.
        float scale = Math.min(.8f, Math.min((float) safe.width() / stockWidth, (float) safe.height() / stockHeight));
        int width = Math.min(safe.width(), Math.round(stockWidth * scale));
        int height = Math.min(safe.height(), Math.round(stockHeight * scale));
        if (width <= 0 || height <= 0) return null;
        int left = safe.left + (safe.width() - width) / 2, top = safe.top + (safe.height() - height) / 2;
        return new SliderLayout(new Rect(left, top, left + width, top + height), scale);
    }

    private CoverDetailGeometry() { }
}
