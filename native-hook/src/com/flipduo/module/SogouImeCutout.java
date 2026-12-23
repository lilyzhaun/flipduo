// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.inputmethodservice.InputMethodService;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** OEM light candidate_flip_bg.png has an opaque white hole; the dark asset has transparent pixels.
 * Clip that exact existing bitmap's white runs out of the entire keyboard subtree, including its
 * background drawer. No replacement bitmap/layer/window, no drawing-time IPC, no layout/input change.
 * Remove when the OEM fixes the light asset. Unknown skins/interfaces retain their original drawing.
 */
final class SogouImeCutout {
    static final String PACKAGE = "com.sohu.inputmethod.sogou.xiaomi";
    private static final String KEYBOARD = "com.sogou.core.ui.window.StyleConstraintLayout";
    private static SogouImeCutout instance;
    private final NativeModule module;
    private final ClassLoader packageLoader;
    private final Map<ViewGroup, Clip> roots = new WeakHashMap<>();
    private final Map<Class<?>, Theme> themes = new HashMap<>();
    private Method lastInsetsState, displayFrame, displayCutout;

    private record Theme(Field defaultTheme, Method bitmap) {}

    private static final class Clip {
        final Theme theme;
        Clip(Theme theme) { this.theme = theme; }
        Path path;
        Bitmap source;
        Rect area;
        int cameraWidth;
        boolean drawn;
        String status;
        void clear() { path = null; source = null; area = null; drawn = false; }
        void report(String next) {
            if (next.equals(status)) return;
            status = next;
            NativeModule.info("v231 Sogou cutout " + next);
        }
    }

    static void install(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        instance = new SogouImeCutout(module, loader);
    }
    static void refresh() { if (instance != null) instance.refreshRoots(); }

