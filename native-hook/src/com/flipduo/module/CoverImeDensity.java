// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.inputmethodservice.InputMethodService;
import android.util.DisplayMetrics;
import android.view.Display;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.function.Predicate;

/** Scales only the IME process's cover-portrait Configuration and DisplayMetrics; inner and landscape stay native. */
final class CoverImeDensity {
    private static final int MIN_DPI = 120;
    // Keep scaled phone IMEs below both Xiaomi's 500dp fold-inner threshold and AOSP's 600dp tablet threshold.
    private static final int PHONE_MAX_DP = 479;

    record Override(int densityDpi, Rect appBounds, int screenWidthDp, int screenHeightDp, int smallestWidthDp) {
        float density() { return densityDpi / 160f; }
    }

    record Resolved(CoverImeBounds bounds, Override override) { }

    interface IncomingResolver {
        Resolved resolve(InputMethodService service, Configuration incoming, Rect bounds, int rotation);
    }

    static int targetDpi(int rawDpi, int percent) {
        int clamped = Math.max(45, Math.min(CoverInputMethodConfig.MAX_SCALE, percent));
        if (rawDpi <= 0 || clamped >= 100) return rawDpi;
        return Math.max(MIN_DPI, Math.round(rawDpi * clamped / 100f));
    }

    static int scaledDp(int pixels, int targetDpi, int rawDp) {
        int dp = CutoutAppConfig.dpFor(pixels, targetDpi);
        return rawDp > 0 && rawDp <= PHONE_MAX_DP && dp > PHONE_MAX_DP ? PHONE_MAX_DP : dp;
    }

    static Override forCover(Configuration raw, CoverImeBounds bounds, boolean wide, int widePercent, int sidePercent) {
        if (raw == null || bounds == null || raw.densityDpi <= 0 || raw.orientation != Configuration.ORIENTATION_PORTRAIT) return null;
        int dpi = targetDpi(raw.densityDpi, wide ? widePercent : sidePercent);
        Rect appBounds = wide ? new Rect(0, 0, bounds.width(), bounds.height()) : bounds.contentFrame(false);
        if (wide && dpi == raw.densityDpi) return null;
        int widthDp = scaledDp(appBounds.width(), dpi, raw.screenWidthDp);
        int heightDp = CutoutAppConfig.dpFor(appBounds.height(), dpi);
        int smallest = Math.min(widthDp, heightDp);
        if (raw.smallestScreenWidthDp > 0 && raw.smallestScreenWidthDp <= PHONE_MAX_DP && smallest > PHONE_MAX_DP) smallest = PHONE_MAX_DP;
        return new Override(dpi, appBounds, widthDp, heightDp, smallest);
    }

    static void applyTo(Configuration target, Override override, Field windowConfigField, Method setAppBounds)
            throws ReflectiveOperationException {
        target.densityDpi = override.densityDpi();
        target.screenWidthDp = override.screenWidthDp();
        target.screenHeightDp = override.screenHeightDp();
        target.smallestScreenWidthDp = override.smallestWidthDp();
        if (windowConfigField != null && setAppBounds != null) {
            Object wc = windowConfigField.get(target);
            if (wc != null) setAppBounds.invoke(wc, new Rect(override.appBounds()));
        }
    }

