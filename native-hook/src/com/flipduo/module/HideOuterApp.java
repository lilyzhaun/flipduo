// SPDX-License-Identifier: AGPL-3.0-only
// Original seven-package baseline adapted from parallelcc/MixFlipMod, HideOuterHook.kt and AppConfig.kt,
// commit 6b02e8cec6497efd2a07b9ba1307fb9c2f979867. https://github.com/parallelcc/MixFlipMod
package com.flipduo.module;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Confirmed apps with dedicated flip cover layouts or cover launch entries. Independent of status bar and fullscreen. */
public enum HideOuterApp {
    WEATHER("com.miui.weather2", "天气", false, false),
    SMARTHOME("com.xiaomi.smarthome", "米家", true, false),
    CLOUDMUSIC("com.netease.cloudmusic", "网易云音乐", true, false),
    MUSIC("com.miui.player", "音乐", false, false),
    CALENDAR("com.android.calendar", "日历", false, true),
    CONTACTS("com.android.contacts", "通讯录与拨号", false, true),
    CLOCK("com.android.deskclock", "时钟", false, true),
    MESSAGES("com.android.mms", "短信", false, true),
    RECORDER("com.android.soundrecorder", "录音机", false, true),
    CALCULATOR("com.miui.calculator", "计算器", false, true),
    GALLERY("com.miui.gallery", "相册", false, true),
    WEIBO("com.sina.weibo", "微博", true, false),
    MEITU("com.mt.mtxx.mtxx", "美图秀秀", true, false),
    TENCENT_NEWS("com.tencent.news", "腾讯新闻", true, false);

    public static final String KEY = "hide_outer_apps";
    public static final int SYSTEM_POLICY_VERSION = 224;

    public final String pkg, title;
    /** Redirected by FlipHome PerformLaunchAction.onStartIntercept to Action miui.fliphome.default. */
    public final boolean flipHomeSecondEntry;
    /** Original core stock entry shown even when absent; optional apps are shown only when installed or selected. */
    public final boolean alwaysShow;

    HideOuterApp(String pkg, String title, boolean flipHomeSecondEntry, boolean alwaysShow) {
        this.pkg = pkg;
        this.title = title;
        this.flipHomeSecondEntry = flipHomeSecondEntry;
        this.alwaysShow = alwaysShow;
    }

    public static HideOuterApp find(String pkg) {
        if (pkg == null) return null;
        for (HideOuterApp app : values()) if (app.pkg.equals(pkg)) return app;
        return null;
    }

    public static boolean isSelectable(String pkg) {
        return find(pkg) != null;
    }

    public static boolean isFlipHomeSecondEntry(String pkg) {
        HideOuterApp app = find(pkg);
        return app != null && app.flipHomeSecondEntry;
    }

    public static Set<String> read(SharedPreferences prefs) {
        Set<String> raw = prefs.getStringSet(KEY, Collections.emptySet());
        Set<String> selected = new LinkedHashSet<>();
        for (HideOuterApp app : values()) if (raw.contains(app.pkg)) selected.add(app.pkg);
        return selected;
    }

    static Set<String> read(Map<String, ?> values) {
        if (values == null) return Set.of();
        if (values.containsKey("enabled") && !Boolean.TRUE.equals(values.get("enabled"))) return Set.of();
        Object raw = values.get(KEY);
        if (!(raw instanceof Set<?> set) || set.isEmpty()) return Set.of();
        Set<String> selected = new LinkedHashSet<>();
        for (HideOuterApp app : values()) if (set.contains(app.pkg)) selected.add(app.pkg);
        return Set.copyOf(selected);
    }

    boolean enabled(SharedPreferences prefs) {
        return enabled(prefs, pkg);
    }

    public static boolean enabled(SharedPreferences prefs, String pkg) {
        return find(pkg) != null && prefs.getBoolean("enabled", true)
                && prefs.getStringSet(KEY, Collections.emptySet()).contains(pkg);
    }

    public static boolean hasAppCode(ApplicationInfo app) {
        if (app == null) return false;
        // Native Rust/Flutter builds (OS4 Gallery and OS4 Weather) set hasCode=false and have no DEX.
        if ((app.flags & ApplicationInfo.FLAG_HAS_CODE) != 0) return true;
        if (GALLERY.pkg.equals(app.packageName) || WEATHER.pkg.equals(app.packageName)) return false;
        return app.splitSourceDirs != null && app.splitSourceDirs.length != 0;
    }
}
