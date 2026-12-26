// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.ComponentName;
import android.os.Handler;
import android.os.Looper;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import static io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE;

/** FlipHome normally dismisses the entire watch window for every activity in MiLink. */
final class CoverFusionDesktop {
    private final Set<Object> details = Collections.newSetFromMap(new WeakHashMap<>());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable redraw;
    private final Field owner, folded, background, current, last, supported;
    private final Method foreground, activity;

    static CoverFusionDesktop install(XposedInterface module, Class<?> window, Runnable redraw) throws ReflectiveOperationException {
        Class<?> observer = window.getClassLoader().loadClass(window.getName() + "$7");
        Method foreground = window.getDeclaredMethod("lambda$onForegroundInfoChanged$2$com-miui-fliphome-widget-WatchOverlayWindow", String.class);
        var desktop = new CoverFusionDesktop(foreground, observer, redraw);
        desktop.install(module);
        return desktop;
    }

    CoverFusionDesktop(Method foreground, Class<?> observer, Runnable redraw) throws ReflectiveOperationException {
        this.redraw = redraw;
        Class<?> window = foreground.getDeclaringClass();
        owner = field(observer, "this$0");
        folded = field(window, "mIsFolded");
        background = field(window, "mIsUserBackground");
        current = field(window, "mCurrentAppPackage");
        last = field(window, "mLastOtherAppPackage");
        supported = field(window, "mIsCurrentActivitySupport");
        this.foreground = foreground;
        foreground.setAccessible(true);
        activity = observer.getDeclaredMethod("accept", ComponentName.class);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    void install(XposedInterface module) {
        module.hook(foreground).setExceptionMode(PROTECTIVE).intercept(chain -> {
            Object window = chain.getThisObject();
            if (!CoverFusionWindows.PACKAGE.equals(chain.getArg(0))) {
                if (details.contains(window) && java.util.Objects.equals(chain.getArg(0), current.get(window))) {
                    details.remove(window);
                    if (CoverFusionControlCenter.enabled()) main.post(redraw);
                }
                return chain.proceed();
            }
            if (!active(window)) return chain.proceed();
            // The activity observer can run before or after the package listener. Lend the OEM
            // activity override only to this one foreground evaluation. Never edit PKG_DISMISS_WATCH.
            Object pkg = last.get(window), value = supported.get(window);
            try {
                last.set(window, CoverFusionWindows.PACKAGE);
                supported.set(window, true);
                return chain.proceed();
            } finally {
                last.set(window, pkg);
                supported.set(window, value);
                main.post(redraw);
            }
        });
        module.hook(activity).setExceptionMode(PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            Object window = owner.get(chain.getThisObject());
            ComponentName component = (ComponentName) chain.getArg(0);
            if (Looper.myLooper() == main.getLooper()) changed(window, component);
            else main.post(() -> changed(window, component));
            return result;
        });
    }

    void changed(Object window, ComponentName component) {
        boolean detail = component != null && CoverFusionWindows.PACKAGE.equals(component.getPackageName())
                && CoverFusionWindows.ACTIVITY.equals(component.getClassName());
        boolean changed = detail ? details.add(window) : details.remove(window);
        if (changed && CoverFusionControlCenter.enabled()) refresh(window);
    }

    boolean active(Object window) {
        if (!CoverFusionControlCenter.enabled() || window == null || !details.contains(window)) return false;
        try { return isForeground(window); }
        catch (ReflectiveOperationException | RuntimeException error) { return false; }
    }

    private boolean isForeground(Object window) throws IllegalAccessException {
        return CoverFusionWindows.PACKAGE.equals(current.get(window))
                && ((AtomicBoolean) folded.get(window)).get() && !background.getBoolean(window);
    }

    void refresh() {
        for (Object window : new ArrayList<>(details)) refresh(window);
    }

    private void refresh(Object window) {
        try {
            // Re-evaluate the native policy on same-package transitions and on disable as well.
            if (isForeground(window)) foreground.invoke(window, CoverFusionWindows.PACKAGE);
            main.post(redraw);
        } catch (ReflectiveOperationException | RuntimeException error) {
            NativeModule.warning("MiLink cover window refresh unavailable", error);
        }
    }
}
