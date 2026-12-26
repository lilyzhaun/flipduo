// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.app.Activity;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import io.github.libxposed.api.XposedInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.WeakHashMap;
import static io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE;

/** The floating card and the device list are separate windows in MiLink's UI process. */
final class CoverFusionWindows implements View.OnAttachStateChangeListener, ViewTreeObserver.OnGlobalLayoutListener,
        ViewTreeObserver.OnPreDrawListener {
    static final String PACKAGE = "com.milink.service";
    static final String ACTIVITY = "com.miui.circulate.world.CirculateWorldActivity";
    private static final String CARD = "com.milink.cardframelibrary.host.view.MLKeyEventLayout";
    private static final Set<CoverFusionWindows> attached = Collections.newSetFromMap(new WeakHashMap<>());
    private final ViewGroup root;
    private final boolean card;
    private final IdentityHashMap<View, Layer> layers = new IdentityHashMap<>();
    private Rect safe;

    static void install(XposedInterface module, ClassLoader loader) {
        try {
            var constructor = loader.loadClass(CARD).getDeclaredConstructor(Context.class, AttributeSet.class);
            module.hook(constructor).setExceptionMode(PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                new CoverFusionWindows((ViewGroup) chain.getThisObject(), true);
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("MiLink floating card unavailable; original card retained", error);
        }
        try {
            var create = loader.loadClass(ACTIVITY).getDeclaredMethod("onCreate", Bundle.class);
            module.hook(create).setExceptionMode(PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                Activity page = (Activity) chain.getThisObject();
                if (!page.isFinishing() && page.getClass().getName().equals(ACTIVITY)
                        && page.getWindow().getDecorView() instanceof ViewGroup decor)
                    new CoverFusionWindows(decor, false);
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("MiLink device list unavailable; original page retained", error);
        }
    }

    CoverFusionWindows(ViewGroup root, boolean card) {
        this.root = root;
        this.card = card;
        root.addOnAttachStateChangeListener(this);
        if (root.isAttachedToWindow()) onViewAttachedToWindow(root);
    }

    static void refresh() {
        for (CoverFusionWindows window : new ArrayList<>(attached)) window.onGlobalLayout();
    }

    @Override public void onViewAttachedToWindow(View v) {
        if (!attached.add(this)) return;
        v.getViewTreeObserver().addOnGlobalLayoutListener(this);
        if (card) v.getViewTreeObserver().addOnPreDrawListener(this);
        onGlobalLayout();
    }

    @Override public void onViewDetachedFromWindow(View v) {
        attached.remove(this);
        ViewTreeObserver observer = v.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnGlobalLayoutListener(this);
            if (card) observer.removeOnPreDrawListener(this);
        }
        restore();
    }

    @Override public void onGlobalLayout() {
        try {
            safe = CoverFusionControlCenter.enabled() ? area() : null;
            if (safe == null) { restore(); return; }
            if (card) layoutCards(); else layoutPage();
        } catch (RuntimeException | LinkageError error) {
            restore();
            NativeModule.warning("MiLink content fit unavailable", error);
        }
    }

    @Override public boolean onPreDraw() {
        // The OEM loading/error animation may write fresh scale values between layouts.
        if (safe != null && card) for (Layer layer : layers.values()) layer.apply();
        return true;
    }

    private Rect area() {
        Display display = root.getDisplay();
        if (display == null || root.getRootView() != root || root.getWidth() <= 0 || root.getHeight() <= 0) return null;
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        int rotation = display.getRotation();
        int width = metrics.widthPixels, height = metrics.heightPixels;
        if (!CutoutAppConfig.isCoverDisplay(width, height) || width != CoverRotation.width(rotation)) return null;
        DisplayCutout cutout = display.getCutout();
        Insets camera = cutout == null ? Insets.NONE : Insets.of(cutout.getSafeInsetLeft(), cutout.getSafeInsetTop(),
                cutout.getSafeInsetRight(), cutout.getSafeInsetBottom());
        WindowInsets insets = root.getRootWindowInsets();
        Insets bars = insets == null ? Insets.NONE : insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        Rect window = new Rect(at[0], at[1], at[0] + root.getWidth(), at[1] + root.getHeight());
        return viewport(rotation, camera, bars, window, card ? root.getResources().getDisplayMetrics().density : 0f);
    }

    static Rect viewport(int rotation, Insets camera, Insets bars, Rect window, float gapDensity) {
        int width = CoverRotation.width(rotation), height = CoverRotation.height(rotation);
        // The cover column is also needed when the app receives a cutout-free compatibility frame.
        Rect column = CoverRotation.map(new Rect(0, 0, CoverGeometry.WIDTH - CoverGeometry.COLUMN, CoverGeometry.HEIGHT), rotation);
        Insets limits = Insets.max(camera, Insets.of(column.left, column.top, width - column.right, height - column.bottom));
        // An activity already confined by the system owns its own bar insets and content size.
        if (gapDensity == 0 && window.left >= limits.left && window.top >= limits.top
                && window.right <= width - limits.right && window.bottom <= height - limits.bottom)
            return new Rect(0, 0, window.width(), window.height());
        Rect safe = CoverDetailGeometry.area(width, height, Math.max(limits.left, window.left + bars.left),
                Math.max(limits.top, window.top + bars.top), Math.max(limits.right, width - window.right + bars.right),
                Math.max(limits.bottom, height - window.bottom + bars.bottom), gapDensity);
        if (safe == null || !safe.intersect(window)) return null;
        safe.offset(-window.left, -window.top);
        return safe;
    }

    private void layoutCards() {
        layers.entrySet().removeIf(entry -> {
            View v = entry.getKey();
            if (v.getParent() == root && v.getVisibility() != View.GONE) return false;
            entry.getValue().restore();
            return true;
        });
        for (int i = 0; i < root.getChildCount(); ++i) {
            View child = root.getChildAt(i);
            if (child instanceof ViewStub || child.getVisibility() == View.GONE) continue;
            var fit = CoverDetailGeometry.fitSliderPanel(safe, child.getWidth(), child.getHeight());
            if (fit == null) continue;
            // Preserve the provider's SurfacePackage dimensions, the full-size tap-to-dismiss
            // background and the host's bottom gesture. Transform the inline parent as a unit.
            layers.computeIfAbsent(child, Layer::new).place(fit.bounds(), fit.scale());
        }
    }

    private void layoutPage() {
        // Include MIUIX's action bar and content in one coordinate space. Leave DecorView's
        // navigation/status backgrounds and its window attributes alone.
        View page = root.findViewById(android.R.id.content);
        while (page != null && page.getParent() instanceof View parent && parent != root) page = parent;
        if (!layers.containsKey(page)) restoreLayers();
        if (page == null || page.getParent() != root || !(page.getLayoutParams() instanceof FrameLayout.LayoutParams p)) return;
        Rect available = new Rect(root.getPaddingLeft() + p.leftMargin, root.getPaddingTop() + p.topMargin,
                root.getWidth() - root.getPaddingRight() - p.rightMargin, root.getHeight() - root.getPaddingBottom() - p.bottomMargin);
        Rect target = new Rect(safe);
        if (!target.intersect(available) || target.equals(available)) { restoreLayers(); return; }
        Layer layer = layers.computeIfAbsent(page, Layer::new);
        // Keep the native layout across the constrained axis. Re-measure the scrollable axis
        // to fill the viewport, avoiding a letterboxed page or a clipped last row.
        float scale = Math.min((float) target.width() / available.width(), (float) target.height() / available.height());
        layer.resize(Math.round(target.width() / scale), Math.round(target.height() / scale));
        layer.place(target, scale);
    }

    private void restoreLayers() {
        for (Layer layer : layers.values()) layer.restore();
        layers.clear();
    }

    private void restore() { safe = null; restoreLayers(); }

    private static final class Layer {
        final View view;
        int width, height, appliedWidth, appliedHeight;
        float sx, sy, tx, ty, appliedX, appliedY, appliedTx, appliedTy;
        float scale, centerX, centerY;

        Layer(View v) {
            view = v;
            width = appliedWidth = v.getLayoutParams().width;
            height = appliedHeight = v.getLayoutParams().height;
            sx = appliedX = v.getScaleX(); sy = appliedY = v.getScaleY();
            tx = appliedTx = v.getTranslationX(); ty = appliedTy = v.getTranslationY();
        }

        void resize(int w, int h) {
            ViewGroup.LayoutParams p = view.getLayoutParams();
            if (p.width != appliedWidth) width = p.width;
            if (p.height != appliedHeight) height = p.height;
            appliedWidth = w; appliedHeight = h;
            if (p.width == w && p.height == h) return;
            p.width = w; p.height = h;
            view.setLayoutParams(p);
        }

        void place(Rect bounds, float ratio) {
            centerX = bounds.exactCenterX(); centerY = bounds.exactCenterY(); scale = ratio;
            apply();
        }

        void apply() {
            if (view.getScaleX() != appliedX) sx = view.getScaleX();
            if (view.getScaleY() != appliedY) sy = view.getScaleY();
            if (view.getTranslationX() != appliedTx) tx = view.getTranslationX();
            if (view.getTranslationY() != appliedTy) ty = view.getTranslationY();
            appliedX = Math.min(1f, sx) * scale; appliedY = Math.min(1f, sy) * scale;
            appliedTx = centerX - view.getLeft() - view.getPivotX() - (view.getWidth() * .5f - view.getPivotX()) * appliedX;
            appliedTy = centerY - view.getTop() - view.getPivotY() - (view.getHeight() * .5f - view.getPivotY()) * appliedY;
            if (view.getScaleX() != appliedX) view.setScaleX(appliedX);
            if (view.getScaleY() != appliedY) view.setScaleY(appliedY);
            if (view.getTranslationX() != appliedTx) view.setTranslationX(appliedTx);
            if (view.getTranslationY() != appliedTy) view.setTranslationY(appliedTy);
        }

        void restore() {
            if (view.getScaleX() == appliedX) view.setScaleX(sx);
            if (view.getScaleY() == appliedY) view.setScaleY(sy);
            if (view.getTranslationX() == appliedTx) view.setTranslationX(tx);
            if (view.getTranslationY() == appliedTy) view.setTranslationY(ty);
            ViewGroup.LayoutParams p = view.getLayoutParams();
            if (p != null && (width != appliedWidth || height != appliedHeight)) {
                if (p.width == appliedWidth) p.width = width;
                if (p.height == appliedHeight) p.height = height;
                view.setLayoutParams(p);
            }
        }
    }
}
