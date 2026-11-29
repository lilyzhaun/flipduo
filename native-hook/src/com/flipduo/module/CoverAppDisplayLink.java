package com.flipduo.module;

import android.content.Intent;
import android.net.Uri;

/** Opens the editor only. No settings, component names or nested intents are accepted from the caller. */
public final class CoverAppDisplayLink {
    private static final String APP = "com.flipduo.module";
    private static final String ACTION = APP + ".SHOW_APP_DISPLAY";

    private CoverAppDisplayLink() {}

    static boolean editable(String pkg) {
        return !APP.equals(pkg) && !NavigationLongPress.appPackage(pkg).isEmpty();
    }

    static Intent open(String pkg) {
        if (!editable(pkg)) throw new IllegalArgumentException("Invalid display settings target");
        return new Intent(ACTION, Uri.fromParts("package", pkg, null)).setClassName(APP, APP + ".CoverAppDisplayActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    public static String target(Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return null;
        Uri uri = intent.getData();
        if (uri == null || !uri.isOpaque() || !"package".equals(uri.getScheme()) || uri.getFragment() != null) return null;
        String pkg = uri.getSchemeSpecificPart();
        return editable(pkg) ? pkg : null;
    }
}
