// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.app.Application;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.WindowMetrics;
import android.view.inputmethod.EditorInfo;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Opt-in, per-service cover window and density policy. All view state belongs to the IME's main looper. */
final class CoverImeClient implements DisplayManager.DisplayListener {
    interface Geometry {
        CoverImeBounds read(InputMethodService ime) throws ReflectiveOperationException;
        default CoverImeBounds readIncoming(InputMethodService ime, Configuration config, Rect bounds, int rotation)
                throws ReflectiveOperationException {
            return read(ime);
        }
    }

    private static final int AUTO_MIN_SCALE = 48;
    private static final long SETTLE_MS = 260L;

    private final NativeModule module;
    private final SharedPreferences prefs;
    private final String pkg;
    private final int user = Process.myUid() / 100000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Geometry geometry;
    private final CoverImePlacement placement = new CoverImePlacement();
    private final CoverImeDensity.Controller density;
    private final Set<Class<?>> wiredClasses = new HashSet<>();
    private final Map<String, int[]> autoWideCache = new HashMap<>();
    private final Runnable update = () -> refresh(false, false);
    private final Runnable retryGeometry = this::refreshVisibleGeometry;
    private final Runnable probeWide = this::probeWideLayout;
    private final Runnable reapplyDensity;
    private final Runnable rebuildWeType;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (p, key) -> {
        if (key == null || "enabled".equals(key) || CoverInputMethodConfig.KEY.equals(key)
                || CoverInputMethodConfig.FIT_KEY.equals(key) || CoverInputMethodConfig.FIT_SERVICES_KEY.equals(key)
                || CoverInputMethodConfig.SCALES_KEY.equals(key)
                || CoverInputMethodConfig.WIDE_SCALE_KEY.equals(key) || CoverInputMethodConfig.SIDE_SCALE_KEY.equals(key)
                || CoverInputMethodConfig.USER_KEY.equals(key)) schedule();
    };
    private final View.OnLayoutChangeListener layout = (v, l, t, r, b, ol, ot, or, ob) -> schedule();
    private final boolean hasStockGboardFile;
    private InputMethodService ime;
    private Dialog dialog;
    private String activeServiceId, lastServiceId, lastLogState;
    private Window window;
    private WindowManager windowManager;
    private View decor;
    private CoverImeBounds observed, fitted;
    private CoverImeDensity.Override activeDensity;
    private int lastWideScale = -1, autoWideScale, autoFitAttempts, preAutoHeight, overlapStreak;
    private long wideReadyAtMs;
    private int probesLeft;
    private boolean sideOnly, wide, sampling, windowRequested, listenerRegistered;
    private CoverGboard gboard;
    private CoverWeType wetype;
    private CoverDoubao doubao;

    static void installIfChosen(NativeModule module, String pkg) throws ReflectiveOperationException {
        if (!"ruyi".equals(Build.DEVICE) && !"bixi".equals(Build.DEVICE)) return;
        if (!CoverInputMethodConfig.canFitPackage(pkg)) return;
        SharedPreferences prefs = module.getRemotePreferences(DockConfig.GROUP);
        CoverInputMethodConfig config = CoverInputMethodConfig.read(prefs);
        if (!config.hasFitPackage(Process.myUid() / 100000, pkg)) return;
        new CoverImeClient(module, prefs, pkg, new CoverImeBounds.Reader());
    }