    private SogouImeCutout(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        this.module = module;
        packageLoader = loader;
        // Same client-side InsetsController contract already used by CoverImeBounds.
        // Some compatibility windows consume the public cutout while retaining the dispatched state.
        try {
            Class<?> state = Class.forName("android.view.InsetsState");
            displayFrame = state.getMethod("getDisplayFrame");
            displayCutout = state.getMethod("getDisplayCutout");
            lastInsetsState = Class.forName("android.view.InsetsController").getMethod("getLastDispatchedState");
        } catch (ReflectiveOperationException missing) {
            NativeModule.warning("Sogou dispatched insets unavailable; using public window insets", missing);
        }
        // Sogou can replace its class loader after package startup. Its service hands the
        // actual keyboard to Android here, even if its constructor chain was inlined.
        module.hook(InputMethodService.class.getDeclaredMethod("setInputView", View.class))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    if (chain.getArg(0) instanceof ViewGroup root && KEYBOARD.equals(root.getClass().getName()))
                        track(root);
                    return result;
                });
        // Preserve the IME's listener. Insets can also reach an already-created keyboard.
        module.hook(ViewGroup.class.getDeclaredMethod("dispatchApplyWindowInsets", WindowInsets.class))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    ViewGroup root = (ViewGroup) chain.getThisObject();
                    if (KEYBOARD.equals(root.getClass().getName())) track(root);
                    return result;
                });
        module.hook(InputMethodService.class.getDeclaredMethod("onConfigurationChanged", Configuration.class))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed(); refreshRoots(); return result;
                });
        NativeModule.info("v231 Sogou input view hooks installed");
    }

    private Theme bind(Class<?> host) throws ReflectiveOperationException {
        ClassLoader loader = host.getClassLoader();
        Class<?> candidate = loader.loadClass("com.sohu.inputmethod.main.view.IMEInputCandidateViewContainer");
        Class<?> stockDrawable = loader.loadClass("com.sogou.theme.data.drawable.e");
        Field defaultTheme = candidate.getDeclaredField("mIsDefaultTheme"); defaultTheme.setAccessible(true);
        Method bitmap = stockDrawable.getDeclaredMethod("l"); bitmap.setAccessible(true);
        Method draw = host.getDeclaredMethod("draw", Canvas.class);
        if (bitmap.getReturnType() != Bitmap.class || defaultTheme.getType() != boolean.class)
            throw new NoSuchMethodException("Incompatible Sogou candidate theme");
        // Theme changes may replace the bitmap without changing the candidate view's size.
        for (Method method : candidate.getDeclaredMethods()) if (method.getName().equals("setTheme"))
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed(); refreshRoots(); return result;
            });
        module.hook(draw)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Clip clip = roots.get((ViewGroup) chain.getThisObject());
                    Path hole = clip == null ? null : clip.path;
                    if (!NativeModule.config().enabled || hole == null) return chain.proceed();
                    Canvas canvas = (Canvas) chain.getArg(0); int save = canvas.save();
                    try {
                        canvas.clipOutPath(hole);
                        Object result = chain.proceed();
                        if (!clip.drawn) { clip.drawn = true; clip.report("applied"); }
                        return result;
                    } finally { canvas.restoreToCount(save); }
                });
        NativeModule.info("v231 Sogou keyboard bound; loaderChanged=" + (loader != packageLoader));
        return new Theme(defaultTheme, bitmap);
    }
    private void track(ViewGroup root) {
        if (roots.containsKey(root)) {
            if (root.isAttachedToWindow()) root.post(() -> prepare(root));
            return;
        }
        Class<?> host = root.getClass();
        if (!themes.containsKey(host)) {
            try { themes.put(host, bind(host)); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                themes.put(host, null);
                NativeModule.warning("Sogou keyboard interface unavailable; retaining stock drawing", error);
            }
        }
        Theme theme = themes.get(host);
        if (theme == null) return;
        roots.put(root, new Clip(theme));
        ViewTreeObserver.OnGlobalLayoutListener layout = () -> prepare(root);
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                view.getViewTreeObserver().addOnGlobalLayoutListener(layout);
                view.post(() -> prepare(root));
            }
            @Override public void onViewDetachedFromWindow(View view) {
                view.getViewTreeObserver().removeOnGlobalLayoutListener(layout);
                roots.get(root).clear();
            }
        };
        root.addOnAttachStateChangeListener(listener);
        if (root.isAttachedToWindow()) listener.onViewAttachedToWindow(root);
    }
    private void refreshRoots() {
        for (ViewGroup root : new ArrayList<>(roots.keySet())) {
            roots.get(root).clear();
            root.post(() -> { prepare(root); root.invalidate(); });
        }
    }
    private DisplayCutout cutout(ViewGroup root) throws ReflectiveOperationException {
        View decor = root.getRootView();
        int[] origin = new int[2]; decor.getLocationOnScreen(origin);
        // WindowInsets cutouts are window-local. Only use them on a full, unscaled cover window.
        if (origin[0] != 0 || origin[1] != 0 || !CutoutAppConfig.isCoverDisplay(decor.getWidth(), decor.getHeight())) return null;
        WindowInsets insets = root.getRootWindowInsets();
        DisplayCutout cutout = insets == null ? null : insets.getDisplayCutout();
        if (cutout != null && !cutout.getBoundingRects().isEmpty()) return cutout;
        Object controller = root.getWindowInsetsController();
        if (lastInsetsState != null && lastInsetsState.getDeclaringClass().isInstance(controller)) {
            Object state = lastInsetsState.invoke(controller);
            if (state != null && new Rect(0, 0, decor.getWidth(), decor.getHeight()).equals(displayFrame.invoke(state))) {
                cutout = (DisplayCutout) displayCutout.invoke(state);
                if (cutout != null && !cutout.getBoundingRects().isEmpty()) return cutout;
            }
        }
        Display display = root.getDisplay();
        return display == null ? null : display.getCutout();
    }
    private void prepare(ViewGroup root) {
        Clip clip = roots.get(root);
        Path previous = clip.path;
        try {
            if (!NativeModule.config().enabled || !root.isAttachedToWindow()) {
                clip.clear(); clip.report("inactive"); return;
            }
            DisplayCutout cutout = cutout(root);
            if (cutout == null || cutout.getBoundingRects().isEmpty()) {
                clip.clear(); clip.report("waiting for window cutout"); return;
            }
            Field defaultTheme = clip.theme.defaultTheme();
            Method bitmap = clip.theme.bitmap();
            View view = findCandidate(root, defaultTheme.getDeclaringClass());
            if (view == null || view.getVisibility() != View.VISIBLE) {
                clip.clear(); clip.report("no visible candidate"); return;
            }
            if (!defaultTheme.getBoolean(view) || !bitmap.getDeclaringClass().isInstance(view.getBackground())) {
                clip.clear(); clip.report("non-stock candidate background"); return;
            }
            Bitmap source = (Bitmap) bitmap.invoke(view.getBackground());
            if (source == null || source.isRecycled() || source.getConfig() == Bitmap.Config.HARDWARE) {
                clip.clear(); clip.report("no readable candidate bitmap"); return;
            }
            if (source.getWidth() != view.getWidth() || source.getHeight() != view.getHeight()) {
                clip.clear(); clip.report("candidate size mismatch"); return;
            }
            Rect area = new Rect(0, 0, view.getWidth(), view.getHeight()); root.offsetDescendantRectToMyCoords(view, area);
            int[] screen = new int[2]; root.getLocationOnScreen(screen);
            int cameraWidth = 0;
            if (screen[0] + area.left == 0 && screen[1] + area.top > 0)
                for (Rect rect : cutout.getBoundingRects())
                    if (rect.left == 0 && rect.top == 0 && rect.bottom > screen[1] + area.top) cameraWidth = rect.width();
            if (clip.source == source && area.equals(clip.area) && clip.cameraWidth == cameraWidth) return;
            clip.clear(); clip.source = source; clip.area = area; clip.cameraWidth = cameraWidth;
            int[] spans = ImeWhiteCutout.rows(source.getWidth(), source.getHeight(), cameraWidth, source::getPixel);
            if (spans == null) { clip.report("not a stock white hole at the current cutout"); return; }
            Path path = new Path();
            for (int i = 0; i < spans.length; i += 3)
                path.addRect(area.left + spans[i + 1], area.top + spans[i], area.left + spans[i + 2], area.top + spans[i] + 1, Path.Direction.CW);
            clip.path = path;
            clip.report("prepared rows=" + spans.length / 3 + " cameraWidth=" + cameraWidth);
        } catch (ReflectiveOperationException error) {
            clip.clear();
            if (!"interface read failed".equals(clip.status))
                NativeModule.warning("Sogou candidate cutout unavailable; original keyboard retained", error);
            clip.report("interface read failed");
        } finally {
            if (clip.path != previous) root.invalidate();
        }
    }
    private View findCandidate(View view, Class<?> candidate) {
        if (candidate.isInstance(view)) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View found = findCandidate(group.getChildAt(i), candidate); if (found != null) return found;
        }
        return null;
    }
}
