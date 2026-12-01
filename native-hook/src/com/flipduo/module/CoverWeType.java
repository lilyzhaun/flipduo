// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.Context;
import android.inputmethodservice.InputMethodService;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;

/**
 * Drives WeType's own 1080x788 UIUtil layout/scale pipeline on the cover display instead of shrinking
 * Android dp or scaling the view root. Symbols are resolved dynamically from the loaded APK/DEX so
 * upgrades, downgrades and hotpatches keep working without hardcoded version checks; inner screen,
 * floating/hardware modes and incompatible versions delegate unchanged without touching user settings.
 */
final class CoverWeType {
    static final String PACKAGE = "com.tencent.wetype";
    private static final double REF_WIDTH = 1080.0;
    private static final double REF_TOTAL_HEIGHT = 788.0;

    record State(int width, int height, double widthScale, double heightScale, double minScale) {
        static State compute(CoverImeBounds bounds, boolean wide, int wideScale, int sideScale) {
            if (bounds == null) return null;
            int width = wide ? bounds.fullWidth() : bounds.sideWidth();
            if (width <= 0) return null;
            double refTotal = REF_TOTAL_HEIGHT * (bounds.width() / REF_WIDTH);
            int height;
            if (wide) {
                int maxH = Math.max(380, bounds.bottomStripHeight() - 12);
                int desired = (int) Math.round(refTotal * CoverInputMethodConfig.clampScale(wideScale) / 100.0);
                height = Math.max(380, Math.min(maxH, desired));
            } else {
                int maxH = Math.max(420, Math.round(bounds.height() * 0.60f));
                int desired = (int) Math.round(refTotal * CoverInputMethodConfig.clampScale(sideScale) / 100.0);
                height = Math.max(420, Math.min(maxH, desired));
            }
            double wScale = width / REF_WIDTH;
            double hScale = height / REF_TOTAL_HEIGHT;
            return new State(width, height, wScale, hScale, Math.min(wScale, hScale));
        }
    }

    private final Object uiInstance;
    private final Object[] guardInstances;
    private final Method[] guardMethods;
    private final Method resetAndRebuild;
    private final Constructor<?> qCtor;
    private final Field qHeight, qBottom;
    private final String summary;
    private volatile State state;
    private boolean rebuildPending, rebuilding;

    static CoverWeType install(NativeModule module, Context context, ClassLoader loader, long version)
            throws ReflectiveOperationException {
        CoverWeTypeDex.Result resolved = CoverWeTypeDex.resolve(context, loader, version);
        if (resolved == null) {
            NativeModule.info("Cover WeType symbols unavailable for version " + version
                    + "; using universal cover IME layout");
            return null;
        }
        return install(module, loader, resolved.symbols(), version, resolved.fromCache());
    }

    static CoverWeType install(
            NativeModule module, ClassLoader loader, CoverWeTypeDex.Symbols symbols, long version, boolean fromCache)
            throws ReflectiveOperationException {
        if (symbols == null || !symbols.complete()) return null;
        return new CoverWeType(module, loader, symbols, version, fromCache);
    }

