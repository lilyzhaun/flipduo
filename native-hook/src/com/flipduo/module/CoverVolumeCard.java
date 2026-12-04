// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;

/** Maps the host's full-window volume morph to the cover, leaving all material and seek bars native. */
final class CoverVolumeCard {
    record Ids(int dialog, int backdrop, int columns, int ringerContent) { }

    private final Ids ids;
    private final Layer surface;
    private final Layer dialog;
    private final Layer backdrop;
    private final Rect source = new Rect(), target = new Rect(), frame = new Rect();
    private final float scaleX, scaleY, pivotX, pivotY, alpha, translationX, translationY;
    private final boolean pivotSet;

    static CoverVolumeCard find(ViewGroup panel, Ids ids) {
        if (panel.getChildCount() != 1) return null;
        if (!(panel.getChildAt(0) instanceof ViewGroup surface)) return null;
        View dialog = surface.findViewById(ids.dialog);
        View backdrop = surface.findViewById(ids.backdrop);
        if (!(dialog instanceof ViewGroup body) || backdrop == null || dialog.getParent() != backdrop.getParent()
                || !(surface.getLayoutParams() instanceof FrameLayout.LayoutParams)
                || !(dialog.getLayoutParams() instanceof FrameLayout.LayoutParams)
                || !(backdrop.getLayoutParams() instanceof FrameLayout.LayoutParams)) return null;
        if (body.findViewById(ids.ringerContent) == null || !(body.findViewById(ids.columns) instanceof ViewGroup)) return null;
        return new CoverVolumeCard(ids, surface, dialog, backdrop);
    }

    private CoverVolumeCard(Ids ids, ViewGroup surface, View dialog, View backdrop) {
        this.ids = ids;
        this.surface = new Layer(surface);
        this.dialog = new Layer(dialog);
        this.backdrop = new Layer(backdrop);
        scaleX = surface.getScaleX();
        scaleY = surface.getScaleY();
        alpha = surface.getAlpha();
        translationX = surface.getTranslationX();
        translationY = surface.getTranslationY();
        pivotSet = surface.isPivotSet();
        pivotX = surface.getPivotX();
        pivotY = surface.getPivotY();
    }

    boolean isCurrent(ViewGroup panel) {
        View root = surface.view.get(), body = dialog.view.get(), bg = backdrop.view.get();
        return root != null && body != null && bg != null && panel.getChildCount() == 1 && root == panel.getChildAt(0)
                && root.findViewById(ids.dialog) == body && root.findViewById(ids.backdrop) == bg;
    }

    boolean containsDialog(View view) { return dialog.view.get() == view; }

    boolean captureSource(ViewGroup panel, View trigger) {
        if (trigger == null || !trigger.isAttachedToWindow() || trigger.getWidth() <= 0 || trigger.getHeight() <= 0) return false;
        var matrix = new Matrix();
        trigger.transformMatrixToGlobal(matrix);
        panel.transformMatrixToLocal(matrix);
        var bounds = new RectF(0, 0, trigger.getWidth(), trigger.getHeight());
        matrix.mapRect(bounds);
        bounds.round(source);
        return !source.isEmpty();
    }

    boolean fit(ViewGroup panel, Rect safe, int viewportWidth, int viewportHeight, View trigger) {
        View bg = backdrop.view.get();
        if (bg == null) return false;
        // These are the embedded controller's expanded dimensions (including its channel count and
        // density), not dimensions from the brightness panel or the animated View.getWidth().
        var params = bg.getLayoutParams() == backdrop.positioned ? backdrop.original : bg.getLayoutParams();
        if (params == null) return false;
        var fitted = CoverDetailGeometry.fitSliderPanel(safe, params.width, params.height);
        if (fitted == null) return false;
        int width = Math.max(viewportWidth, params.width), height = Math.max(viewportHeight, params.height);
        int top = (height - params.height) / 2;
        // Retain the pressed tile's actual bounds through main-panel fades and mid-flight reversals.
        // A new display geometry needs a fresh mapping of that tile into this panel's coordinates.
        if (trigger != null && (source.isEmpty() || !target.equals(fitted.bounds()))) captureSource(panel, trigger);
        target.set(fitted.bounds());
        // A frame clipped to the *destination* cannot draw a source slider outside that frame.
        surface.place(width, height, Gravity.TOP | Gravity.LEFT, 0);
        dialog.place(null, null, Gravity.TOP | Gravity.CENTER_HORIZONTAL, top);
        backdrop.place(null, null, Gravity.TOP | Gravity.CENTER_HORIZONTAL, top);
        return true;
    }