    CoverImeClient(NativeModule module, SharedPreferences prefs, String pkg, Geometry geometry) throws ReflectiveOperationException {
        this.module = module; this.prefs = prefs; this.pkg = pkg; this.geometry = geometry;
        hasStockGboardFile = CoverGboard.PACKAGE.equals(pkg)
                && new java.io.File("/product/app/LatinImeGoogle/gboard.rc").isFile();
        density = new CoverImeDensity.Controller(module, this::ownsService, this::resolveIncomingDensity);
        reapplyDensity = density::reapply;
        rebuildWeType = () -> { if (ime != null) wetype.rebuild(ime, windowRequested); };
        if (CoverGboard.PACKAGE.equals(pkg)) {
            hook(Application.class.getDeclaredMethod("attach", Context.class), chain -> {
                Context base = (Context) chain.getArg(0);
                if (pkg.equals(base.getPackageName())) try {
                    long version = base.getPackageManager().getPackageInfo(base.getPackageName(), 0).getLongVersionCode();
                    gboard = CoverGboard.install(module, base.getClassLoader(), version, !hasStockGboardFile);
                } catch (ReflectiveOperationException | android.content.pm.PackageManager.NameNotFoundException | RuntimeException | LinkageError e) {
                    NativeModule.warning("Gboard geometry API unavailable; using universal cover IME layout", e);
                }
                return chain.proceed(); // The host may initialize its geometry flags inside attachBaseContext.
            });
        }
        hook(Display.class.getMethod("getMetrics", DisplayMetrics.class), chain -> {
            Object result = chain.proceed();
            if (Looper.myLooper() != Looper.getMainLooper() || sampling || ime == null || fitted == null || activeDensity == null)
                return result;
            Display target = (Display) chain.getThisObject();
            Display current = displayOf(ime);
            if (current != null && target.getDisplayId() == current.getDisplayId()) {
                Configuration cfg = ime.getResources().getConfiguration();
                CoverImeDensity.applyToMetrics((DisplayMetrics) chain.getArg(0), activeDensity, fitted,
                        cfg == null ? 1f : cfg.fontScale);
            }
            return result;
        });
        hook(Display.class.getMethod("getRealMetrics", DisplayMetrics.class), chain -> {
            Object result = chain.proceed();
            if (Looper.myLooper() != Looper.getMainLooper() || sampling || ime == null || fitted == null || activeDensity == null)
                return result;
            Display target = (Display) chain.getThisObject();
            Display current = displayOf(ime);
            if (current != null && target.getDisplayId() == current.getDisplayId()) {
                Configuration cfg = ime.getResources().getConfiguration();
                CoverImeDensity.applyDensityOnly((DisplayMetrics) chain.getArg(0), activeDensity, fitted,
                        cfg == null ? 1f : cfg.fontScale);
            }
            return result;
        });
        // Resolve overrides from each real instantiated service, including secondary IME processes.
        hook(InputMethodService.class.getDeclaredMethod("onCreate"), chain -> {
            Object result = chain.proceed();
            InputMethodService service = (InputMethodService) chain.getThisObject();
            String serviceId = serviceIdFor(service);
            if (CoverInputMethodConfig.canFit(serviceId) && pkg.equals(CoverInputMethodConfig.servicePackage(serviceId))
                    && wiredClasses.add(service.getClass())) {
                try {
                    if (CoverDoubao.SERVICE.equals(serviceId) && doubao == null) try {
                        doubao = CoverDoubao.install(module, service.getClassLoader());
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        NativeModule.warning("Doubao layout API unavailable; using universal cover IME layout", e);
                    }
                    if (CoverWeType.PACKAGE.equals(pkg) && wetype == null) try {
                        long version = service.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
                        wetype = CoverWeType.install(module, service, service.getClassLoader(), version);
                    } catch (ReflectiveOperationException | android.content.pm.PackageManager.NameNotFoundException | RuntimeException | LinkageError e) {
                        NativeModule.warning("WeType layout API unavailable; using universal cover IME layout", e);
                    }
                    wire(service);
                    if (!listenerRegistered) {
                        prefs.registerOnSharedPreferenceChangeListener(preferenceListener);
                        listenerRegistered = true;
                    }
                    NativeModule.info("Cover IME callbacks ready: " + serviceId
                            + " density=" + density.isAvailable() + " resMetrics=" + density.isMetricsHooked()
                            + (wetype != null ? " wetype=" + wetype.summary() : ""));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    wiredClasses.remove(service.getClass());
                    NativeModule.warning("Cannot attach cover IME callbacks; retaining the original keyboard", e);
                }
            }
            return result;
        });
    }

    private static String serviceIdFor(InputMethodService service) {
        return new ComponentName(service, service.getClass()).flattenToShortString();
    }

    private boolean ownsService(InputMethodService service) {
        String id = serviceIdFor(service);
        return pkg.equals(CoverInputMethodConfig.servicePackage(id)) && CoverInputMethodConfig.canFit(id);
    }

    private int cachedAutoWide(String serviceId, int userWideScale) {
        int[] cached = serviceId == null ? null : autoWideCache.get(serviceId);
        return cached != null && cached[0] == userWideScale ? cached[1] : 0;
    }

