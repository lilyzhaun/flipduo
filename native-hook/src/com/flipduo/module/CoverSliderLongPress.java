// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** Restores the two main-panel sliders' native detail actions, leaving gesture recognition with the seek bar. */
final class CoverSliderLongPress {
    private static final String MAIN = "miui.systemui.controlcenter.panel.main.";
    private static final Set<Class<?>> installed = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<Object, Binding> bindings = new WeakHashMap<>();
    private static final ThreadLocal<Object> nativeAction = new ThreadLocal<>();

    static void install(NativeModule module, ClassLoader loader) {
        installSlider(module, loader, "brightness.BrightnessSliderController", "longClickListener$lambda$4");
        installSlider(module, loader, "volume.VolumeSliderController", "longClickListener$lambda$3");
    }

    private static void installSlider(NativeModule module, ClassLoader loader, String name, String handler) {
        try {
            Class<?> type = loader.loadClass(MAIN + name);
            if (installed.contains(type)) return;
            Contract api = new Contract(type, handler);
            // The native callback and its full eligibility check both call the compact-mode predicate.
            // Keep those calls intact even when the plugin has been compiled by ART.
            if (!module.deoptimize(api.action) || !module.deoptimize(api.support))
                throw new ReflectiveOperationException("Cannot deoptimize native slider long press");
            module.hook(api.stockAllowed).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                if (chain.getThisObject() == nativeAction.get()) {
                    nativeAction.remove(); // Only the initial guard, never a nested listener rebind during routing.
                    return true;
                }
                return chain.proceed();
            });
            for (Method method : new Method[]{api.setListening, api.powerChanged}) {
                module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object owner = chain.getThisObject();
                    boolean noChange = method == api.setListening
                            && api.listening.invoke(owner).equals(chain.getArg(0));
                    Object result = chain.proceed();
                    api.onNativeBinding(owner, !noChange);
                    return result;
                });
            }
            installed.add(type);
            NativeLog.info("Cover slider long press: " + name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeLog.warning("Cover slider long-press contract unavailable: " + name, error);
        }
    }

    static void refresh() {
        for (Binding binding : new ArrayList<>(bindings.values())) binding.refresh();
    }

    private static final class Contract {
        final Method action, support, stockAllowed, slider, listening, setListening, powerChanged, superSaving;
        final Field powerController, enforcedAdmin;

        Contract(Class<?> type, String handler) throws ReflectiveOperationException {
            action = privateMethod(type, handler, type, View.class);
            support = privateMethod(type, "supportLongClick");
            stockAllowed = privateMethod(type, "getSupportLongClick");
            slider = type.getMethod("getSlider");
            listening = type.getMethod("getListening");
            setListening = type.getMethod("setListening", boolean.class);
            powerChanged = type.getMethod("onSuperPowerModeChanged", boolean.class);
            powerController = type.getDeclaredField("superSaveModeController");
            powerController.setAccessible(true);
            superSaving = powerController.getType().getMethod("isActive");
            enforcedAdmin = slider.getReturnType().getDeclaredField("enforcedAdmin");
            enforcedAdmin.setAccessible(true);
        }

        boolean isSuperSaving(Object owner) throws ReflectiveOperationException {
            return (boolean) superSaving.invoke(powerController.get(owner));
        }

        void onNativeBinding(Object owner, boolean nativeRebound) throws ReflectiveOperationException {
            View view = (boolean) listening.invoke(owner) ? (View) slider.invoke(owner) : null;
            Binding binding = bindings.get(owner);
            if (binding != null && binding.slider.get() != view) {
                binding.unbind();
                bindings.remove(owner);
                binding = null;
            }
            if (view == null) return;
            if (binding == null) {
                binding = new Binding(this, owner, view);
                bindings.put(owner, binding);
                view.addOnAttachStateChangeListener(binding);
            } else if (nativeRebound) {
                // Both OEM callbacks may replace our listener. Reapply after the original setter.
                binding.active = false;
            }
            binding.refresh();
        }
    }

    private static final class Binding implements View.OnAttachStateChangeListener, View.OnLongClickListener {
        final Contract api;
        final WeakReference<Object> owner;
        final WeakReference<View> slider;
        boolean active;

        Binding(Contract api, Object owner, View slider) {
            this.api = api;
            this.owner = new WeakReference<>(owner);
            this.slider = new WeakReference<>(slider);
        }

        void refresh() {
            Object controller = owner.get(); View view = slider.get();
            if (controller == null || view == null) return;
            try {
                boolean allowed = eligible(view) && !api.isSuperSaving(controller) && !(boolean) api.stockAllowed.invoke(controller);
                if (active == allowed) return;
                active = allowed;
                if (allowed) view.setOnLongClickListener(this);
                else api.powerChanged.invoke(controller, api.isSuperSaving(controller)); // Restore the OEM listener for the current style.
            } catch (ReflectiveOperationException error) {
                NativeLog.warning("Cannot refresh native slider long press", error);
            }
        }

        @Override public boolean onLongClick(View view) {
            Object controller = owner.get();
            if (!active || controller == null || !eligible(view) || !view.isEnabled()) return false;
            try {
                if (api.isSuperSaving(controller) || api.enforcedAdmin.get(view) != null) return false;
                nativeAction.set(controller);
                // Run the same native edit/pending-edit and brightness-mirror guards, feedback and routing.
                return (boolean) api.action.invoke(null, controller, view);
            } catch (ReflectiveOperationException error) {
                NativeLog.warning("Cannot dispatch native slider long press", error);
                return false;
            } finally { nativeAction.remove(); }
        }

        @Override public void onViewAttachedToWindow(View view) { refresh(); }
        @Override public void onViewDetachedFromWindow(View view) {
            if (active) view.setOnLongClickListener(null);
            active = false;
        }
        void unbind() {
            View view = slider.get();
            if (view == null) return;
            onViewDetachedFromWindow(view);
            view.removeOnAttachStateChangeListener(this);
        }
    }

    private static boolean eligible(View slider) {
        return NativeModule.config().coverNotificationLongPress && slider.isAttachedToWindow()
                && CoverPanelInsets.coverUnlocked(slider);
    }

    private static Method privateMethod(Class<?> type, String name, Class<?>... parameters) throws NoSuchMethodException {
        Method method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }
}
