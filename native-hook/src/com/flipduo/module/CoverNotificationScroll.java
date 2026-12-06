// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.view.MotionEvent;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Keep a downward drag in the cover list while it can still scroll toward the top. */
final class CoverNotificationScroll {
    static void install(XposedInterface module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> helper = loader.loadClass("com.android.systemui.ExpandHelper");
        Class<?> stack = loader.loadClass("com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout");
        Field adapter = CoverLandscapeShade.field(helper, "mScrollAdapter");
        Field adapterOwner = CoverLandscapeShade.field(adapter.getType(), "this$0");
        if (adapterOwner.getType() != stack) throw new NoSuchFieldException("Notification stack scroll adapter owner");
        Field watching = CoverLandscapeShade.field(helper, "mWatchingForPull");
        Field expanding = CoverLandscapeShade.field(helper, "mExpanding");
        Field expanded = CoverLandscapeShade.field(stack, "mIsExpanded");
        Method offset = stack.getMethod("getOwnScrollY");
        Method touch = helper.getDeclaredMethod("onTouchEvent", MotionEvent.class);
        module.hook(touch).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            MotionEvent event = (MotionEvent) chain.getArg(0);
            Object receiver = chain.getThisObject();
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1
                    && watching.getBoolean(receiver) && !expanding.getBoolean(receiver)) {
                Object source = adapter.get(receiver);
                View list = source == null ? null : (View) adapterOwner.get(source);
                // OEM onInterceptTouchEvent checks this offset on DOWN, but onTouchEvent
                // re-arms the row pull without that check. Here we disarm only the pending pull.
                if (list != null && expanded.getBoolean(list) && list.isShown()
                        && CoverPanelInsets.coverUnlocked(list) && (int) offset.invoke(list) > 0)
                    watching.setBoolean(receiver, false);
            }
            return chain.proceed();
        });
    }

    private CoverNotificationScroll() { }
}