    private CoverWeType(
            NativeModule module, ClassLoader loader, CoverWeTypeDex.Symbols s, long version, boolean fromCache)
            throws ReflectiveOperationException {
        Class<?> ui = loader.loadClass(s.uiClass());
        Class<?> keyboardType = loader.loadClass(s.keyboardType());
        Class<?> modelQ = loader.loadClass(s.modelQ());

        uiInstance = findField(ui, s.uiSingleton()).get(null);
        if (uiInstance == null) throw new NoSuchFieldException("WeType UI singleton null");

        List<CoverWeTypeDex.Guard> guards = s.guards();
        guardInstances = new Object[guards.size()];
        guardMethods = new Method[guards.size()];
        for (int i = 0; i < guards.size(); i++) {
            CoverWeTypeDex.Guard g = guards.get(i);
            Class<?> gc = loader.loadClass(g.className());
            Object inst = findField(gc, g.singletonField()).get(null);
            Method check = method(gc, g.methodName());
            if (inst == null || check.getReturnType() != boolean.class)
                throw new NoSuchMethodException("WeType mode guard contract: " + g.className());
            guardInstances[i] = inst;
            guardMethods[i] = check;
        }

        Method appScreenWidth = method(ui, s.appScreenWidth(), boolean.class);
        Method screenWidth = method(ui, s.screenWidth(), boolean.class);
        Method widthScale = method(ui, s.widthScale());
        Method heightScale = method(ui, s.heightScale());
        Method minScale = method(ui, s.minScale());
        Method padding = method(ui, s.padding(), keyboardType);
        resetAndRebuild = method(ui, s.resetAndRebuild(), Context.class, boolean.class, boolean.class, boolean.class, boolean.class);
        qCtor = modelQ.getDeclaredConstructor();
        qCtor.setAccessible(true);
        qHeight = findField(modelQ, s.qHeight());
        qBottom = findField(modelQ, s.qBottom());
        if (appScreenWidth.getReturnType() != int.class || screenWidth.getReturnType() != int.class
                || widthScale.getReturnType() != double.class || heightScale.getReturnType() != double.class
                || minScale.getReturnType() != double.class || padding.getReturnType() != modelQ
                || resetAndRebuild.getReturnType() != void.class
                || qHeight.getType() != int.class || qBottom.getType() != int.class)
            throw new NoSuchMethodException("WeType UIUtil size contract");

        hook(module, appScreenWidth, chain -> { State st = activeState(); return st != null ? st.width() : chain.proceed(); });
        hook(module, screenWidth, chain -> { State st = activeState(); return st != null ? st.width() : chain.proceed(); });
        hook(module, widthScale, chain -> { State st = activeState(); return st != null ? st.widthScale() : chain.proceed(); });
        hook(module, heightScale, chain -> { State st = activeState(); return st != null ? st.heightScale() : chain.proceed(); });
        hook(module, minScale, chain -> { State st = activeState(); return st != null ? st.minScale() : chain.proceed(); });
        hook(module, padding, chain -> {
            State st = activeState();
            if (st == null) return chain.proceed();
            Object q = qCtor.newInstance();
            qHeight.setInt(q, st.height());
            qBottom.setInt(q, 0);
            return q;
        });
        String shortUi = s.uiClass().substring(s.uiClass().lastIndexOf('.') + 1);
        summary = version + ":" + shortUi;
        NativeModule.info("Cover WeType dynamic adapter installed: ver=" + version + " ui=" + shortUi
                + " guards=" + guardMethods.length + (fromCache ? " (cache)" : " (dex)"));
    }

    String summary() { return summary; }

    private State activeState() {
        State st = state;
        if (st == null) return null;
        try {
            for (int i = 0; i < guardMethods.length; i++) {
                if ((boolean) guardMethods[i].invoke(guardInstances[i])) return null;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
        return st;
    }

    boolean sync(State next) {
        if (Objects.equals(state, next)) return false;
        state = next;
        rebuildPending = true;
        return true;
    }

    boolean needsRebuild() { return rebuildPending; }

    void rebuild(InputMethodService ime, boolean showRequested) {
        if (!rebuildPending || rebuilding) return;
        State target = state;
        // Size getters may run during onStartInput, before there is a keyboard to rebuild.
        // Clearing cached cover sizes on return to native is necessary even if the window is hidden.
        if (target != null && (!showRequested || !ime.isInputViewShown())) return;
        rebuilding = true;
        try {
            resetAndRebuild.invoke(uiInstance, ime, true, false, true, true);
            if (Objects.equals(target, state)) rebuildPending = false;
            NativeModule.info("Cover WeType rebuilt: " + (target == null ? "native" : target.width() + "x" + target.height()));
        } catch (ReflectiveOperationException | RuntimeException error) {
            NativeModule.warning("Cover WeType rebuild failed", error);
        } finally { rebuilding = false; }
    }

    void clear() {
        state = null; rebuildPending = false;
    }

    private static void hook(NativeModule module, Method target, XposedInterface.Hooker callback) {
        module.hook(target).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(callback);
    }

    private static Method method(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException {
        Method m = type.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }
}
