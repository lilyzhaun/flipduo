// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.content.SharedPreferences;
import android.view.inputmethod.InputMethodInfo;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Empty delegates to Xiaomi; FOLLOW_INNER tracks the user's currently selected IME at fold time. */
public final class CoverInputMethodConfig {
    public static final String KEY = "cover_input_method", USER_KEY = "cover_input_method_user";
    public static final String FOLLOW_INNER = "@inner", FIT_KEY = "cover_input_method_fit_service";
    public static final String FIT_SERVICES_KEY = "cover_input_method_fit_services";
    public static final String SCALES_KEY = "cover_input_method_service_scales";
    // Read only on upgrade, before the first per-service snapshot exists.
    public static final String WIDE_SCALE_KEY = "cover_input_method_wide_scale";
    public static final String SIDE_SCALE_KEY = "cover_input_method_side_scale";
    public static final int POLICY_VERSION = 149;
    public static final int FOLLOW_VERSION = 192;
    public static final int CURRENT_POLICY_VERSION = 194;
    public static final int MIN_SCALE = 55, MAX_SCALE = 100;
    public static final int DEFAULT_WIDE_SCALE = 72, DEFAULT_SIDE_SCALE = 78;
    public record Scales(int wide, int side) {
        public Scales {
            wide = clampScale(wide);
            side = clampScale(side);
        }
    }
    public static final Scales DEFAULT_SCALES = new Scales(DEFAULT_WIDE_SCALE, DEFAULT_SIDE_SCALE);
    final boolean enabled;
    final String id;
    final Set<String> fitServices;
    final int user;
    private final Map<String, Scales> scales;

    private CoverInputMethodConfig(boolean enabled, String id, int user, Set<String> fitServices, Map<String, Scales> scales) {
        this.enabled = enabled; this.id = id; this.user = user;
        this.fitServices = fitServices; this.scales = scales;
    }

    static CoverInputMethodConfig read(SharedPreferences prefs) {
        Set<String> fit = readFitServices(prefs);
        return new CoverInputMethodConfig(prefs.getBoolean("enabled", true),
                prefs.getString(KEY, ""), prefs.getInt(USER_KEY, -1), fit, readScales(prefs, fit));
    }

    public static int clampScale(int value) { return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value)); }

    Scales scalesFor(String service) { return scales.getOrDefault(service, DEFAULT_SCALES); }

    /** Each entry keeps both directions together. A saved pair alone never opts a service in. */
    public static Set<String> encodeScales(Map<String, Scales> scales) {
        Set<String> out = new LinkedHashSet<>();
        scales.forEach((id, pair) -> {
            if (canFit(id)) out.add(id + "=" + pair.wide() + "," + pair.side());
        });
        return out;
    }

    public static Map<String, Scales> readScales(SharedPreferences prefs, Set<String> fit) {
        Set<String> stored = prefs.getStringSet(SCALES_KEY, null);
        Map<String, Scales> out = new LinkedHashMap<>();
        if (stored == null) {
            Scales legacy = new Scales(prefs.getInt(WIDE_SCALE_KEY, DEFAULT_WIDE_SCALE),
                    prefs.getInt(SIDE_SCALE_KEY, DEFAULT_SIDE_SCALE));
            if (!DEFAULT_SCALES.equals(legacy)) for (String id : fit) out.put(id, legacy);
        } else {
            // Even an empty snapshot supersedes legacy values (reset or first enable after upgrade).
            for (String entry : stored) {
                if (entry == null) continue;
                int eq = entry.indexOf('='), comma = entry.indexOf(',', eq + 1);
                if (eq <= 0 || comma <= eq + 1) continue;
                String service = entry.substring(0, eq);
                if (!canFit(service)) continue;
                try {
                    out.put(service, new Scales(Integer.parseInt(entry.substring(eq + 1, comma)),
                            Integer.parseInt(entry.substring(comma + 1))));
                } catch (NumberFormatException ignored) { /* Leave other services intact. */ }
            }
        }
        return out.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(out);
    }

    public static Set<String> readFitServices(SharedPreferences prefs) {
        Set<String> stored = prefs.getStringSet(FIT_SERVICES_KEY, null);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (stored != null) {
            for (String item : stored) if (canFit(item)) out.add(item);
        } else {
            String legacy = prefs.getString(FIT_KEY, "");
            if (canFit(legacy)) out.add(legacy);
        }
        return out.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(out);
    }

    /** Shared by the picker and framework policy. Excludes only malformed IDs and the OEM security keyboard. */
    public static boolean isSelectable(String id) {
        return FOLLOW_INNER.equals(id) || (!servicePackage(id).isEmpty()
                && !id.startsWith("com.miui.securityinputmethod/"));
    }

    public static String servicePackage(String id) {
        int slash = id == null ? -1 : id.indexOf('/');
        return slash <= 0 || slash == id.length() - 1 ? "" : id.substring(0, slash);
    }

    public static boolean canFitPackage(String pkg) {
        return pkg != null && !pkg.isEmpty() && !pkg.equals("android") && !pkg.equals("com.miui.securityinputmethod")
                && !pkg.equals("com.sohu.inputmethod.sogou.xiaomi");
    }

    public static boolean canFit(String id) {
        String pkg = servicePackage(id);
        return !pkg.isEmpty() && isSelectable(id) && canFitPackage(pkg);
    }

    boolean hasFitPackage(int currentUser, String pkg) {
        if (!canFitPackage(pkg) || user < 0 || user != currentUser) return false;
        for (String service : fitServices) if (pkg.equals(servicePackage(service))) return true;
        return false;
    }

    boolean fits(int currentUser, String service) {
        return enabled && user >= 0 && user == currentUser && canFit(service) && fitServices.contains(service)
                && (id == null || id.isEmpty() || FOLLOW_INNER.equals(id) || service.equals(id));
    }

    boolean appliesTo(int currentUser) { return enabled && isSelectable(id) && user >= 0 && user == currentUser; }

    String resolve(int currentUser, List<InputMethodInfo> enabledMethods) {
        return resolve(currentUser, enabledMethods, id);
    }

    String resolve(int currentUser, List<InputMethodInfo> enabledMethods, String desired) {
        if (!appliesTo(currentUser)) return null;
        if (!isSelectable(desired) || FOLLOW_INNER.equals(desired)) return null;
        for (InputMethodInfo method : enabledMethods) if (desired.equals(method.getId())) return desired;
        return null; // Removed/disabled services use the original OEM policy without overwriting the saved choice.
    }
}
