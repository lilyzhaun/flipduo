// SPDX-License-Identifier: AGPL-3.0-only
// Window/configuration strategy adapted from parallelcc/MixFlipMod SystemHook.kt.
// Author: parallelcc. https://github.com/parallelcc/MixFlipMod
// True-fullscreen property and Insets port: commit 6b02e8cec6497efd2a07b9ba1307fb9c2f979867.
package com.flipduo.module;

import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.IBinder;
import android.view.DisplayCutout;
import android.view.WindowInsets;
import android.view.WindowManager;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.*;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Per-app cover modes: preserve the original cutout, or opt into MixFlipMod true fullscreen. */
final class AppCutoutHook {
    private static final String FULL_SCREEN = "miui.supportFlipFullScreen";
    private static final String WATCH_OVERLAY = "miui.supportFlipWatchOverlayGroupView";
    private static final String HIDE_OUTER_KEY = "hide_outer_apps";
    private static final Set<String> HIDE_OUTER_ALLOWED = Set.of(
            "com.miui.weather2", "com.xiaomi.smarthome", "com.netease.cloudmusic", "com.miui.player",
            "com.android.calendar", "com.android.contacts", "com.android.deskclock", "com.android.mms",
            "com.android.soundrecorder", "com.miui.calculator", "com.miui.gallery",
            "com.sina.weibo", "com.mt.mtxx.mtxx", "com.tencent.news");
    private volatile CutoutAppConfig.Snapshot policy = CutoutAppConfig.Snapshot.EMPTY;
    private volatile Set<String> hideOuterApps = Set.of();
    // Ordered only on the settings paths. Window callbacks read the immutable snapshot without locking.
    private int displayBoot = -1;
    private long displayTime = -1;
    private Method removeSourceAt;
    private DisplayCutout noCutout;
    private RustGalleryLayout galleryLayout;
    // Some system apps choose their own resource density. Scale their windows in system_server.
    private volatile boolean compatScaleAvailable;
    private Field packageNameField, activityInfoField, windowAttrs, windowActivityRecord, windowGlobalScale, windowInvGlobalScale;
    private Field windowClientScale, windowNeedHwResizer;
    private Method activityInMiuiSizeCompat, activityHasSizeCompatBounds, fixedOrientationLetterbox, getActivityType;
    private final Map<String, Boolean> configuredSystemPackages = new ConcurrentHashMap<>();
    private final Map<Object, Float> nativeClientScales = Collections.synchronizedMap(new WeakHashMap<>());
    private final Set<String> reportedPackages = ConcurrentHashMap.newKeySet();
    private final Set<String> reportedConfigurations = ConcurrentHashMap.newKeySet();
    private final Set<String> reportedCompatScales = ConcurrentHashMap.newKeySet();
    private SharedPreferences preferences;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;
    private final NativeModule module;
    private final Method getBounds, setAppBounds, getWindowingMode, getDisplayContent, getConfiguration, getResolved;
    private final Field windowConfiguration;

    private AppCutoutHook(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        this.module = module;
        windowConfiguration = field(Configuration.class, "windowConfiguration");
        Class<?> wc = loader.loadClass("android.app.WindowConfiguration");
        getBounds = method(wc, "getBounds");
        setAppBounds = method(wc, "setAppBounds", Rect.class);
        getWindowingMode = method(wc, "getWindowingMode");
        getDisplayContent = method(loader.loadClass("com.android.server.wm.WindowContainer"), "getDisplayContent");
        Class<?> container = loader.loadClass("com.android.server.wm.ConfigurationContainer");
        getConfiguration = method(container, "getConfiguration");
        getResolved = method(container, "getResolvedOverrideConfiguration");
    }

    static AppCutoutHook install(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        AppCutoutHook policy = new AppCutoutHook(module, loader);
        policy.bind(loader);
        return policy;
    }