    static void applyToMetrics(DisplayMetrics metrics, Override override, CoverImeBounds bounds, float fontScale) {
        if (metrics == null || override == null || bounds == null) return;
        // Accept full cover portrait and system-bar-inset cover heights; never touch inner or landscape metrics.
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0
                || metrics.widthPixels >= metrics.heightPixels || metrics.heightPixels > bounds.height()) return;
        metrics.densityDpi = override.densityDpi();
        metrics.density = override.density();
        metrics.scaledDensity = metrics.density * (fontScale > 0f ? fontScale : 1f);
        metrics.widthPixels = override.appBounds().width();
    }

    /** Updates density fields only, keeping physical widthPixels/heightPixels/xdpi/ydpi intact (e.g. Gboard OEM checks). */
    static void applyDensityOnly(DisplayMetrics metrics, Override override, CoverImeBounds bounds, float fontScale) {
        if (metrics == null || override == null || bounds == null) return;
        if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0
                || metrics.widthPixels >= metrics.heightPixels || metrics.heightPixels > bounds.height()) return;
        metrics.densityDpi = override.densityDpi();
        metrics.density = override.density();
        metrics.scaledDensity = metrics.density * (fontScale > 0f ? fontScale : 1f);
    }

    static int autoFitPercent(int currentPercent, int actualHeight, int budgetHeight, int minPercent) {
        if (currentPercent <= minPercent || actualHeight <= budgetHeight || budgetHeight <= 8) return 0;
        int needed = (int) Math.floor(currentPercent * (budgetHeight - 8) / (float) actualHeight);
        int clamped = Math.max(minPercent, Math.min(currentPercent - 2, needed));
        return clamped < currentPercent ? clamped : 0;
    }

    static final class Controller {
        private final Field windowConfigField, windowTokenField;
        private final Method screenType, getBounds, setAppBounds, getRotation, onConfigChanged;
        private final boolean available, metricsHooked;
        private final ThreadLocal<Boolean> sampling = ThreadLocal.withInitial(() -> Boolean.FALSE);
        private Object tokenClient;
        private Configuration rawConfig;
        private int rawDisplayId = Display.DEFAULT_DISPLAY;
        private Override desired, applied;
        private volatile Override liveOverride;
        private volatile CoverImeBounds liveBounds;
        private volatile float liveFontScale = 1f;
        private boolean reapplying;

        Controller(NativeModule module, Predicate<InputMethodService> ownsService, IncomingResolver resolver) {
            Field wcField = null, tokenField = null;
            Method st = null, bounds = null, setBounds = null, rotation = null, dispatch = null;
            boolean ok = false, resOk = false;
            try {
                st = Configuration.class.getMethod("getScreenType");
                wcField = Configuration.class.getDeclaredField("windowConfiguration");
                wcField.setAccessible(true);
                Class<?> wc = Class.forName("android.app.WindowConfiguration");
                bounds = wc.getMethod("getBounds");
                setBounds = wc.getMethod("setAppBounds", Rect.class);
                rotation = wc.getMethod("getRotation");
                tokenField = Class.forName("android.window.WindowProviderService").getDeclaredField("mWindowToken");
                tokenField.setAccessible(true);
                Class<?> client = Class.forName("android.window.WindowTokenClient");
                Method inner = client.getDeclaredMethod("onConfigurationChangedInner", Context.class, Configuration.class, int.class, boolean.class);
                inner.setAccessible(true);
                dispatch = client.getDeclaredMethod("onConfigurationChanged", Configuration.class, int.class, boolean.class);
                dispatch.setAccessible(true);
                final Field fWc = wcField;
                final Method fSt = st, fBounds = bounds, fSetBounds = setBounds, fRot = rotation;
                module.hook(inner).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object ctx = chain.getArg(0);
                    Configuration incoming = (Configuration) chain.getArg(1);
                    if (!(ctx instanceof InputMethodService service) || incoming == null || !ownsService.test(service))
                        return chain.proceed();
                    int displayId = (int) chain.getArg(2);
                    boolean report = (boolean) chain.getArg(3);
                    tokenClient = chain.getThisObject();
                    rawDisplayId = displayId;
                    if (!reapplying) {
                        rawConfig = new Configuration(incoming);
                        Rect rect = configBounds(incoming, fWc, fBounds);
                        if (!isCoverPortrait(incoming, rect, fSt)) {
                            desired = null; applied = null;
                            liveOverride = null; liveBounds = null;
                            return chain.proceed();
                        }
                        int rot = configRotation(incoming, fWc, fRot);
                        Resolved resolved = resolver.resolve(service, incoming, rect, rot);
                        if (resolved != null && resolved.override() != null) {
                            desired = resolved.override();
                            setLive(service, resolved.bounds(), resolved.override(), incoming.fontScale);
                        } else {
                            desired = null;
                            liveOverride = null; liveBounds = null;
                        }
                    }
                    Override target = desired;
                    if (target == null) {
                        applied = null;
                        liveOverride = null; liveBounds = null;
                        return reapplying && rawConfig != null
                                ? chain.proceed(new Object[]{ctx, new Configuration(rawConfig), displayId, report})
                                : chain.proceed();
                    }
                    Configuration copy = new Configuration(reapplying && rawConfig != null ? rawConfig : incoming);
                    applyTo(copy, target, fWc, fSetBounds);
                    applied = target;
                    return chain.proceed(new Object[]{ctx, copy, displayId, report});
                });
                ok = true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                NativeModule.warning("Cover IME density scaling unavailable; retaining window placement only", unavailable);
            }
            try {
                Method getMetrics = Class.forName("android.content.res.ResourcesImpl").getDeclaredMethod("getDisplayMetrics");
                getMetrics.setAccessible(true);
                // Return a fresh scaled copy for any cover-portrait ResourcesImpl inside this IME process
                // (service, application, Resources.getSystem(), skin/Tinker wrappers, or configuration contexts).
                // Never mutates ResourcesImpl.mMetrics in place, so AutoDensity cannot overwrite it and unfold restores cleanly.
                module.hook(getMetrics).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    DisplayMetrics real = (DisplayMetrics) chain.proceed();
                    Override ov = liveOverride;
                    CoverImeBounds b = liveBounds;
                    if (real == null || ov == null || b == null || Boolean.TRUE.equals(sampling.get())) return real;
                    if (real.widthPixels <= 0 || real.heightPixels <= 0
                            || real.widthPixels >= real.heightPixels || real.heightPixels > b.height()) return real;
                    DisplayMetrics copy = new DisplayMetrics();
                    copy.setTo(real);
                    applyToMetrics(copy, ov, b, liveFontScale);
                    return copy;
                });
                resOk = true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                NativeModule.warning("Cover IME ResourcesImpl metrics hook unavailable", unavailable);
            }
            windowConfigField = wcField; windowTokenField = tokenField;
            screenType = st; getBounds = bounds; setAppBounds = setBounds; getRotation = rotation; onConfigChanged = dispatch;
            available = ok; metricsHooked = resOk;
        }

        boolean isAvailable() { return available; }
        boolean isMetricsHooked() { return metricsHooked; }
        Override desired() { return desired; }
        boolean hasApplied() { return applied != null || liveOverride != null; }
        boolean isPending() { return available && tokenClient != null && rawConfig != null && !Objects.equals(applied, desired); }
        void setSampling(boolean active) { sampling.set(active); }

        void setLive(InputMethodService service, CoverImeBounds bounds, Override override) {
            Configuration raw = rawConfigFor(service);
            setLive(service, bounds, override, raw != null && raw.fontScale > 0f ? raw.fontScale : 1f);
        }

        private void setLive(InputMethodService service, CoverImeBounds bounds, Override override, float fontScale) {
            liveFontScale = fontScale > 0f ? fontScale : 1f;
            liveBounds = override == null ? null : bounds;
            liveOverride = override;
        }

        Configuration rawConfigFor(InputMethodService service) {
            if (rawConfig != null) return rawConfig;
            if (applied == null && service != null) {
                Configuration live = service.getResources().getConfiguration();
                if (live != null) return live;
            }
            return null;
        }

        boolean sync(InputMethodService service, CoverImeBounds bounds, Override next) {
            desired = next;
            setLive(service, bounds, next);
            if (!available || Objects.equals(applied, desired)) return false;
            if (tokenClient == null && service != null && windowTokenField != null) {
                try { tokenClient = windowTokenField.get(service); }
                catch (ReflectiveOperationException | RuntimeException ignored) { }
            }
            if (rawConfig == null && applied == null && service != null) {
                Configuration live = service.getResources().getConfiguration();
                if (live != null) {
                    rawConfig = new Configuration(live);
                    Display display = displayOf(service);
                    if (display != null) rawDisplayId = display.getDisplayId();
                }
            }
            return tokenClient != null && rawConfig != null;
        }

        void reapply() {
            if (!available || tokenClient == null || rawConfig == null || Objects.equals(applied, desired)) return;
            reapplying = true;
            try { onConfigChanged.invoke(tokenClient, new Configuration(rawConfig), rawDisplayId, true); }
            catch (ReflectiveOperationException | RuntimeException error) {
                NativeModule.warning("Failed to reapply cover IME density", error);
            } finally { reapplying = false; }
        }

        void clear() {
            tokenClient = null; rawConfig = null; desired = null; applied = null;
            liveOverride = null; liveBounds = null;
        }

        private static Display displayOf(InputMethodService service) {
            try { return service == null ? null : service.getDisplay(); }
            catch (UnsupportedOperationException ignored) { return null; }
        }

        private static Rect configBounds(Configuration config, Field wcField, Method boundsMethod) {
            try {
                Object wc = wcField.get(config);
                return wc == null ? null : (Rect) boundsMethod.invoke(wc);
            } catch (ReflectiveOperationException | RuntimeException ignored) { return null; }
        }

        private static int configRotation(Configuration config, Field wcField, Method rotationMethod) {
            try {
                Object wc = wcField.get(config);
                return wc == null ? -1 : (int) rotationMethod.invoke(wc);
            } catch (ReflectiveOperationException | RuntimeException ignored) { return -1; }
        }

        private static boolean isCoverPortrait(Configuration config, Rect bounds, Method screenTypeMethod) {
            try {
                if ((int) screenTypeMethod.invoke(config) != 1 || config.orientation != Configuration.ORIENTATION_PORTRAIT) return false;
                if (config.keyboard != Configuration.KEYBOARD_NOKEYS && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO) return false;
                return bounds != null && bounds.width() < bounds.height() && CutoutAppConfig.isCoverDisplay(bounds.width(), bounds.height());
            } catch (ReflectiveOperationException | RuntimeException ignored) { return false; }
        }
    }
}
