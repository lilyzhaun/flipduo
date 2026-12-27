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
import android.view.WindowManager;
import android.widget.FrameLayout;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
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
    private static final String LOCAL = "com.miui.circulate.world.sticker.MainCardView";
    private static final int STATUS_BAR_SUB_PANEL = 2017;
    private static Class<?> localCardType;
    private static final WeakHashMap<ViewGroup, WeakReference<CoverFusionWindows>> cards = new WeakHashMap<>();
    private static final Set<CoverFusionWindows> attached = Collections.newSetFromMap(new WeakHashMap<>());
    private final ViewGroup root;
    private final boolean card;
    private final IdentityHashMap<View, Layer> layers = new IdentityHashMap<>();
    private Rect safe;
    private boolean retryBeforeDraw;
    private boolean reported;
    private int containerId = View.NO_ID;
    private CardFrame frame;

    static void install(XposedInterface module, ClassLoader loader) {
        try {
            var constructor = loader.loadClass(CARD).getDeclaredConstructor(Context.class, AttributeSet.class);
            module.hook(constructor).setExceptionMode(PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                bindCard((ViewGroup) chain.getThisObject());
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("MiLink card constructor unavailable", error);
        }
        // MiLink submits application maxBounds again when local or remote content arrives.
        for (String name : new String[]{"addView", "updateViewLayout"}) {
            try {
                Class<?> host = loader.loadClass(CARD);
                Class<?> manager = loader.loadClass("android.view.WindowManagerImpl");
                var submit = manager.getDeclaredMethod(name, View.class, ViewGroup.LayoutParams.class);
                module.hook(submit).setExceptionMode(PROTECTIVE).intercept(chain -> {
                    if (!host.isInstance(chain.getArg(0)) || !(chain.getArg(1) instanceof WindowManager.LayoutParams p)
                            || p.type != STATUS_BAR_SUB_PANEL) return chain.proceed();
                    var binding = bindCard((ViewGroup) chain.getArg(0));
                    if (binding.frame == null) binding.frame = new CardFrame(binding.root, (WindowManager) chain.getThisObject());
                    return binding.frame.submit(chain, p);
                });
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                NativeModule.warning("MiLink card window " + name + " unavailable; using attached layout", error);
            }
        }
        try {
            // Nearby phones supply a local card after the host has already opened. It can be
            // attached to a reused window, independently of the remote InlineContentView path.
            Class<?> host = loader.loadClass(CARD);
            localCardType = loader.loadClass(LOCAL);
            var attach = localCardType.getDeclaredMethod("onAttachedToWindow");
            module.hook(attach).setExceptionMode(PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                View card = (View) chain.getThisObject();
                if (card.getRootView() instanceof ViewGroup window && host.isInstance(window)) {
                    CoverFusionWindows binding = bindCard(window);
                    binding.retryBeforeDraw = true;
                }
                return result;
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("MiLink local card attachment unavailable; using window layout", error);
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
        NativeModule.info("MiLink UI initialized; cover cards enabled=" + CoverFusionControlCenter.enabled());
    }

    static CoverFusionWindows bindCard(ViewGroup root) {
        WeakReference<CoverFusionWindows> reference = cards.get(root);
        CoverFusionWindows binding = reference == null ? null : reference.get();
        if (binding == null) {
            binding = new CoverFusionWindows(root, true);
            cards.put(root, new WeakReference<>(binding));
        }
        return binding;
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
        reported = false;
        onGlobalLayout();
    }

    @Override public void onViewDetachedFromWindow(View v) {
        attached.remove(this);
        if (frame != null) { root.removeCallbacks(frame); frame = null; }
        retryBeforeDraw = false;
        ViewTreeObserver observer = v.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnGlobalLayoutListener(this);
            if (card) observer.removeOnPreDrawListener(this);
        }
        restore();
    }

    @Override public void onGlobalLayout() {
        refreshBounds();
        // Attachment can precede display configuration and the first non-empty layout. Retry
        // once at draw time, without posting a frame or polling metrics while the card is open.
        retryBeforeDraw = card && safe == null && CoverFusionControlCenter.enabled();
    }

    private void refreshBounds() {
        try {
            // A reused card can already be attached when the local content is delivered.
            if (card && frame == null && root.isAttachedToWindow() && root.getRootView() == root
                    && root.getLayoutParams() instanceof WindowManager.LayoutParams p && p.type == STATUS_BAR_SUB_PANEL) {
                WindowManager manager = root.getContext().getSystemService(WindowManager.class);
                if (manager != null) frame = new CardFrame(root, manager);
            }
            boolean enabled = frame == null ? CoverFusionControlCenter.enabled() : frame.onCover();
            if (frame != null) frame.reconcile(enabled);
            safe = enabled ? area() : null;
            if (safe == null) { restore(); return; }
            if (card) layoutCards(); else layoutPage();
        } catch (RuntimeException | LinkageError error) {
            restore();
            NativeModule.warning("MiLink content fit unavailable", error);
        }
    }

    @Override public boolean onPreDraw() {
        if (!card) return true;
        if (retryBeforeDraw) {
            retryBeforeDraw = false;
            refreshBounds();
        } else if (safe != null) {
            // The child list, visibility and measured size can all change after global layout.
            // Reconcile before drawing even if there were no visible children last time.
            try {
                if (CoverFusionControlCenter.enabled()) layoutCards(); else restore();
            } catch (RuntimeException | LinkageError error) {
                restore();
                NativeModule.warning("MiLink card draw fit unavailable", error);
            }
        }
        return true;
    }

    private Rect area() {
        if (card && root.getLayoutParams() instanceof WindowManager.LayoutParams p && p.type != STATUS_BAR_SUB_PANEL) return null;
        Display display = root.getDisplay();
        if (display == null || root.getRootView() != root || root.getWidth() <= 0 || root.getHeight() <= 0) return null;
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        int rotation = display.getRotation();
        int width = metrics.widthPixels, height = metrics.heightPixels;
        if (!CutoutAppConfig.isCoverDisplay(width, height) || width != CoverRotation.width(rotation)) {
            // A service window can report the app's maxBounds here, especially at cold start.
            // Confirm the physical panel independently. Never identify a cover by card size.
            if (!card || (frame == null && !coverPanel(display))) return null;
        }
        DisplayCutout cutout = display.getCutout();
        Insets camera = cutout == null ? Insets.NONE : Insets.of(cutout.getSafeInsetLeft(), cutout.getSafeInsetTop(),
                cutout.getSafeInsetRight(), cutout.getSafeInsetBottom());
        WindowInsets insets = root.getRootWindowInsets();
        Insets bars = insets == null ? Insets.NONE : insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        Rect window = new Rect(at[0], at[1], at[0] + root.getWidth(), at[1] + root.getHeight());
        Rect result = viewport(rotation, camera, bars, window, card ? root.getResources().getDisplayMetrics().density : 0f);
        if (card && !reported && result != null) {
            reported = true;
            NativeModule.info("MiLink cover card: metrics=" + metrics.widthPixels + "x" + metrics.heightPixels
                    + " rotation=" + rotation + " window=" + window + " safe=" + result);
        }
        return result;
    }

    private static boolean coverPanel(Display display) {
        Display.Mode mode = display == null ? null : display.getMode();
        return mode != null && CutoutAppConfig.isCoverDisplay(mode.getPhysicalWidth(), mode.getPhysicalHeight());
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

    private View cardContent(View child) {
        // The phone supplies a full-window MainCardView with its own scale animation and
        // outside-click handler. Only move its centered content, leaving that outer view alone.
        if (localCardType == null || !localCardType.isInstance(child) || child.getLeft() != 0 || child.getTop() != 0
                || child.getWidth() != root.getWidth() || child.getHeight() != root.getHeight()) return child;
        if (containerId == View.NO_ID) containerId = child.getResources().getIdentifier("container_view", "id", PACKAGE);
        View panel = containerId == 0 ? null : child.findViewById(containerId);
        return panel instanceof ViewGroup && panel.getParent() == child && panel.getWidth() > 0 && panel.getHeight() > 0
                && panel.getVisibility() != View.GONE ? panel : child;
    }

    private void layoutCards() {
        int tracked = 0;
        for (int i = 0; i < root.getChildCount(); ++i) {
            View child = root.getChildAt(i);
            if (child instanceof ViewStub || child.getVisibility() == View.GONE) continue;
            if (child.getWidth() <= 0 || child.getHeight() <= 0) continue;
            // Preserve the provider's SurfacePackage dimensions, the full-size tap-to-dismiss
            // background and the host's bottom gesture. Transform the inline parent as a unit.
            View target = cardContent(child);
            Layer layer = layers.get(child);
            if (layer == null || layer.view != target) {
                if (layer != null) layer.restore();
                layer = new Layer(target);
                layers.put(child, layer);
                if (target != child || child instanceof android.widget.inline.InlineContentView) {
                    NativeModule.info("MiLink cover content: " + (target == child ? "inline" : "local")
                            + " window=" + root.getWidth() + "x" + root.getHeight()
                            + " content=" + target.getWidth() + "x" + target.getHeight() + " safe=" + safe);
                }
            }
            layer.fitCard(safe);
            ++tracked;
        }
        if (tracked != layers.size()) layers.entrySet().removeIf(entry -> {
            View v = entry.getKey();
            if (v.getParent() == root && v.getVisibility() != View.GONE && v.getWidth() > 0 && v.getHeight() > 0) return false;
            entry.getValue().restore();
            return true;
        });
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

    /** Only the service's MLKeyEventLayout owns this frame. The provider keeps its own sizes. */
    private static final class CardFrame implements Runnable {
        private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
        private record Submission(WindowManager.LayoutParams params, int nativeWidth, int nativeHeight) {}
        private final ViewGroup root;
        private final WindowManager manager;
        private Submission applied;
        private WindowManager.LayoutParams refreshing;
        private boolean pending;

        CardFrame(ViewGroup root, WindowManager manager) {
            this.root = root;
            this.manager = manager;
        }

        private boolean onCover() {
            return CoverFusionControlCenter.enabled()
                    && coverPanel(root.isAttachedToWindow() ? root.getDisplay() : manager.getDefaultDisplay());
        }

        private Submission prepare(WindowManager.LayoutParams request) {
            boolean own = applied != null && request == applied.params;
            int w = own && request.width == MATCH ? applied.nativeWidth : request.width;
            int h = own && request.height == MATCH ? applied.nativeHeight : request.height;
            boolean fit = onCover();
            int width = fit ? MATCH : w, height = fit ? MATCH : h;
            if (request.width == width && request.height == height) return new Submission(request, w, h);
            // Never change MiLink's cached params: it reuses the same object for several cards.
            var copy = new WindowManager.LayoutParams();
            copy.copyFrom(request);
            copy.width = width;
            copy.height = height;
            return new Submission(copy, w, h);
        }

        private void accepted(Submission next) {
            // An unsuccessful or superseded submission must not lose the last native request.
            if (root.getLayoutParams() == next.params) {
                applied = next.params.width != next.nativeWidth || next.params.height != next.nativeHeight ? next : null;
            }
        }

        Object submit(XposedInterface.Chain chain, WindowManager.LayoutParams request) throws Throwable {
            if (request == refreshing) return chain.proceed();
            Submission next;
            try {
                next = prepare(request);
            } catch (RuntimeException | LinkageError error) {
                NativeModule.warning("MiLink card frame unavailable; using native request", error);
                return chain.proceed();
            }
            Object result = next.params == request ? chain.proceed() : chain.proceed(new Object[]{root, next.params});
            accepted(next);
            return result;
        }

        private WindowManager.LayoutParams current() {
            if (!root.isAttachedToWindow() || !(root.getLayoutParams() instanceof WindowManager.LayoutParams p)
                    || p.type != STATUS_BAR_SUB_PANEL) return null;
            return p;
        }

        void reconcile(boolean fit) {
            // A fold or preference change need not cause another MiLink submission. Never
            // perform a nested window update during a layout traversal.
            if (pending || refreshing != null) return;
            var p = current();
            if (p != null && (fit ? p.width != MATCH || p.height != MATCH : applied != null && p == applied.params)) {
                pending = root.post(this);
            }
        }

        @Override public void run() {
            pending = false;
            try {
                var p = current();
                if (p == null) return;
                var next = prepare(p);
                if (next.params == p) return;
                refreshing = next.params;
                manager.updateViewLayout(root, refreshing);
                accepted(next);
            } catch (RuntimeException | LinkageError error) {
                NativeModule.warning("MiLink card frame refresh unavailable", error);
            } finally {
                refreshing = null;
            }
        }
    }

    private static final class Layer {
        final View view;
        int width, height, appliedWidth, appliedHeight;
        float sx, sy, tx, ty, appliedX, appliedY, appliedTx, appliedTy;
        float scale, centerX, centerY;
        private Rect fittedArea;
        private int fittedWidth, fittedHeight;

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

        void fitCard(Rect area) {
            int w = view.getWidth(), h = view.getHeight();
            if (w == fittedWidth && h == fittedHeight && area.equals(fittedArea)) {
                apply(); // The host may have changed the pivot or animated its own scale.
                return;
            }
            var fit = CoverDetailGeometry.fitSliderPanel(area, w, h);
            if (fit == null) return;
            fittedArea = area; fittedWidth = w; fittedHeight = h;
            place(fit.bounds(), fit.scale());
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