    void render(float progress, boolean visible) {
        ViewGroup root = (ViewGroup) surface.view.get();
        View bg = backdrop.view.get();
        if (root == null || bg == null) return;
        if (root.getAlpha() != (visible ? 1f : 0f)) root.setAlpha(visible ? 1f : 0f);
        float p = Math.max(0f, Math.min(1f, progress));
        if (!visible || (source.isEmpty() && p < 1f) || bg.getWidth() <= 0 || bg.getHeight() <= 0) {
            nativeCoordinates();
            return;
        }
        frame.set(0, 0, bg.getWidth(), bg.getHeight());
        root.offsetDescendantRectToMyCoords(bg, frame);
        // Map the actual native frame, including any window offset, onto the same fraction of
        // the visible tile-to-card path. No separate fade or last-frame position correction.
        float x = lerp(source.left, target.left, p), y = lerp(source.top, target.top, p);
        float sx = lerp(source.width(), target.width(), p) / frame.width();
        float sy = lerp(source.height(), target.height(), p) / frame.height();
        transform(root, sx, sy, x - frame.left * sx, y - frame.top * sy);
    }

    private static float lerp(int from, int to, float progress) { return from + (to - from) * progress; }

    void nativeCoordinates() {
        View root = surface.view.get();
        if (root != null) transform(root, 1f, 1f, 0f, 0f);
    }

    private static void transform(View root, float sx, float sy, float tx, float ty) {
        if (!root.isPivotSet() || root.getPivotX() != 0) root.setPivotX(0);
        if (root.getPivotY() != 0) root.setPivotY(0);
        if (root.getScaleX() != sx) root.setScaleX(sx);
        if (root.getScaleY() != sy) root.setScaleY(sy);
        if (root.getTranslationX() != tx) root.setTranslationX(tx);
        if (root.getTranslationY() != ty) root.setTranslationY(ty);
    }

    void restoreNativePlacement() {
        dialog.restore();
        backdrop.restore();
    }

    void restore() {
        restoreNativePlacement();
        surface.restore();
        View root = surface.view.get();
        if (root == null) return;
        root.setScaleX(scaleX);
        root.setScaleY(scaleY);
        root.setAlpha(alpha);
        root.setTranslationX(translationX);
        root.setTranslationY(translationY);
        if (pivotSet) {
            root.setPivotX(pivotX);
            root.setPivotY(pivotY);
        } else root.resetPivot();
    }

    private static final class Layer {
        final WeakReference<View> view;
        FrameLayout.LayoutParams original, positioned;

        Layer(View view) { this.view = new WeakReference<>(view); }

        void place(Integer width, Integer height, int gravity, int top) {
            View target = view.get();
            if (target == null || !(target.getLayoutParams() instanceof FrameLayout.LayoutParams current)) return;
            if (current != positioned) original = current;
            int w = width == null ? original.width : width;
            int h = height == null ? original.height : height;
            if (current == positioned && current.width == w && current.height == h && current.gravity == gravity
                    && current.leftMargin == 0 && current.topMargin == top && current.rightMargin == 0
                    && current.bottomMargin == 0 && !current.isMarginRelative()) return;
            positioned = new FrameLayout.LayoutParams(w, h, gravity);
            positioned.topMargin = top;
            target.setLayoutParams(positioned);
        }

        void restore() {
            View target = view.get();
            if (target != null && positioned != null && target.getLayoutParams() == positioned)
                target.setLayoutParams(original);
            original = positioned = null;
        }
    }
}
