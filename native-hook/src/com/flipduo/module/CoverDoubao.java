// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;

/** Doubao 1.5.11 uses a cached physical short edge for both native keys and the candidate strip.
 * Keep its real window width, bottom padding, touch dispatch and saved portrait sizes intact. */
final class CoverDoubao {
    static final String SERVICE = "com.bytedance.android.doubaoime/.ImeService";
    private static final String KEYBOARD = "com.bytedance.android.input.keyboard.";
    private final Field root, board, area, keys, toolbar, whole, drag;
    private final Field fixedWidth, fixedHeight, windowName, modelScale, baseHeight;
    private final Method measure, layout, scaleForHeight, refreshBase, deviceScale, pixelScale;
    private View decor;
    private Target target;
    private Panel panel;
    private float layoutScale;
    private CandidateRows candidates;

    record Target(int percent, int limit) {
        // The candidate strip is inside the board. Only the space outside it is additional.
        Size fit(int height, int candidates, int extra, float scale) {
            if (height <= 0 || candidates <= 0 || candidates >= height || !(scale > 0)) return null;
            int available = limit - Math.max(0, extra);
            int fitted = Math.min(Math.round(height * (percent / 100f)), available);
            if (fitted < height * 0.45f) return null; // leave very tall secondary panels to side fallback
            float ratio = (float) fitted / height;
            return new Size(fitted, Math.round(candidates * ratio), scale * ratio);
        }
    }
    record Size(int height, int candidates, float scale) {}
    private record Panel(View input, View keyboard, View strip, Size size) {}

    private record Parts(View board, View area, View keyboard, View strip, Size size) {}

    static CoverDoubao install(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        CoverDoubao adapter = new CoverDoubao(loader.loadClass(KEYBOARD + "InputView"),
                loader.loadClass(KEYBOARD + "areacontrol.InputViewRoot"), loader.loadClass(KEYBOARD + "KeyboardView"),
                loader.loadClass(KEYBOARD + "areacontrol.InputViewModel"), loader.loadClass("lm.b"));
        adapter.attach(module);
        try {
            // Resolve this independently: an updated toolbar must not disable the keyboard adapter.
            CandidateRows rows = adapter.new CandidateRows(loader);
            rows.attach(module);
            adapter.candidates = rows;
            NativeModule.info("Doubao cover candidate rows ready");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            NativeModule.warning("Doubao candidate rows unavailable; retaining keyboard sizing", unavailable);
        }
        return adapter;
    }

