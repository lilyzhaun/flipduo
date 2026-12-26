// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import static io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE;

/** Let the two OEM smart-device entries evaluate their normal eligibility on the compact cover. */
final class CoverFusionControlCenter implements View.OnAttachStateChangeListener {
    private static final String MAIN = "miui.systemui.controlcenter.panel.main.";
    private static final Set<Class<?>> installed = Collections.newSetFromMap(new WeakHashMap<>());
    private static final ThreadLocal<View> checking = new ThreadLocal<>();
    // The window owns its listener. Neither the index nor the hook closures retain a window.
    private static final WeakHashMap<View, WeakReference<CoverFusionControlCenter>> panels = new WeakHashMap<>();
    private final NativeModule module;
    private final Object panel;
    private boolean active;

    private CoverFusionControlCenter(NativeModule module, Object panel) {
        this.module = module;
        this.panel = panel;
    }

    static void register(NativeModule module, Object panel) throws ReflectiveOperationException {
        View root = (View) panel.getClass().getMethod("getView").invoke(panel);
        var ref = panels.get(root);
        var old = ref == null ? null : ref.get();
        if (old != null && old.panel == panel) return;
        if (old != null) root.removeOnAttachStateChangeListener(old);
        var binding = new CoverFusionControlCenter(module, panel);
        panels.put(root, new WeakReference<>(binding));
        root.addOnAttachStateChangeListener(binding);
        if (root.isAttachedToWindow()) binding.sync();
    }

    static void refresh() {
        for (View root : new ArrayList<>(panels.keySet())) {
            var ref = panels.get(root);
            var binding = ref == null ? null : ref.get();
            if (binding != null && root.isAttachedToWindow()) binding.sync();
        }
    }

    @Override public void onViewAttachedToWindow(View root) { sync(); }
    @Override public void onViewDetachedFromWindow(View root) {}

    static boolean enabled() {
        DockConfig config = NativeModule.config();
        return config.enabled && config.coverFusionControlCenter;
    }

    private void sync() {
        // Installation is lazy. Recheck an already-created panel on enable, disable and reattach.
        if (!active && !enabled()) return;
        try {
            Object style = panel.getClass().getMethod("getStyleController").invoke(panel);
            Method getStyle = style.getClass().getMethod("getStyle");
            Object compact = getStyle.getReturnType().getField("COMPACT").get(null);
            Field distributor = panel.getClass().getDeclaredField("distributor");
            distributor.setAccessible(true);
            Object content = distributor.get(panel);
            var children = (Iterable<?>) content.getClass().getMethod("getChildControllers").invoke(content);
            if (!installed.contains(style.getClass())) installStyle(module, getStyle, compact);
            active = enabled();
            boolean cover = getStyle.invoke(style) == compact;
            for (Object child : children) {
                if (child == null) continue;
                String name = child.getClass().getName();
                boolean center = name.equals(MAIN + "devicecenter.entry.DeviceCenterEntryController");
                if (!center && !name.equals(MAIN + "devicecontrol.DeviceControlsEntryController")) continue;
                try { syncEntry(child, center, cover); }
                catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    NativeModule.warning("Cover smart-device entry unavailable: " + name, error);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("Cover smart-device panel unavailable; native layout retained", error);
        }
    }

    private void syncEntry(Object entry, boolean center, boolean cover) throws ReflectiveOperationException {
        Class<?> type = entry.getClass();
        // The alternate device provider must subscribe before it can publish a visible card.
        Method check = type.getDeclaredMethod(center ? "checkAvailable" : "isDeviceControlListened");
        Method listen = type.getDeclaredMethod(center ? "setDeviceCenterListening" : "setDeviceControlListening", boolean.class);
        check.setAccessible(true);
        listen.setAccessible(true);
        if (!installed.contains(type)) {
            Method predicate = center ? type.getDeclaredMethod("available", boolean.class) : check;
            installPredicate(module, predicate);
        }
        if (!cover) return;
        boolean allowed = (boolean) check.invoke(entry);
        listen.invoke(entry, allowed); // OEM setter redistributes the panel only on a transition.
        if (center && allowed && active) {
            // An already open panel may have received devices before the entry started listening.
            Field card = type.getDeclaredField("deviceCenterCardController");
            card.setAccessible(true);
            Method update = card.getType().getDeclaredMethod("updateList");
            update.setAccessible(true);
            update.invoke(card.get(entry));
        }
    }

    private static void installStyle(NativeModule module, Method style, Object compact) throws ReflectiveOperationException {
        Method view = style.getDeclaringClass().getMethod("getView");
        Object vertical = style.getReturnType().getField("VERTICAL").get(null);
        module.hook(style).setExceptionMode(PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if (result != compact) return result;
            View target = checking.get();
            if (target == null || target != view.invoke(chain.getThisObject())) return result;
            checking.remove(); // One style read, only for this window and this eligibility call.
            Display display = target.getDisplay();
            if (display == null) return result;
            DisplayMetrics metrics = new DisplayMetrics();
            display.getRealMetrics(metrics);
            return CutoutAppConfig.isCoverDisplay(metrics.widthPixels, metrics.heightPixels) ? vertical : result;
        });
        installed.add(style.getDeclaringClass());
    }

    private static void installPredicate(NativeModule module, Method predicate) throws ReflectiveOperationException {
        Method view = predicate.getDeclaringClass().getMethod("getView");
        // getStyle is a trivial getter. Keep the call visible to ART without changing the stored style.
        if (!module.deoptimize(predicate)) throw new ReflectiveOperationException("Cannot isolate " + predicate);
        module.hook(predicate).setExceptionMode(PROTECTIVE).intercept(chain -> {
            if (!enabled()) return chain.proceed();
            View previous = checking.get();
            checking.set((View) view.invoke(chain.getThisObject()));
            try { return chain.proceed(); }
            finally {
                if (previous == null) checking.remove();
                else checking.set(previous);
            }
        });
        installed.add(predicate.getDeclaringClass());
    }
}
