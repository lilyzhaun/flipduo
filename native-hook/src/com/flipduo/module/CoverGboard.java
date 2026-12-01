// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.Context;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Supplies measured pixels to the keyboard's existing height and composing-anchor calculations. */
final class CoverGboard {
    static final String PACKAGE = "com.google.android.inputmethod.latin";
    private static final String HEIGHT = "config_keyboard_max_height", OFFSET = "config_composing_view_x_offset";
    private final Method configs, match;
    private final Field index;
    volatile CoverImeBounds bounds;

    static CoverGboard install(NativeModule module, ClassLoader loader, long version, boolean supplyGeometry) throws ReflectiveOperationException {
        if (version == 175587354) return new CoverGboard(module, loader, "nmz", "lvc", "luz", supplyGeometry); // 16.5.2
        if (version == 175401458) return new CoverGboard(module, loader, "mur", "ldj", "ldg", supplyGeometry); // 16.0.5
        return null; // Unknown Play versions still receive the normal IME window treatment.
    }

    private CoverGboard(NativeModule module, ClassLoader loader, String oem, String factory, String flag, boolean supplyGeometry) throws ReflectiveOperationException {
        Class<?> owner = loader.loadClass(oem);
        configs = owner.getDeclaredMethod("b", Context.class); match = owner.getDeclaredMethod("e", Context.class);
        index = owner.getDeclaredField("k"); index.setAccessible(true);
        if (configs.getReturnType() != owner || match.getReturnType() != boolean.class || index.getType() != int.class) throw new NoSuchMethodException(oem);
        if (!supplyGeometry) return; // A ROM with its own file needs only the first-input refresh.
        Class<?> registry = loader.loadClass(factory), type = loader.loadClass(flag);
        Method numbers = registry.getDeclaredMethod("f", String.class, long.class);
        Method get = type.getMethod("g");
        if (!type.isInterface() || get.getReturnType() != Object.class || numbers.getReturnType() != type) throw new NoSuchMethodException(factory);
        // Wrap only the named geometry flags when Gboard creates them, not the hot getter shared by all flags.
        XposedInterface.Hooker geometry = chain -> adaptFlag(type, get, (String) chain.getArg(0), chain.proceed());
        module.hook(numbers).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(geometry);
    }

    private Object adaptFlag(Class<?> type, Method get, String key, Object original) {
        if (!HEIGHT.equals(key) && !OFFSET.equals(key)) return original;
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("equals") && method.getDeclaringClass() == Object.class) return proxy == args[0];
            if (method.getName().equals("hashCode") && method.getDeclaringClass() == Object.class) return System.identityHashCode(proxy);
            try {
                Object value = method.invoke(original, args);
                return method.equals(get) ? valueFor(bounds, key, value) : value;
            } catch (InvocationTargetException e) { throw e.getCause(); }
        });
    }

    /** Re-evaluate on entry only. The native orientation listener needs to see its own match change
     * at 180° to reactivate the visible keyboard; consuming it here would suppress that callback. */
    boolean hasMatchingProfile(Context ime, boolean enteringCover) throws ReflectiveOperationException {
        Object profile = configs.invoke(null, ime);
        if (enteringCover) match.invoke(profile, ime);
        return index.getInt(profile) >= 0;
    }

    private static Object valueFor(CoverImeBounds b, String key, Object original) {
        if (b == null || !b.cameraAbove()) return original; // Side layout keeps Gboard's own theme height.
        if (HEIGHT.equals(key) && original instanceof Long height)
            return height > 0 ? Math.min(height, b.bottomStripHeight()) : (long) b.bottomStripHeight();
        if (OFFSET.equals(key) && b.left() == 0 && Long.valueOf(0).equals(original)) return (long) b.right();
        return original;
    }
}
