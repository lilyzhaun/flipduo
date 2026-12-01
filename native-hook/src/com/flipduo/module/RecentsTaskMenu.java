// SPDX-License-Identifier: AGPL-3.0-only
// Adapted from parallelcc/MixFlipMod, FlipHomeHook.kt, commit 6b02e8cec6497efd2a07b9ba1307fb9c2f979867.
// https://github.com/parallelcc/MixFlipMod — original author: parallelcc.
package com.flipduo.module;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.PopupWindow;

/** Stock action styling and animation, positioned from the rendered card into the popup's own window. */
final class RecentsTaskMenu {
    private final View taskView, stackView, rootView;
    private final FrameLayout content;
    private final PopupWindow popup;
    private final Runnable restore;
    private final boolean animations;
    private final int size, margin, rotation;
    private boolean dismissing, finished;
    private ViewTreeObserver observer;
    private final View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) { }
        @Override public void onViewDetachedFromWindow(View view) { closeImmediately(); }
    };
    private final ViewTreeObserver.OnGlobalLayoutListener layout = this::validate;

    RecentsTaskMenu(View taskView, View stackView, boolean locked, Runnable lock, Runnable details, Runnable displaySettings, Runnable restore) {
        this.taskView = taskView; this.stackView = stackView; rootView = taskView.getRootView(); this.restore = restore;
        animations = NativeModule.config().animations;
        Context context = taskView.getContext();
        size = dp(56); margin = dp(8);
        rotation = rootView.getDisplay().getRotation();
        content = new FrameLayout(context) {
            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                positionItems();
            }
        };
        content.setClickable(true); content.setBackgroundColor(Color.TRANSPARENT);
        content.setOnClickListener(view -> dismiss());
        addItem(locked ? "ic_task_unlock" : "ic_task_lock",
                locked ? android.R.drawable.ic_menu_revert : android.R.drawable.ic_lock_idle_lock,
                locked ? "解锁" : "锁定", lock);
        addItem("ic_task_setting", android.R.drawable.ic_menu_info_details, "应用信息", details);
        if (displaySettings != null) addItem(null, android.R.drawable.ic_menu_crop, "此外屏应用的显示设置", displaySettings);
        popup = new PopupWindow(context);
        popup.setContentView(content);
        popup.setWidth(ViewGroup.LayoutParams.MATCH_PARENT); popup.setHeight(ViewGroup.LayoutParams.MATCH_PARENT);
        popup.setFocusable(false); popup.setOutsideTouchable(true); popup.setElevation(dp(12));
        GradientDrawable background = new GradientDrawable(); background.setColor(Color.TRANSPARENT);
        popup.setBackgroundDrawable(background);
        popup.setOnDismissListener(this::finish);
    }

    private static Rect screenBounds(View view) {
        RectF bounds = new RectF(0, 0, view.getWidth(), view.getHeight());
        Matrix matrix = new Matrix(); view.transformMatrixToGlobal(matrix); matrix.mapRect(bounds);
        Rect result = new Rect(); bounds.round(result); return result;
    }
    private void positionItems() {
        Display display = rootView.getDisplay();
        if (finished || display == null || !content.isAttachedToWindow()) return;
        // Cards have real scale/translation; the popup and the OEM task stack have separate window origins.
        Rect popupFrame = screenBounds(content), area = new Rect(popupFrame);
        if (CoverRotation.landscape(rotation)) {
            Display.Mode panel = display.getMode();
            if (CutoutAppConfig.isCoverDisplay(panel.getPhysicalWidth(), panel.getPhysicalHeight())) {
                if (!area.intersect(RecentsAppAnimation.appViewport(rotation))) { closeImmediately(); return; }
            }
        }
        Rect task = screenBounds(taskView), stack = screenBounds(stackView);
        boolean showAtRight = task.centerX() <= stack.centerX();
        task.offset(-area.left, -area.top);
        var anchor = new RecentsMenuGeometry.Anchor(task.left, task.top, task.right, task.bottom, task.centerY(),
                area.width(), area.height(), size, margin, showAtRight);
        var positions = RecentsMenuGeometry.calculate(anchor);
        int left = area.left - popupFrame.left, top = area.top - popupFrame.top;
        place(content.getChildAt(0), positions[0], left, top);
        place(content.getChildAt(1), positions[1], left, top);
        if (content.getChildCount() == 3) {
            DisplayCutout cutout = display.getCutout();
            var holes = cutout == null ? java.util.Collections.<Rect>emptyList() : cutout.getBoundingRects();
            var third = RecentsMenuGeometry.displayAction(anchor, positions, candidate -> {
                int x = area.left + candidate.x(), y = area.top + candidate.y();
                for (Rect hole : holes) if (hole.intersects(x, y, x + size, y + size)) return false;
                return true;
            });
            View item = content.getChildAt(2);
            item.setVisibility(third != null ? View.VISIBLE : View.INVISIBLE);
            if (third != null) place(item, third, left, top);
        }
    }
    private void place(View item, RecentsMenuGeometry.Position position, int left, int top) {
        int x = left + position.x(), y = top + position.y();
        item.layout(x, y, x + size, y + size);
        item.setPivotX(position.pivotX()); item.setPivotY(position.pivotY());
    }
    private int dp(int value) { return (int) (value * taskView.getResources().getDisplayMetrics().density + .5f); }
    private int drawableId(String name, int fallback) {
        if (name == null) return fallback;
        Context context = taskView.getContext();
        int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
        return id == 0 ? fallback : id;
    }
    private Drawable background(int size) {
        int id = drawableId("recent_menu_bg", 0);
        if (id != 0) return taskView.getContext().getDrawable(id);
        GradientDrawable fallback = new GradientDrawable(); fallback.setShape(GradientDrawable.RECTANGLE);
        fallback.setCornerRadius(size / 2f); fallback.setColor(Color.argb(235, 245, 245, 245)); return fallback;
    }
    private void addItem(String icon, int fallback, String label, Runnable action) {
        ImageView item = new ImageView(taskView.getContext());
        item.setClickable(true); item.setFocusable(true); item.setContentDescription(label);
        int padding = dp(14); item.setPadding(padding, padding, padding, padding);
        item.setBackground(background(size)); item.setImageResource(drawableId(icon, fallback));
        item.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        item.setOnClickListener(view -> { if (!dismissing) { action.run(); dismiss(); } });
        item.setAlpha(0f); item.setScaleX(.6f); item.setScaleY(.6f);
        content.addView(item, new FrameLayout.LayoutParams(size, size));
        item.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(animations ? 180L : 0L).start();
    }
    void show() {
        taskView.addOnAttachStateChangeListener(attachment);
        observer = rootView.getViewTreeObserver(); observer.addOnGlobalLayoutListener(layout);
        try { popup.showAtLocation(rootView, Gravity.TOP | Gravity.START, 0, 0); }
        catch (RuntimeException error) { closeImmediately(); throw error; }
    }
    boolean isShowing() { return popup.isShowing(); }
    private void validate() {
        if (!taskView.isAttachedToWindow() || !taskView.isShown() || !rootView.isShown()
                || rootView.getDisplay() == null || rootView.getDisplay().getRotation() != rotation) closeImmediately();
        else if (content.isLaidOut()) positionItems();
    }
    void dismiss() {
        if (dismissing || finished) return;
        dismissing = true;
        int[] remaining = {content.getChildCount()};
        if (!animations || remaining[0] == 0) { closeImmediately(); return; }
        for (int i = 0; i < content.getChildCount(); i++) {
            View item = content.getChildAt(i); item.animate().cancel();
            item.animate().alpha(0f).scaleX(.6f).scaleY(.6f).setDuration(125L)
                    .withEndAction(() -> { if (--remaining[0] == 0) closeImmediately(); }).start();
        }
    }
    // Finish the old state before opening a replacement or changing the feature preference.
    void closeImmediately() { popup.dismiss(); finish(); }
    private void finish() {
        if (finished) return;
        finished = true;
        taskView.removeOnAttachStateChangeListener(attachment);
        if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(layout);
        for (int i = 0; i < content.getChildCount(); i++) content.getChildAt(i).animate().cancel();
        restore.run();
    }
}
