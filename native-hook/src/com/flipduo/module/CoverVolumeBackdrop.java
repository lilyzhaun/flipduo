// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

/** Background and main-panel material for the compact volume route, using native SystemUI sinks. */
final class CoverVolumeBackdrop {
    private final WeakHashMap<Object, Scene> scenes = new WeakHashMap<>();
    private final Method router, setBlurRatio, updateMain, applyAlphaScale;
    private final Field mainAnimator, mainContainer, blurUtils;

    CoverVolumeBackdrop(NativeModule module, ClassLoader loader, Class<?> base) throws ReflectiveOperationException {
        router = base.getDeclaredMethod("getSecondaryPanelRouter");
        router.setAccessible(true);
        setBlurRatio = base.getMethod("setBlurBgRatio", float.class);
        mainAnimator = field(router.getReturnType(), "mainPanelAnimController");
        Class<?> main = loader.loadClass("miui.systemui.controlcenter.panel.main.MainPanelAnimController");
        mainContainer = field(main, "mainPanelContainer");
        blurUtils = field(main, "blurUtilsExt");
        updateMain = main.getDeclaredMethod("onAnimUpdate", boolean.class);
        Method config = main.getDeclaredMethod("onConfigurationChanged", int.class);
        applyAlphaScale = blurUtils.getType().getMethod("applyAlphaScale", View.class, float.class);
        for (Method update : new Method[]{updateMain, config}) {
            module.hook(update).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                Object owner = chain.getThisObject();
                Scene scene = scenes.get(owner);
                // Lite material normally holds the underlying QS tiles at half opacity.
                // This route replaces that floor with the same progress as the foreground card.
                if (scene != null) scene.applyMain(owner);
                return result;
            });
        }
    }

    Scene bind(Object controller) throws ReflectiveOperationException {
        Object owner = mainAnimator.get(router.invoke(controller));
        if (owner == null) return null;
        var scene = new Scene(controller, owner);
        scenes.put(owner, scene);
        return scene;
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    final class Scene {
        private final WeakReference<Object> controller, main;
        private float progress;

        Scene(Object controller, Object main) {
            this.controller = new WeakReference<>(controller);
            this.main = new WeakReference<>(main);
        }

        void render(float opacity) throws ReflectiveOperationException {
            progress = Math.max(0f, Math.min(1f, opacity));
            Object owner = main.get();
            if (owner == null) return;
            Scene previous = scenes.putIfAbsent(owner, this);
            if (previous != null && previous != this) return;
            // Stock frameCallback already applies secondary blur. Only a resume between frames
            // needs to undo the reset performed by restore(). Don't submit the material twice.
            if (previous == null) {
                Object volume = controller.get();
                if (volume != null) setBlurRatio.invoke(volume, progress);
            }
            applyMain(owner);
        }

        void restore() throws ReflectiveOperationException {
            Object owner = main.get();
            if (owner == null || scenes.get(owner) != this) return;
            scenes.remove(owner);
            Object volume = controller.get();
            if (volume != null) setBlurRatio.invoke(volume, 0f);
            updateMain.invoke(owner, true);
        }

        private void applyMain(Object owner) throws ReflectiveOperationException {
            View content = (View) mainContainer.get(owner);
            float alpha = 1f - progress;
            if (content != null && content.getAlpha() != alpha)
                applyAlphaScale.invoke(blurUtils.get(owner), content, alpha);
        }
    }
}