    private CoverImeDensity.Resolved resolveIncomingDensity(InputMethodService service, Configuration incoming, Rect bounds, int rotation) {
        if (sampling || hasStockGboardFile || wetype != null) return null;
        String id = serviceIdFor(service);
        CoverInputMethodConfig config = CoverInputMethodConfig.read(prefs);
        if (!config.fits(user, id)) return null;
        KeyguardManager km = service.getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) return null;
        EditorInfo editor = service.getCurrentInputEditorInfo();
        if (editor != null && !ordinaryEditor(editor)) return null;
        if (service.isFullscreenMode()) return null;
        Dialog d = service.getWindow();
        Window w = d == null ? null : d.getWindow();
        if (w != null && !placement.docked(w)) return null;
        sampling = true;
        density.setSampling(true);
        try {
            CoverImeBounds measured = geometry.readIncoming(service, incoming, bounds, rotation);
            if (measured == null) return null;
            CoverInputMethodConfig.Scales scales = config.scalesFor(id);
            boolean sameLayout = id.equals(activeServiceId) && scales.wide() == lastWideScale && Objects.equals(measured, observed);
            boolean keepSide = sameLayout && sideOnly;
            boolean nextWide = measured.cameraAbove() && !keepSide;
            int cached = cachedAutoWide(id, scales.wide());
            int widePercent = sameLayout && autoWideScale > 0 ? autoWideScale : (cached > 0 ? cached : scales.wide());
            CoverImeDensity.Override override = CoverImeDensity.forCover(incoming, measured, nextWide, widePercent, scales.side());
            activeDensity = override;
            return override == null ? null : new CoverImeDensity.Resolved(measured, override);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        } finally { density.setSampling(false); sampling = false; }
    }

    private void hook(Method method, XposedInterface.Hooker callback) {
        module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(callback);
    }

    private void wire(InputMethodService service) throws ReflectiveOperationException {
        Class<?> type = service.getClass();
        hook(type.getMethod("showWindow", boolean.class), chain -> {
            if (Boolean.TRUE.equals(chain.getArg(0)) && type == chain.getThisObject().getClass()) {
                InputMethodService current = (InputMethodService) chain.getThisObject();
                start(current, current.getCurrentInputEditorInfo(), true, !current.isInputViewShown());
            }
            return chain.proceed();
        });
        hook(type.getMethod("onStartInput", EditorInfo.class, boolean.class), chain -> {
            if (type == chain.getThisObject().getClass())
                start((InputMethodService) chain.getThisObject(), (EditorInfo) chain.getArg(0), false, false);
            return chain.proceed();
        });
        hook(type.getMethod("onStartInputView", EditorInfo.class, boolean.class), chain -> {
            if (type == chain.getThisObject().getClass())
                start((InputMethodService) chain.getThisObject(), (EditorInfo) chain.getArg(0), true, false);
            Object result = chain.proceed();
            if (ime == chain.getThisObject()) {
                schedule();
                scheduleWeTypeRebuild(); // The host has now created or rebound its input view.
            }
            return result;
        });
        hook(type.getMethod("onConfigurationChanged", Configuration.class), chain -> {
            if (ime == chain.getThisObject()) refresh(false, false);
            Object result = chain.proceed();
            if (ime == chain.getThisObject()) schedule();
            return result;
        });
        // Keep cover placement steady across normal cover hide/show cycles so the dismiss and
        // next open animations do not flash. Leaving cover portrait still restores immediately.
        for (Method method : new Method[]{type.getMethod("onFinishInputView", boolean.class), type.getMethod("onFinishInput"),
                type.getMethod("onWindowHidden")}) {
            hook(method, chain -> {
                if (ime == chain.getThisObject()) {
                    windowRequested = false; overlapStreak = 0;
                    cancelWideProbe();
                    main.removeCallbacks(retryGeometry);
                }
                return chain.proceed();
            });
        }
        hook(type.getMethod("onDestroy"), chain -> {
            if (ime == chain.getThisObject()) stop(true, ime);
            main.removeCallbacks(reapplyDensity);
            main.removeCallbacks(rebuildWeType);
            autoWideCache.clear();
            density.clear();
            if (wetype != null) wetype.clear();
            return chain.proceed();
        });
        hook(type.getMethod("getMaxWidth"), chain -> ime == chain.getThisObject() && fitted != null
                ? (wide ? fitted.fullWidth() : fitted.sideWidth()) : chain.proceed());
        hook(service.getWindow().getClass().getMethod("onWindowAttributesChanged", LayoutParams.class), chain -> {
            if (chain.getThisObject() == dialog && fitted != null && !placement.isWriting()) {
                if (!placement.enforceOnIncoming((LayoutParams) chain.getArg(0))) schedule();
            }
            return chain.proceed();
        });
        // Some IMEs (e.g. HeliBoard, Gboard, Xiaomi Type) measure or check cutout via service WindowManager metrics.
        Class<?> wmClass = service.getSystemService(WindowManager.class).getClass();
        XposedInterface.Hooker metricsHook = chain -> {
            WindowMetrics actual = (WindowMetrics) chain.proceed();
            if (Looper.myLooper() != Looper.getMainLooper() || sampling || windowManager != chain.getThisObject() || fitted == null) return actual;
            return fitted.keyboardMetrics(actual, wide, activeDensity == null ? 0 : activeDensity.densityDpi());
        };
        hook(wmClass.getMethod("getCurrentWindowMetrics"), metricsHook);
        hook(wmClass.getMethod("getMaximumWindowMetrics"), metricsHook);
        hook(service.getWindow().getWindow().getDecorView().getClass().getMethod("dispatchApplyWindowInsets", WindowInsets.class), chain -> {
            if (decor != chain.getThisObject()) return chain.proceed();
            if (fitted == null) {
                retryVisibleGeometry();
                return chain.proceed();
            }
            // The keyboard area is already outside the camera. Do not charge its root the same side inset twice.
            return chain.proceed(new Object[]{CoverImeBounds.withoutCamera((WindowInsets) chain.getArg(0))});
        });
        hook(type.getMethod("onComputeInsets", InputMethodService.Insets.class), chain -> {
            Object result = chain.proceed();
            if (chain.getThisObject() == ime) {
                if (fitted == null) retryVisibleGeometry();
                else checkVisibleArea((InputMethodService.Insets) chain.getArg(0));
            }
            return result;
        });
    }

    static boolean ordinaryEditor(EditorInfo info) {
        if (info == null || info.inputType == InputType.TYPE_NULL) return false;
        int type = info.inputType & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        return type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                && type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                && type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                && type != (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    }

    private void start(InputMethodService service, EditorInfo editor, boolean forWindow, boolean syncDensityNow) {
        String id = serviceIdFor(service);
        if (ime != service) stop(false, ime);
        if (!ordinaryEditor(editor) || !CoverInputMethodConfig.read(prefs).fits(user, id)) {
            stop(true, service);
            return;
        }
        if (ime == null) {
            ime = service; activeServiceId = id; lastServiceId = id;
            dialog = service.getWindow(); window = dialog.getWindow(); decor = window.getDecorView();
            windowManager = service.getSystemService(WindowManager.class);
            decor.addOnLayoutChangeListener(layout);
            service.getSystemService(DisplayManager.class).registerDisplayListener(this, main);
        }
        boolean firstWindow = forWindow && !windowRequested;
        windowRequested |= forWindow;
        refresh(firstWindow, syncDensityNow);
    }

    private void refresh(boolean firstWindow, boolean syncDensityNow) {
        CoverInputMethodConfig config = CoverInputMethodConfig.read(prefs);
        if (ime == null) {
            if (density.hasApplied() && (lastServiceId == null || !config.fits(user, lastServiceId))) {
                activeDensity = null;
                if (density.sync(null, null, null)) scheduleReapply();
            }
            return;
        }
        KeyguardManager km = ime.getSystemService(KeyguardManager.class);
        if (!config.fits(user, activeServiceId) || (km != null && km.isKeyguardLocked())) {
            stop(true, ime);
            return;
        }
        sampling = true;
        density.setSampling(true);
        boolean needReapply = false, weTypeChanged = false;
        try {
            CoverImeBounds next = !ime.isFullscreenMode() && placement.docked(window) ? geometry.read(ime) : null;
            CoverInputMethodConfig.Scales scales = config.scalesFor(activeServiceId);
            boolean scaleChanged = scales.wide() != lastWideScale;
            if (scaleChanged) {
                if (activeServiceId != null) autoWideCache.remove(activeServiceId);
                autoWideScale = 0; autoFitAttempts = 0; preAutoHeight = 0;
                sideOnly = false; overlapStreak = 0;
                lastWideScale = scales.wide();
            } else if (!Objects.equals(next, observed)) {
                sideOnly = false; autoFitAttempts = 0; preAutoHeight = 0; overlapStreak = 0;
                autoWideScale = cachedAutoWide(activeServiceId, scales.wide());
            }
            boolean matched = false;
            if (next != null && gboard != null) try { matched = gboard.hasMatchingProfile(ime, firstWindow || observed == null); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                gboard.bounds = null; gboard = null;
                NativeModule.warning("Gboard rule lookup unavailable; retaining universal cover IME layout", e);
            }
            observed = next;
            CoverImeBounds prior = fitted;
            boolean wasWide = wide;
            fitted = matched || hasStockGboardFile ? null : next;
            wide = fitted != null && fitted.cameraAbove() && !sideOnly;
            if (gboard != null) gboard.bounds = sideOnly ? null : fitted;

            boolean densityChanged = false;
            int widePercent = autoWideScale > 0 ? autoWideScale : scales.wide();
            if (wetype != null) {
                // Dedicated m1 layout adapter keeps Resources at native 520 dpi so XML and Canvas stay consistent.
                activeDensity = null;
                needReapply = density.sync(ime, null, null);
                CoverWeType.State wtState = fitted == null ? null
                        : CoverWeType.State.compute(fitted, wide, scales.wide(), scales.side());
                weTypeChanged = wetype.sync(wtState);
            } else {
                CoverImeDensity.Override nextDensity = fitted == null ? null
                        : CoverImeDensity.forCover(density.rawConfigFor(ime), fitted, wide, widePercent, scales.side());
                densityChanged = !Objects.equals(activeDensity, nextDensity);
                activeDensity = nextDensity;
                needReapply = density.sync(ime, fitted, nextDensity);
            }
            if (fitted == null) placement.restore(window); else placement.apply(window, fitted, wide);
            boolean doubaoChanged = doubao != null && doubao.sync(decor,
                    CoverDoubao.SERVICE.equals(activeServiceId) ? fitted : null, wide,
                    wide ? widePercent : scales.side());
            boolean changed = densityChanged || weTypeChanged || doubaoChanged || wasWide != wide || !Objects.equals(prior, fitted);
            if (!wide || !windowRequested) cancelWideProbe();
            else if (firstWindow || changed || needReapply) {
                wideReadyAtMs = SystemClock.uptimeMillis() + SETTLE_MS;
                overlapStreak = 0;
                cancelWideProbe();
                probesLeft = 3;
                main.postAtTime(probeWide, wideReadyAtMs);
            }
            if (changed) {
                decor.requestApplyInsets(); decor.requestLayout();
            }
            logState();
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            NativeModule.warning("IME geometry unavailable for this session; restoring original window", unavailable);
            stop(true, ime);
            return;
        } finally { density.setSampling(false); sampling = false; }
        if (needReapply) {
            if (syncDensityNow) density.reapply(); else scheduleReapply();
        }
        if (weTypeChanged || firstWindow) scheduleWeTypeRebuild();
    }

    private void logState() {
        String state = activeServiceId + " fitted=" + (fitted != null) + " wide=" + wide + " sideOnly=" + sideOnly
                + " dpi=" + (activeDensity == null ? 0 : activeDensity.densityDpi())
                + " width=" + (fitted == null ? 0 : (wide ? fitted.fullWidth() : fitted.sideWidth()));
        if (!state.equals(lastLogState)) {
            lastLogState = state;
            NativeModule.info("Cover IME state: " + state);
        }
    }

    private void cancelWideProbe() {
        main.removeCallbacks(probeWide);
        probesLeft = 0;
    }

    // A static keyboard can finish all traversals during SETTLE_MS. Ask the framework for
    // fresh insets on separate traversals, never count a saved Insets object twice.
    private void probeWideLayout() {
        if (!windowRequested || !wide || sideOnly || decor == null || probesLeft <= 0) return;
        if (decor.isAttachedToWindow() && decor.isShown()) decor.requestLayout();
        if (--probesLeft > 0) main.postDelayed(probeWide, 48L);
    }

    /** A tall keyboard may exceed the bottom-strip budget at the user's wide scale. Wait for layout/recomposition
     * to settle, try up to two bounded density auto-fit steps (cached per service), and fall back to side if needed. */
    private void checkVisibleArea(InputMethodService.Insets insets) {
        if (!windowRequested || fitted == null || !wide || sideOnly || density.isPending() || !decor.isAttachedToWindow()
                || !decor.isLaidOut() || decor.isLayoutRequested()) return;
        if (SystemClock.uptimeMillis() < wideReadyAtMs) return;
        int[] xy = new int[2]; decor.getLocationOnScreen(xy);
        Rect frame = new Rect(xy[0], xy[1], xy[0] + decor.getWidth(), xy[1] + decor.getHeight());
        if (!fitted.needsSide(frame, insets)) {
            overlapStreak = 0;
            if (frame.width() >= fitted.fullWidth() && insets.visibleTopInsets > 0
                    && insets.visibleTopInsets < frame.height()) cancelWideProbe();
            return;
        }
        if (++overlapStreak < 2) {
            if (!main.hasCallbacks(probeWide)) {
                probesLeft = 1;
                main.postDelayed(probeWide, 48L);
            }
            return;
        }
        cancelWideProbe();
        overlapStreak = 0;
        if (wetype == null) {
            int actualHeight = frame.bottom - (frame.top + insets.visibleTopInsets);
            int budget = fitted.bottomStripHeight();
            boolean canAutoFit = actualHeight > budget
                    && (autoFitAttempts == 0 || (autoFitAttempts == 1 && preAutoHeight - actualHeight >= 16));
            if (canAutoFit) {
                // The measured height belongs to this service's last applied scale, even if a save is queued.
                int userWide = lastWideScale;
                int current = autoWideScale > 0 ? autoWideScale : userWide;
                int next = CoverImeDensity.autoFitPercent(current, actualHeight, budget, AUTO_MIN_SCALE);
                if (next > 0) {
                    preAutoHeight = actualHeight;
                    autoWideScale = next;
                    autoFitAttempts++;
                    if (activeServiceId != null) autoWideCache.put(activeServiceId, new int[]{userWide, next});
                    NativeModule.info("Cover IME auto-fit wide: service=" + activeServiceId + " height=" + actualHeight
                            + " budget=" + budget + " scale=" + current + "->" + next);
                    schedule();
                    return;
                }
            }
        }
        if (activeServiceId != null) autoWideCache.remove(activeServiceId);
        autoWideScale = 0;
        sideOnly = true;
        if (gboard != null) gboard.bounds = null;
        NativeModule.info("Cover IME fallback to side: service=" + activeServiceId + " frame=" + frame
                + " visibleTop=" + insets.visibleTopInsets + " contentTop=" + insets.contentTopInsets
                + " touch=" + insets.touchableInsets + " holeBottom=" + fitted.bottom());
        schedule(); // Never change WindowManager parameters from inside the insets traversal.
    }

    private void stop(boolean restoreDensity, InputMethodService target) {
        cancelWideProbe();
        if (doubao != null) doubao.sync(null, null, false, 0);
        if (restoreDensity) {
            activeDensity = null;
            if (density.sync(target, null, null)) scheduleReapply();
            if (wetype != null) {
                wetype.sync(null);
                if (wetype.needsRebuild() && target != null) main.post(() -> {
                    if (ime == null || ime == target) wetype.rebuild(target, false);
                });
            }
        }
        if (ime == null) return;
        ime.getSystemService(DisplayManager.class).unregisterDisplayListener(this);
        decor.removeOnLayoutChangeListener(layout); main.removeCallbacks(update); main.removeCallbacks(retryGeometry);
        fitted = null; observed = null; sideOnly = false; wide = false; windowRequested = false;
        lastWideScale = -1; autoWideScale = 0; autoFitAttempts = 0; preAutoHeight = 0; overlapStreak = 0; wideReadyAtMs = 0;
        if (gboard != null) gboard.bounds = null;
        placement.restore(window); decor.requestApplyInsets(); decor.requestLayout();
        ime = null; dialog = null; activeServiceId = null; window = null; windowManager = null; decor = null;
    }

    private static Display displayOf(InputMethodService service) {
        try { return service == null ? null : service.getDisplay(); }
        catch (UnsupportedOperationException ignored) { return null; }
    }

    // Insets can arrive after the first show without a resize. Re-read after traversal, while the
    // view is still requested; never rewrite window attributes or rebuild a keyboard inside traversal.
    private void refreshVisibleGeometry() {
        if (windowRequested && observed == null) refresh(false, false);
    }
    private void retryVisibleGeometry() {
        if (windowRequested && observed == null && !hasStockGboardFile
                && !main.hasCallbacks(update) && !main.hasCallbacks(retryGeometry))
            main.post(retryGeometry);
    }

    private void schedule() { main.removeCallbacks(update); main.post(update); }
    private void scheduleReapply() { main.removeCallbacks(reapplyDensity); main.post(reapplyDensity); }
    private void scheduleWeTypeRebuild() {
        if (wetype != null && wetype.needsRebuild() && (fitted == null || windowRequested)
                && !main.hasCallbacks(rebuildWeType)) main.post(rebuildWeType);
    }
    @Override public void onDisplayChanged(int id) { Display d = displayOf(ime); if (d != null && d.getDisplayId() == id) schedule(); }
    @Override public void onDisplayAdded(int id) { }
    @Override public void onDisplayRemoved(int id) { schedule(); }
}