    private CoverDoubao(Class<?> input, Class<?> container, Class<?> keyboard, Class<?> model, Class<?> pixels)
            throws ReflectiveOperationException {
        if (!FrameLayout.class.isAssignableFrom(input) || !FrameLayout.class.isAssignableFrom(container)
                || !RelativeLayout.class.isAssignableFrom(keyboard)) throw new NoSuchMethodException("Doubao view types");
        root = field(input, "d", container, false);
        whole = field(container, "g", LinearLayout.class, false);
        board = field(container, "h", LinearLayout.class, false);
        area = field(container, "n", RelativeLayout.class, false);
        keys = field(container, "o", keyboard, false);
        toolbar = field(container, "H", FrameLayout.class, false);
        drag = field(container, "m", View.class, false);
        fixedWidth = field(keyboard, "mWidth", int.class, false);
        fixedHeight = field(keyboard, "mHeight", int.class, false);
        windowName = field(keyboard, "mWindowName", String.class, false);
        modelScale = field(model, "a", float.class, true);
        baseHeight = field(model, "k", int.class, true);
        measure = input.getDeclaredMethod("onMeasure", int.class, int.class);
        layout = input.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class);
        scaleForHeight = keyboard.getDeclaredMethod("updateScaleForHeight", int.class);
        refreshBase = keyboard.getDeclaredMethod("refreshBaseScaleForConfiguration");
        deviceScale = keyboard.getDeclaredMethod("getDeviceScale");
        pixelScale = pixels.getDeclaredMethod("a");
        if (pixelScale.getReturnType() != float.class || !Modifier.isStatic(pixelScale.getModifiers())
                || deviceScale.getReturnType() != float.class || scaleForHeight.getReturnType() != void.class
                || refreshBase.getReturnType() != void.class) throw new NoSuchMethodException("Doubao scale contract");
    }

    private static Field field(Class<?> owner, String name, Class<?> type, boolean shared)
            throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(name);
        if (f.getType() != type || Modifier.isStatic(f.getModifiers()) != shared) throw new NoSuchFieldException(name);
        f.setAccessible(true);
        return f;
    }

    private void attach(NativeModule module) {
        // The measure hook activates the others. A partial installation remains inert.
        hook(module, pixelScale, chain -> onMain() && layoutScale > 0 ? layoutScale : chain.proceed());
        hook(module, deviceScale, chain -> activeKey(chain) ? panel.size.scale : chain.proceed());
        hook(module, scaleForHeight, this::drawScale);
        hook(module, refreshBase, this::drawScale);
        hook(module, layout, chain -> {
            if (!onMain() || panel == null || chain.getThisObject() != panel.input) return chain.proceed();
            float prior = layoutScale;
            layoutScale = panel.size.scale;
            try { return chain.proceed(); }
            finally { layoutScale = prior; }
        });
        hook(module, measure, this::measureInput);
        NativeModule.info("Doubao cover keyboard adapter ready");
    }

    private static void hook(NativeModule module, Method method, XposedInterface.Hooker callback) {
        module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(callback);
    }

    private static boolean onMain() { return Looper.myLooper() == Looper.getMainLooper(); }

    private boolean activeKey(XposedInterface.Chain chain) {
        return onMain() && panel != null && chain.getThisObject() == panel.keyboard;
    }

    // 1.5.11 lays out the pinyin, gap, word row and bottom padding separately (18+2+30+7).
    // The list is added lazily. Typing and RecyclerView scrolling can resize it *after* InputView.layout.
    private final class CandidateRows {
        private static final String TOOLBAR = "com.bytedance.common_biz.tool_bar.view.";
        private final Class<?> list;
        private final Field owner, pinyinDp, pinyinText, content, ending;
        private final Method rows, rebind, create, bind, icon;
        private FrameLayout fitted;

        CandidateRows(ClassLoader loader) throws ReflectiveOperationException {
            list = loader.loadClass(TOOLBAR + "views.CandidateListView");
            Class<?> adapter = loader.loadClass(TOOLBAR + "views.CandidateListView$g");
            Class<?> holder = loader.loadClass("androidx.recyclerview.widget.RecyclerView$ViewHolder");
            Class<?> arrow = loader.loadClass(TOOLBAR + "widgets.DividerArrowEndingView");
            if (!LinearLayout.class.isAssignableFrom(list) || !LinearLayout.class.isAssignableFrom(arrow))
                throw new NoSuchMethodException("Doubao candidate views");
            owner = field(adapter, "e", list, false);
            pinyinDp = field(list, "N0", float.class, false);
            pinyinText = field(list, "j", TextView.class, false);
            content = field(list, "l", LinearLayout.class, false);
            ending = field(list, "h", arrow, false);
            rows = list.getDeclaredMethod("m");
            rebind = list.getDeclaredMethod("M");
            icon = arrow.getDeclaredMethod("a");
            create = adapter.getDeclaredMethod("onCreateViewHolder", ViewGroup.class, int.class);
            bind = adapter.getDeclaredMethod("onBindViewHolder", holder, int.class);
            for (Method method : new Method[]{rows, rebind, icon, create, bind}) {
                if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != (method == create ? holder : void.class))
                    throw new NoSuchMethodException("Doubao candidate sizing: " + method.getName());
            }
        }

        void attach(NativeModule module) {
            hook(module, create, chain -> scoped(chain, false));
            hook(module, bind, chain -> scoped(chain, false));
            hook(module, rows, chain -> scoped(chain, true));
        }

        private Object scoped(XposedInterface.Chain chain, boolean sizing) throws Throwable {
            if (!onMain() || candidates != this || panel == null) return chain.proceed();
            View view = (View) (sizing ? chain.getThisObject() : owner.get(chain.getThisObject()));
            if (view == null || view.getParent() != panel.strip || view.getRootView() != decor) return chain.proceed();
            float prior = layoutScale;
            layoutScale = panel.size.scale;
            try {
                // N0 caches dp only. The same 14 dp must be converted again after a scale change.
                if (sizing && ((TextView) pinyinText.get(view)).getTextSize() != pinyinDp.getFloat(view) * layoutScale)
                    pinyinDp.setFloat(view, -1f);
                Object result = chain.proceed();
                if (sizing && panel != null) fitPadding(view, panel.size.candidates);
                return result;
            } finally { layoutScale = prior; }
        }

        // The four dp values round independently. Let bottom padding absorb a spare pixel or two
        // instead of clipping the highlight or changing the row height used for touch dispatch.
        private void fitPadding(View view, int budget) throws IllegalAccessException {
            LinearLayout body = (LinearLayout) content.get(view);
            if (body.getChildCount() != 2) return;
            int left = budget - body.getPaddingTop();
            for (int i = 0; i < 2; i++) {
                View child = body.getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                if (!(child.getLayoutParams() instanceof LinearLayout.LayoutParams lp) || lp.height <= 0) return;
                left -= lp.height + lp.topMargin + lp.bottomMargin;
            }
            if (left >= 0 && left < body.getPaddingBottom())
                body.setPadding(body.getPaddingLeft(), body.getPaddingTop(), body.getPaddingRight(), left);
        }

        // Some dimensions of DividerArrowEndingView are only assigned by its constructor.
        private void sizeEnding(View view, float scale) throws ReflectiveOperationException {
            LinearLayout end = (LinearLayout) ending.get(view);
            if (end == null || !(end.getChildAt(0) instanceof LinearLayout box) || box.getChildCount() != 2
                    || !(box.getChildAt(1) instanceof ImageView)) return;
            ViewGroup.LayoutParams container = box.getLayoutParams();
            int width = Math.round(40 * scale), height = Math.round(30 * scale);
            if (container.width == width && container.height == height
                    && box.getChildAt(1).getLayoutParams().height <= height) return;
            container.width = width; container.height = height;
            box.forceLayout();
            View divider = box.getChildAt(0);
            divider.getLayoutParams().width = Math.round(scale);
            divider.getLayoutParams().height = Math.round(20 * scale);
            divider.forceLayout();
            end.setPaddingRelative(0, 0, Math.round(4 * scale), 0);
            icon.invoke(end); // The host owns the icon, its current mode and touch handling.
        }

        void update(FrameLayout strip, boolean changed) {
            if (strip == null && fitted == null) return;
            FrameLayout host = strip != null ? strip : fitted;
            fitted = strip;
            try {
                float scale = strip == null ? (float) pixelScale.invoke(null) : layoutScale;
                for (int i = 0; i < host.getChildCount(); i++) {
                    View view = host.getChildAt(i);
                    if (!list.isInstance(view) || (!changed && view.getVisibility() == View.GONE)) continue;
                    sizeEnding(view, scale);
                    if (changed || !view.isLaidOut()) {
                        pinyinDp.setFloat(view, -1f);
                        rows.invoke(view);
                        // Doubao's own guarded rebind handles a scrolling or busy recycler. Never notify per keystroke.
                        if (view.isLaidOut()) rebind.invoke(view);
                    }
                    if (strip != null) fitPadding(view, panel.size.candidates);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                candidates = null;
                NativeModule.warning("Cannot refresh Doubao candidate rows; retaining keyboard sizing", unavailable);
            }
        }
    }

    // The stock renderer otherwise clamps stretch to 80% of the old phone keyboard.
    // Only lend it the new base during its own scale calculation and nativeOnScale call.
    private Object drawScale(XposedInterface.Chain chain) throws Throwable {
        if (!activeKey(chain)) return chain.proceed();
        float scale = modelScale.getFloat(null);
        int height = baseHeight.getInt(null);
        try {
            modelScale.setFloat(null, panel.size.scale);
            baseHeight.setInt(null, panel.size.height);
            return chain.proceed();
        } finally {
            baseHeight.setInt(null, height);
            modelScale.setFloat(null, scale);
        }
    }

    boolean sync(View window, CoverImeBounds bounds, boolean wide, int percent) {
        Target next = bounds == null ? null : new Target(percent,
                wide ? bounds.bottomStripHeight() - 8 : bounds.height());
        if (next == null) window = null;
        if (window == decor && Objects.equals(next, target)) return false;
        if (panel != null) {
            panel.keyboard.requestLayout();
            panel.strip.requestLayout();
            panel = null;
        }
        if (candidates != null && window != decor) candidates.update(null, true);
        target = next;
        decor = window;
        if (window != null) requestInput(window);
        return true;
    }

    // The decor can keep the same dimensions when only the slider changes.
    private boolean requestInput(View view) {
        if (root.getDeclaringClass().isInstance(view)) {
            view.requestLayout();
            return true;
        }
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) if (requestInput(group.getChildAt(i))) return true;
        return false;
    }

    private Parts resolve(View input) throws IllegalAccessException {
        View container = (View) root.get(input);
        if (container == null || container.getParent() != input || container.getVisibility() != View.VISIBLE)
            return null;
        View handle = (View) drag.get(container);
        View key = (View) keys.get(container);
        View bar = (View) toolbar.get(container);
        View main = (View) area.get(container);
        View outer = (View) board.get(container);
        View body = (View) whole.get(container);
        if (handle == null || handle.getVisibility() == View.VISIBLE || key == null || bar == null
                || main == null || outer == null || body == null || key.getParent() != main
                || key.getVisibility() != View.VISIBLE || !"soft_view".equals(windowName.get(key)))
            return null;
        ViewGroup.LayoutParams h = outer.getLayoutParams(), n = main.getLayoutParams();
        ViewGroup.LayoutParams t = bar.getLayoutParams(), k = key.getLayoutParams();
        if (h == null || n == null || t == null || k == null || h.height <= 0 || n.height <= 0)
            return null;
        int extra = body.getPaddingBottom() + (h instanceof ViewGroup.MarginLayoutParams m ? m.bottomMargin : 0);
        extra = Math.max(extra, input.getMeasuredHeight() - outer.getMeasuredHeight());
        int gap = Math.max(0, h.height - n.height);
        Size size = target.fit(n.height, t.height, extra + gap, modelScale.getFloat(null));
        return size == null ? null : new Parts(outer, main, key, bar, size);
    }

    private Object measureInput(XposedInterface.Chain chain) throws Throwable {
        View input = (View) chain.getThisObject();
        if (!onMain() || target == null || input.getRootView() != decor) return chain.proceed();
        Panel previous = panel;
        panel = null;
        Parts parts = resolve(input);
        if (parts == null) {
            // Floating mode can reuse the same MeasureSpecs. Discard the last fitted child sizes.
            if (candidates != null) candidates.update(null, true);
            if (previous != null && previous.input == input) {
                forcePath(previous.keyboard, input);
                forcePath(previous.strip, input);
            }
            return chain.proceed();
        }
        View key = parts.keyboard, bar = parts.strip;
        ViewGroup.LayoutParams h = parts.board.getLayoutParams(), n = parts.area.getLayoutParams();
        ViewGroup.LayoutParams t = bar.getLayoutParams(), k = key.getLayoutParams();
        Size size = parts.size;
        panel = new Panel(input, key, bar, size);
        boolean changed = !panel.equals(previous);
        if (changed) {
            forcePath(key, input);
            forcePath(bar, input);
            NativeModule.info("Doubao cover board=" + size.height + " candidates=" + size.candidates);
        }
        // Work with the host's current dimensions each pass, never the previous scaled result.
        int boardH = h.height, areaH = n.height, barH = t.height, keyH = k.height, keyW = k.width;
        int width = fixedWidth.getInt(key), height = fixedHeight.getInt(key);
        float prior = layoutScale;
        try {
            layoutScale = size.scale;
            h.height = size.height + Math.max(0, boardH - areaH);
            n.height = size.height;
            t.height = size.candidates;
            if (candidates != null) candidates.update((FrameLayout) bar, changed);
            // resizeView may have left the previous orientation's exact pixels in both places.
            k.width = ViewGroup.LayoutParams.MATCH_PARENT;
            k.height = ViewGroup.LayoutParams.MATCH_PARENT;
            fixedWidth.setInt(key, 0);
            fixedHeight.setInt(key, 0);
            return chain.proceed();
        } finally {
            layoutScale = prior;
            h.height = boardH;
            n.height = areaH;
            t.height = barH;
            k.width = keyW;
            k.height = keyH;
            fixedWidth.setInt(key, width);
            fixedHeight.setInt(key, height);
        }
    }

    private static void forcePath(View child, View input) {
        for (View v = child; v != input && v != null; v = v.getParent() instanceof View p ? p : null)
            v.forceLayout();
    }
}