    private void bind(ClassLoader loader) throws ReflectiveOperationException {
        // Resolve the device's complete API surface before registering any hooks.
        Class<?> ipm = loader.loadClass("com.android.server.pm.IPackageManagerBase");
        Method activityInfo = method(ipm, "getActivityInfo", ComponentName.class, long.class, int.class);
        Method applicationInfo = method(ipm, "getApplicationInfo", String.class, long.class, int.class);
        Method property = method(ipm, "getPropertyAsUser", String.class, String.class, String.class, int.class);
        Constructor<?> propertyConstructor = loader.loadClass("android.content.pm.PackageManager$Property")
                .getDeclaredConstructor(String.class, boolean.class, String.class, String.class);
        propertyConstructor.setAccessible(true);

        Class<?> activity = loader.loadClass("com.android.server.wm.ActivityRecord");
        try { galleryLayout = new RustGalleryLayout(activity); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError error) { NativeModule.warning("Rust Gallery layout option unavailable", error); }
        Class<?> controller = loader.loadClass("com.android.server.wm.BoundsCompatController");
        Field owner = field(controller, "mOwner"), packageName = field(activity, "packageName");
        packageNameField = packageName;
        Method fixedAspect = method(controller, "canUseFixedAspectRatio", Configuration.class);
        Method cutoutMode = method(loader.loadClass("android.view.WindowLayoutStubImpl"),
                "getLayoutInDisplayCutoutMode", WindowManager.LayoutParams.class);
        Method activityResolve = method(activity, "resolveOverrideConfiguration", Configuration.class);
        Method activityForToken = method(activity, "forTokenLocked", IBinder.class);
        Class<?> process = loader.loadClass("com.android.server.wm.WindowProcessController");
        Field packages = field(process, "mPkgList");
        Field configActivity = field(process, "mConfigActivityRecord");
        Method processResolve = method(process, "resolveOverrideConfiguration", Configuration.class);

        Class<?> window = loader.loadClass("com.android.server.wm.WindowState");
        Class<?> state = loader.loadClass("android.view.InsetsState"), source = loader.loadClass("android.view.InsetsSource");
        Method fillInsets = method(window, "fillInsetsState", state, boolean.class);
        Method owningPackage = method(window, "getOwningPackage"), compatInsets = method(window, "getCompatInsetsState");
        Field attrs = field(window, "mAttrs"), scale = field(window, "mGlobalScale");
        windowAttrs = attrs; windowGlobalScale = scale;
        Method cutout = method(state, "getDisplayCutout"), setCutout = method(state, "setDisplayCutout", DisplayCutout.class);
        Method sourceSize = method(state, "sourceSize"), sourceAt = method(state, "sourceAt", int.class);
        Method sourceType = method(source, "getType"), addSource = method(state, "addSource", source);
        Method displayFrame = method(state, "getDisplayFrame");
        Constructor<?> copySource = source.getDeclaredConstructor(source);
        copySource.setAccessible(true);
        // Optional capability: failure must not disable the existing cutout-preserving mode.
        try {
            Method remove = method(state, "removeSourceAt", int.class);
            DisplayCutout empty = (DisplayCutout) field(DisplayCutout.class, "NO_CUTOUT").get(null);
            removeSourceAt = remove; noCutout = empty;
        } catch (ReflectiveOperationException error) {
            NativeModule.warning("True fullscreen cutout removal unavailable; original mode retained", error);
        }

        hook(activityInfo, chain -> {
            Object result = chain.proceed();
            if (result instanceof ActivityInfo info) recordConfiguredSystemFlag(info.packageName, info.applicationInfo);
            // Cover capability is a declaration, not the display state at the moment PackageManager was queried.
            if (!(result instanceof ActivityInfo info) || !policy.selected(info.packageName)) return result;
            ActivityInfo copy = new ActivityInfo(info);
            copy.metaData = fullscreenMetadata(info.metaData);
            return copy;
        });
        hook(applicationInfo, chain -> {
            Object result = chain.proceed();
            if (result instanceof ApplicationInfo info) recordConfiguredSystemFlag(info.packageName, info);
            if (!(result instanceof ApplicationInfo info) || !policy.selected(info.packageName)) return result;
            ApplicationInfo copy = new ApplicationInfo(info);
            copy.metaData = fullscreenMetadata(info.metaData);
            return copy;
        });
        hook(fixedAspect, chain -> {
            Object result = chain.proceed();
            CutoutAppConfig.Snapshot snapshot = policy;
            if (snapshot.apps().isEmpty()) return result;
            Object record = owner.get(chain.getThisObject());
            return record != null && snapshot.selected(packageName.get(record)) && cover(displayConfiguration(record)) ? false : result;
        });
        hook(property, chain -> {
            CutoutAppConfig.Snapshot snapshot = policy;
            if (WATCH_OVERLAY.equals(chain.getArg(0)) && snapshot.selected(chain.getArg(1))) {
                return propertyConstructor.newInstance(WATCH_OVERLAY, !snapshot.trueFullscreen(chain.getArg(1), noCutout != null), chain.getArg(1), chain.getArg(2));
            }
            return chain.proceed();
        });
        hook(cutoutMode, chain -> {
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) chain.getArg(0);
            if (lp != null && policy.selected(lp.packageName) && lp.token != null) {
                Object record = activityForToken.invoke(null, lp.token);
                if (record != null && cover(displayConfiguration(record))) return WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            return chain.proceed();
        });
        hook(activityResolve, chain -> {
            Object record = chain.getThisObject();
            String pkg = (String) packageName.get(record);
            if (pkg != null && activityInfoField != null) {
                ActivityInfo info = (ActivityInfo) activityInfoField.get(record);
                if (info != null) recordConfiguredSystemFlag(pkg, info.applicationInfo);
            }
            Object result = chain.proceed();
            CutoutAppConfig.Snapshot snapshot = policy;
            boolean forced = snapshot.selected(pkg);
            Integer systemPercent = pkg == null ? null : snapshot.systemScales().get(pkg);
            boolean gallery = snapshot.rustGalleryLayout() && galleryLayout != null && RustGalleryLayout.PACKAGE.equals(pkg);
            boolean hideOuterScreenType = pkg != null && galleryLayout != null && hideOuterApps.contains(pkg)
                    && (!RustGalleryLayout.PACKAGE.equals(pkg) || !galleryLayout.isNativeGalleryRecord(record));
            if (forced || systemPercent != null || gallery || hideOuterScreenType) {
                Configuration base = displayConfiguration(record);
                Configuration parent = (Configuration) chain.getArg(0);
                Configuration resolved = (Configuration) getResolved.invoke(record);
                boolean resize = (forced || systemPercent != null) && cover(base);
                // The window policy owns system-app content size. A HOME/overlay host skipped there
                // must not accidentally receive a density override via this activity callback instead.
                boolean systemCompat = compatScaleAvailable && isSystemApp(record);
                // Gallery reads the actual display's OEM screen type. Its layout is independent of model-specific pixel sizes.
                if (base != null && (resize || gallery || hideOuterScreenType) && fullscreen(resolved, parent)) {
                    if (resize) {
                        if (forced) fullAppBounds(resolved, pkg, base, systemCompat ? CutoutAppConfig.SYSTEM_SCALE : snapshot.scaleFor(pkg, noCutout != null));
                        else if (!systemCompat) scaleSystemContent(resolved, parent, systemPercent);
                    }
                    if (gallery) {
                        Rect max = galleryLayout.apply(record, resolved, parent, base);
                        if (max != null && reportedConfigurations.add("gallery:regularLayout"))
                            NativeModule.info("Rust Gallery MainActivity override prepared: screenType=0 maxBounds=" + max);
                    } else if (hideOuterScreenType && galleryLayout.applyScreenType(resolved, parent, base)
                            && reportedConfigurations.add("hideOuter:" + pkg)) {
                        NativeModule.info("HideOuter cover screenType override prepared: package=" + pkg + " screenType=0");
                    }
                }
            }
            // On the inner display the freshly resolved native configuration is left untouched. No cached cover DPI
            // survives here: ConfigurationContainer rebuilt this override before comparison and IPC dispatch.
            return result;
        });
        hook(processResolve, chain -> {
            Object result = chain.proceed();
            List<?> processPackages = (List<?>) packages.get(chain.getThisObject());
            Object record = configActivity.get(chain.getThisObject());
            CutoutAppConfig.Snapshot snapshot = policy;
            // Follow-system uses the normal Activity -> merged override -> process listener. Do not scale it twice.
            if (record != null && !processPackages.isEmpty() && processPackages.stream().allMatch(snapshot::selected)) {
                String pkg = (String) processPackages.get(0);
                boolean supportsTrueFullscreen = noCutout != null;
                boolean systemCompat = compatScaleAvailable && isSystemApp(record);
                int percent = systemCompat ? CutoutAppConfig.SYSTEM_SCALE : snapshot.scaleFor(pkg, supportsTrueFullscreen);
                if (systemCompat || processPackages.stream().allMatch(p -> snapshot.scaleFor(p, supportsTrueFullscreen) == percent)) {
                    Configuration base = displayConfiguration(record);
                    Configuration activityConfig = (Configuration) getConfiguration.invoke(record);
                    if (cover(base) && fullscreen(activityConfig, activityConfig))
                        fullAppBounds((Configuration) getResolved.invoke(chain.getThisObject()), pkg, base, percent);
                }
            }
            Set<String> outerTargets = hideOuterApps;
            if (record != null && !processPackages.isEmpty() && galleryLayout != null && !outerTargets.isEmpty()
                    && processPackages.stream().allMatch(p -> p instanceof String s && outerTargets.contains(s)
                            && !RustGalleryLayout.PACKAGE.equals(s))) {
                Configuration base = displayConfiguration(record);
                Configuration activityConfig = (Configuration) getConfiguration.invoke(record);
                if (base != null && fullscreen(activityConfig, activityConfig)) {
                    galleryLayout.applyScreenType((Configuration) getResolved.invoke(chain.getThisObject()), activityConfig, base);
                }
            }
            return result;
        });
        hook(fillInsets, chain -> {
            Object result = chain.proceed();
            CutoutAppConfig.Snapshot snapshot = policy;
            if (snapshot.apps().isEmpty()) return result;
            String pkg = (String) owningPackage.invoke(chain.getThisObject());
            // Use the target display, not the density/compat-scaled frame being sent to this client.
            if (!snapshot.selected(pkg) || !cover(displayConfiguration(chain.getThisObject()))) return result;
            Object w = chain.getThisObject(), out = chain.getArg(0);
            Configuration config = (Configuration) getConfiguration.invoke(w);
            if (!fullscreen(config, config)) return result;
            if (snapshot.trueFullscreen(pkg, noCutout != null)) {
                // Upstream: only this IPC output loses camera avoidance. Never mutate the shared source.
                setCutout.invoke(out, noCutout);
                for (int i = (int) sourceSize.invoke(out) - 1; i >= 0; i--) {
                    Object s = sourceAt.invoke(out, i);
                    if ((int) sourceType.invoke(s) == WindowInsets.Type.displayCutout()) removeSourceAt.invoke(out, i);
                }
                if (reportedPackages.add(pkg)) NativeModule.info("AppCutout true-fullscreen package=" + pkg
                        + " frame=" + displayFrame.invoke(out) + " cameraInsets=removed");
                return result;
            }
            // The same per-window, rotation/scale-adjusted source used by stock fillInsetsState.
            // Run after lower-priority hooks; preserve the cutout even if one stripped the IPC output.
            Object original = compatInsets.invoke(w);
            DisplayCutout geometry = (DisplayCutout) cutout.invoke(original);
            setCutout.invoke(out, geometry);
            int count = (int) sourceSize.invoke(original), cameraSources = 0;
            for (int i = 0; i < count; i++) {
                Object s = sourceAt.invoke(original, i);
                if ((int) sourceType.invoke(s) == WindowInsets.Type.displayCutout()) {
                    addSource.invoke(out, copySource.newInstance(s));
                    cameraSources++;
                }
            }
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) attrs.get(w);
            if (lp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION && reportedPackages.add(pkg)) {
                NativeModule.info("AppCutout delivered package=" + pkg + " frame=" + displayFrame.invoke(out) + " scale=" + scale.get(w)
                        + " cutout=" + geometry + " cutoutSources=" + cameraSources);
            }
            return result;
        });
        installCompatScaleHooks(loader, activity, window);
        preferences = module.getRemotePreferences(DockConfig.GROUP);
        preferenceListener = (prefs, key) -> {
            if (key == null || CutoutAppConfig.KEY.equals(key) || CutoutAppConfig.LEGACY_KEY.equals(key)
                    || CutoutAppConfig.SCALES_KEY.equals(key) || CutoutAppConfig.TRUE_FULLSCREEN_KEY.equals(key)
                    || CutoutAppConfig.SYSTEM_SCALES_KEY.equals(key) || RustGalleryLayout.KEY.equals(key)
                    || HIDE_OUTER_KEY.equals(key) || "enabled".equals(key)) readPreference();
        };
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        readPreference();
        NativeModule.info("AppCutout system hooks installed; compatScale=" + compatScaleAvailable
                + " Rust Gallery layout policy " + RustGalleryLayout.POLICY_VERSION
                + " available=" + (galleryLayout != null));
    }

    private void installCompatScaleHooks(ClassLoader loader, Class<?> activity, Class<?> window) {
        try {
            activityInfoField = field(activity, "info");
            activityInMiuiSizeCompat = method(activity, "inMiuiSizeCompatMode");
            activityHasSizeCompatBounds = method(activity, "hasSizeCompatBounds");
            fixedOrientationLetterbox = method(activity, "isLetterboxedForFixedOrientationAndAspectRatio");
            windowActivityRecord = field(window, "mActivityRecord");
            windowInvGlobalScale = field(window, "mInvGlobalScale");
            Field wsLayoutNeeded = field(window, "mLayoutNeeded");
            Method wsUpdateGlobalScale = method(window, "updateGlobalScale");
            Method wsHasCompatScale = method(window, "hasCompatScale");
            Method wsOnConfigChanged = method(window, "onConfigurationChanged", Configuration.class);
            windowClientScale = field(window, "mCompatScale");
            windowNeedHwResizer = field(window, "mNeedHWResizer");
            getActivityType = method(loader.loadClass("android.app.WindowConfiguration"), "getActivityType");
            var updateScale = module.getInvoker(wsUpdateGlobalScale).setType(XposedInterface.Invoker.Type.Chain.FULL);

            hook(wsUpdateGlobalScale, chain -> {
                Object w = chain.getThisObject();
                float before = windowGlobalScale.getFloat(w);
                float clientBefore = windowClientScale.getFloat(w);
                // hasCompatScale() inside the native calculation must see only native reasons to scale.
                // layoutForART also has an early return that does not rebuild the client scale.
                Float previous = nativeClientScales.remove(w);
                if (previous != null) windowClientScale.setFloat(w, previous);
                Object result = chain.proceed();
                boolean scaled = applyWindowCompatScale(w);
                if ((scaled || previous != null) && (before != windowGlobalScale.getFloat(w) || clientBefore != windowClientScale.getFloat(w))) {
                    wsLayoutNeeded.setBoolean(w, true);
                }
                return result;
            });
            hook(wsHasCompatScale, chain -> Boolean.TRUE.equals(chain.proceed()) || nativeClientScales.containsKey(chain.getThisObject()));
            hook(wsOnConfigChanged, chain -> {
                Object result = chain.proceed();
                Object w = chain.getThisObject();
                if (nativeClientScales.containsKey(w) || windowCompatScale(w) != 1f) updateScale.invoke(w);
                return result;
            });
            compatScaleAvailable = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            compatScaleAvailable = false;
            NativeModule.warning("System-app compat-scale hooks unavailable; falling back to density scaling", error);
            return;
        }
        installMiuiCompatScaleHooks(loader, activity);
    }

    /** Optional MIUI SizeCompat path for system apps that stay in stock fixed-aspect mode under "follow system". */
    private void installMiuiCompatScaleHooks(ClassLoader loader, Class<?> activity) {
        try {
            Class<?> atms = loader.loadClass("com.android.server.wm.ActivityTaskManagerServiceImpl");
            Method getGlobalScale = method(atms, "getGlobalScale", activity);
            hook(getGlobalScale, chain -> {
                Object result = chain.proceed();
                if (!(result instanceof Float base) || base <= 0f) return result;
                Object record = chain.getArg(0);
                if (record == null || !isSystemApp(record)) return result;
                String pkg = (String) packageNameField.get(record);
                CutoutAppConfig.Snapshot snapshot = policy;
                if (pkg == null || snapshot.selected(pkg)) return result;
                Integer percent = snapshot.systemScales().get(pkg);
                if (percent == null || percent == CutoutAppConfig.SYSTEM_SCALE) return result;
                Configuration baseDisplay = displayConfiguration(record);
                Configuration recordConfig = (Configuration) getConfiguration.invoke(record);
                if (!cover(baseDisplay) || !fullscreen(recordConfig, recordConfig) || !scalableActivity(recordConfig)) return result;
                return CutoutAppConfig.scaledCompatFactor(base, percent);
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("ATMS global-scale hook unavailable; stock MIUI compat scale retained", error);
        }
        try {
            Class<?> utils = loader.loadClass("com.android.server.wm.BoundsCompatUtils");
            Method byName = optionalMethod(utils, "getGlobalScaleByName", String.class, int.class, Rect.class, boolean.class, float.class);
            if (byName == null) byName = method(utils, "getGlobalScaleByName", String.class, int.class, Rect.class);
            hook(byName, chain -> {
                Object result = chain.proceed();
                if (!(result instanceof Float base) || base <= 0f) return result;
                if (!(chain.getArg(0) instanceof String pkg) || !(chain.getArg(2) instanceof Rect bounds)) return result;
                if (!Boolean.TRUE.equals(configuredSystemPackages.get(pkg))) return result;
                CutoutAppConfig.Snapshot snapshot = policy;
                if (snapshot.selected(pkg)) return result;
                Integer percent = snapshot.systemScales().get(pkg);
                if (percent == null || percent == CutoutAppConfig.SYSTEM_SCALE) return result;
                if (!CutoutAppConfig.isCoverDisplay(bounds.width(), bounds.height())) return result;
                return CutoutAppConfig.scaledCompatFactor(base, percent);
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            NativeModule.warning("BoundsCompatUtils global-scale hook unavailable; stock MIUI compat scale retained", error);
        }
    }

    private static boolean isSystemFlags(int flags) {
        return (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    private void recordConfiguredSystemFlag(String pkg, ApplicationInfo app) {
        if (pkg == null || app == null) return;
        CutoutAppConfig.Snapshot snapshot = policy;
        if (snapshot.selected(pkg) || snapshot.systemScales().containsKey(pkg)) {
            configuredSystemPackages.put(pkg, isSystemFlags(app.flags));
        }
    }

    private boolean isSystemApp(Object record) {
        if (record == null || activityInfoField == null) return false;
        try {
            ActivityInfo info = (ActivityInfo) activityInfoField.get(record);
            ApplicationInfo app = info == null ? null : info.applicationInfo;
            return app != null && isSystemFlags(app.flags);
        } catch (ReflectiveOperationException ignored) { return false; }
    }

    private boolean scalableActivity(Configuration config) throws ReflectiveOperationException {
        if (config == null) return false;
        int type = (int) getActivityType.invoke(windowConfiguration.get(config));
        // WindowConfiguration: UNDEFINED, STANDARD, or an ASSISTANT activity with its own window.
        return type == 0 || type == 1 || type == 4;
    }

    private boolean applyWindowCompatScale(Object w) throws ReflectiveOperationException {
        float factor = windowCompatScale(w);
        if (factor == 1f) return false;
        // WindowState passes mCompatScale (not mGlobalScale) to ViewRootImpl at add and relayout.
        // The client divides its bounds by that scale; the Surface and input use the global pair.
        float nativeClient = windowClientScale.getFloat(w);
        float client = nativeClient * factor;
        float global = windowGlobalScale.getFloat(w) * factor;
        if (!(client > 0f && global > 0f && Float.isFinite(client) && Float.isFinite(global))) return false;
        windowClientScale.setFloat(w, client);
        windowGlobalScale.setFloat(w, global);
        windowInvGlobalScale.setFloat(w, 1f / global);
        nativeClientScales.put(w, nativeClient);
        String pkg = (String) packageNameField.get(windowActivityRecord.get(w));
        if (reportedCompatScales.add(pkg)) {
            NativeModule.info("AppCutout compat-scale package=" + pkg + " client=" + client + " surface=" + global);
        }
        return true;
    }

    private float windowCompatScale(Object window) throws ReflectiveOperationException {
        CutoutAppConfig.Snapshot snapshot = policy;
        if (!compatScaleAvailable || window == null || (snapshot.apps().isEmpty() && snapshot.systemScales().isEmpty())) return 1f;
        Object record = windowActivityRecord.get(window);
        if (record == null) return 1f;
        String pkg = (String) packageNameField.get(record);
        if (pkg == null) return 1f;
        int percent = snapshot.selected(pkg)
                ? snapshot.scaleFor(pkg, noCutout != null)
                : snapshot.systemScales().getOrDefault(pkg, CutoutAppConfig.SYSTEM_SCALE);
        if (percent == CutoutAppConfig.SYSTEM_SCALE || !isSystemApp(record)) return 1f;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) windowAttrs.get(window);
        if (lp == null || !pkg.equals(lp.packageName) || lp.type == WindowManager.LayoutParams.TYPE_APPLICATION_STARTING) return 1f;
        boolean appWindow = lp.type >= WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW && lp.type <= WindowManager.LayoutParams.LAST_APPLICATION_WINDOW;
        boolean subWindow = lp.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW && lp.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW;
        if ((!appWindow && !subWindow) || windowNeedHwResizer.getBoolean(window)) return 1f;
        Configuration base = displayConfiguration(record);
        if (!cover(base)) return 1f;
        Configuration recordConfig = (Configuration) getConfiguration.invoke(record);
        if (!fullscreen(recordConfig, recordConfig) || !scalableActivity(recordConfig)) return 1f;
        // Size-compat tokens already supply logical bounds. MIUI's fixed-orientation and size-compat
        // layouts also calculate their own frames/matrices; adding a window factor would scale only one side.
        if ((boolean) activityHasSizeCompatBounds.invoke(record) || (boolean) activityInMiuiSizeCompat.invoke(record)
                || (boolean) fixedOrientationLetterbox.invoke(record)) return 1f;
        return CutoutAppConfig.compatScaleFor(percent);
    }

    private synchronized void readPreference() {
        Map<String, ?> values = preferences.getAll();
        hideOuterApps = readHideOuterApps(values);
        CutoutAppConfig.Snapshot snapshot = CutoutAppConfig.snapshot(values);
        int boot = values.get(CutoutAppConfig.SYNC_BOOT) instanceof Integer n ? n : -1;
        long time = values.get(CutoutAppConfig.SYNC_TIME) instanceof Long n ? n : -1;
        if (olderDisplay(boot, time)) {
            // An older remote group cannot undo a display replay. Gallery still belongs to this group.
            policy = policy.withGallery(snapshot.rustGalleryLayout());
        } else {
            displayBoot = boot; displayTime = time;
            publish(snapshot);
        }
    }

    private static Set<String> readHideOuterApps(Map<String, ?> values) {
        if (values == null) return Set.of();
        if (values.containsKey("enabled") && !Boolean.TRUE.equals(values.get("enabled"))) return Set.of();
        Object raw = values.get(HIDE_OUTER_KEY);
        if (!(raw instanceof Set<?> set) || set.isEmpty()) return Set.of();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (Object item : set) {
            if (item instanceof String pkg && HIDE_OUTER_ALLOWED.contains(pkg)) out.add(pkg);
        }
        return Set.copyOf(out);
    }

    synchronized boolean applyDisplay(CutoutAppConfig.Snapshot snapshot, int boot, long time) {
        if (olderDisplay(boot, time)) return snapshot.withGallery(policy.rustGalleryLayout()).equals(policy);
        displayBoot = boot; displayTime = time;
        publish(snapshot.withGallery(policy.rustGalleryLayout()));
        return true;
    }

    private boolean olderDisplay(int boot, long time) {
        return boot < displayBoot || boot == displayBoot && time < displayTime;
    }

    private void publish(CutoutAppConfig.Snapshot snapshot) {
        if (snapshot.equals(policy)) return;
        policy = snapshot;
        configuredSystemPackages.keySet().removeIf(pkg -> !snapshot.selected(pkg) && !snapshot.systemScales().containsKey(pkg));
        reportedPackages.clear();
        reportedConfigurations.clear();
        reportedCompatScales.clear();
        NativeModule.info("AppCutout display settings received; reopen changed apps to refresh their windows");
    }

    private Configuration displayConfiguration(Object container) throws ReflectiveOperationException {
        Object display = getDisplayContent.invoke(container);
        return display == null ? null : (Configuration) getConfiguration.invoke(display);
    }
    private boolean cover(Configuration config) throws ReflectiveOperationException {
        if (config == null) return false;
        Rect bounds = (Rect) getBounds.invoke(windowConfiguration.get(config));
        return CutoutAppConfig.isCoverDisplay(bounds.width(), bounds.height());
    }
    private boolean fullscreen(Configuration config, Configuration parent) throws ReflectiveOperationException {
        int mode = (int) getWindowingMode.invoke(windowConfiguration.get(config));
        if (mode == 0) mode = (int) getWindowingMode.invoke(windowConfiguration.get(parent));
        return mode == 0 || mode == 1;
    }

    private static Bundle fullscreenMetadata(Bundle original) {
        Bundle copy = original == null ? new Bundle() : new Bundle(original);
        copy.putInt(FULL_SCREEN, 0);
        return copy;
    }

    /** The OEM has just resolved this activity. Inherit undefined fields from its task, not the whole display. */
    private static void scaleSystemContent(Configuration resolved, Configuration parent, int percent) {
        int dpi = resolved.densityDpi > 0 ? resolved.densityDpi : parent.densityDpi;
        if (dpi <= 0) return;
        int scaledDpi = CutoutAppConfig.densityFor(dpi, percent);
        if (scaledDpi == dpi) return;
        resolved.screenWidthDp = scaledDp(resolved.screenWidthDp, parent.screenWidthDp, dpi, scaledDpi);
        resolved.screenHeightDp = scaledDp(resolved.screenHeightDp, parent.screenHeightDp, dpi, scaledDpi);
        resolved.smallestScreenWidthDp = scaledDp(resolved.smallestScreenWidthDp, parent.smallestScreenWidthDp, dpi, scaledDpi);
        resolved.densityDpi = scaledDpi;
    }

    private static int scaledDp(int overrideDp, int inheritedDp, int dpi, int scaledDpi) {
        int dp = overrideDp > 0 ? overrideDp : inheritedDp;
        return dp > 0 ? Math.max(1, Math.round(dp * (float) dpi / scaledDpi)) : overrideDp;
    }

    private void fullAppBounds(Configuration config, String pkg, Configuration base, int percent) throws ReflectiveOperationException {
        Object wc = windowConfiguration.get(config);
        Rect bounds = (Rect) getBounds.invoke(wc);
        if (bounds.isEmpty()) bounds = (Rect) getBounds.invoke(windowConfiguration.get(base));
        if (!bounds.isEmpty()) setAppBounds.invoke(wc, new Rect(bounds));
        // Always derive from the target display, never from a previously scaled activity/process override.
        int originalDpi = base.densityDpi;
        if (originalDpi <= 0) return;
        config.densityDpi = CutoutAppConfig.densityFor(originalDpi, percent);
        if (!bounds.isEmpty()) {
            config.screenWidthDp = CutoutAppConfig.dpFor(bounds.width(), config.densityDpi);
            config.screenHeightDp = CutoutAppConfig.dpFor(bounds.height(), config.densityDpi);
            config.smallestScreenWidthDp = Math.min(config.screenWidthDp, config.screenHeightDp);
        }
        if (reportedConfigurations.add(pkg)) NativeModule.info("AppCutout density package=" + pkg + " scale=" + percent
                + "% dpi=" + originalDpi + "->" + config.densityDpi + " dp=" + config.screenWidthDp + "x" + config.screenHeightDp);
    }

    private void hook(Executable executable, XposedInterface.Hooker hooker) {
        module.hook(executable).setPriority(10000).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(hooker);
    }

    private static Method method(Class<?> type, String name, Class<?>... params) throws ReflectiveOperationException {
        Method method = type.getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    private static Method optionalMethod(Class<?> type, String name, Class<?>... params) {
        try { return method(type, name, params); }
        catch (ReflectiveOperationException ignored) { return null; }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
