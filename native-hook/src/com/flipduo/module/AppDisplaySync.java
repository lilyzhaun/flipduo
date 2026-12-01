package com.flipduo.module;

import android.app.Activity;
import android.app.Application;
import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Process;
import android.os.UserHandle;
import java.util.Set;
import java.util.function.Consumer;

/** Replays only committed display settings to the already-loaded system policy after an APK replacement. */
public final class AppDisplaySync {
    private static final String APP = "com.flipduo.module";
    static final String ACTION = APP + ".SYNC_APP_DISPLAY_V1";
    static final String PERMISSION = APP + ".permission.SYNC_APP_DISPLAY";

    public record Values(Set<String> apps, Set<String> trueFullscreen, String scales, String systemScales) {
        public Values { apps = Set.copyOf(apps); trueFullscreen = Set.copyOf(trueFullscreen); }
    }

    public static void send(Context context, Values value, int boot, long time, Consumer<Boolean> receipt) {
        Intent intent = new Intent(ACTION).setPackage("android").addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
                .putExtra(CutoutAppConfig.KEY, value.apps().toArray(new String[0]))
                .putExtra(CutoutAppConfig.TRUE_FULLSCREEN_KEY, value.trueFullscreen().toArray(new String[0]))
                .putExtra(CutoutAppConfig.SCALES_KEY, value.scales()).putExtra(CutoutAppConfig.SYSTEM_SCALES_KEY, value.systemScales())
                .putExtra(CutoutAppConfig.SYNC_BOOT, boot).putExtra(CutoutAppConfig.SYNC_TIME, time);
        context.sendOrderedBroadcast(intent, android.Manifest.permission.DUMP,
                BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(), new BroadcastReceiver() {
                    @Override public void onReceive(Context c, Intent result) { receipt.accept(getResultCode() == Activity.RESULT_OK); }
                }, null, Activity.RESULT_CANCELED, null, null);
    }

    static void registerAfterStartup(Handler main, AppCutoutHook policy) {
        // Defer until the system main loop runs; never look up a context or perform IPC in a PM/WMS hook.
        main.post(() -> {
            try {
                Application system = (Application) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
                system.registerReceiver(new PolicyReceiver(policy), new IntentFilter(ACTION), PERMISSION, main, Context.RECEIVER_EXPORTED);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                NativeModule.warning("Display settings replay unavailable; using framework preferences", unavailable);
            }
        });
    }

    static class PolicyReceiver extends BroadcastReceiver {
        private final AppCutoutHook policy;
        PolicyReceiver(AppCutoutHook policy) { this.policy = policy; }

        @Override public void onReceive(Context context, Intent intent) {
            int uid = getSentFromUid();
            if (!ACTION.equals(intent.getAction()) || !"android".equals(intent.getPackage())
                    || !APP.equals(getSentFromPackage()) || uid < 0 || !Process.myUserHandle().equals(UserHandle.getUserHandleForUid(uid))) return;
            try {
                if (receive(policy, intent) && isOrderedBroadcast()) setResultCode(Activity.RESULT_OK);
            } catch (RuntimeException invalid) { NativeModule.warning("Invalid display settings delivery", invalid); }
        }
    }

    static boolean receive(AppCutoutHook policy, Intent intent) {
        int boot = intent.getIntExtra(CutoutAppConfig.SYNC_BOOT, -1);
        long time = intent.getLongExtra(CutoutAppConfig.SYNC_TIME, -1);
        String[] apps = intent.getStringArrayExtra(CutoutAppConfig.KEY), full = intent.getStringArrayExtra(CutoutAppConfig.TRUE_FULLSCREEN_KEY);
        String scales = intent.getStringExtra(CutoutAppConfig.SCALES_KEY), systemScales = intent.getStringExtra(CutoutAppConfig.SYSTEM_SCALES_KEY);
        if (boot < 0 || time < 0 || apps == null || full == null || scales == null || systemScales == null) return false;
        return policy.applyDisplay(new CutoutAppConfig.Snapshot(Set.of(apps), CutoutAppConfig.decodeScales(scales),
                Set.of(full), CutoutAppConfig.decodeScales(systemScales, true), false), boot, time);
    }

    private AppDisplaySync() {}
}
