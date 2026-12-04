// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Visual feedback on the glass and glyph. Android View still arbitrates and performs the actions. */
class DockPressView extends View {
    private static final PathInterpolator EASE_OUT = new PathInterpolator(.23f, 1f, .32f, 1f);
    private static final long LIFT_MS = 100, RELEASE_MS = 160;
    private static final float STILL = .6f;
    private final BooleanSupplier animations;
    private final Supplier<MaterialPanel> material;
    private final int slop;
    private MaterialPanel litPanel;
    private ValueAnimator animator;
    private boolean tracking, finishLift, confirmedHold, fading;
    private Paint focusPaint;
    private float x, y, lift, pressTarget;

    DockPressView(Context context, BooleanSupplier animations, Supplier<MaterialPanel> material) {
        super(context);
        this.animations = animations;
        this.material = material;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(false);
    }

    final boolean animateFeedback() { return animations.getAsBoolean() && ValueAnimator.areAnimatorsEnabled(); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_UP -> release(event.getX() >= -slop && event.getX() < getWidth() + slop
                    && event.getY() >= -slop && event.getY() < getHeight() + slop);
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> release(false);
            // View cancels its own click when the finger leaves. The glass stays lifted
            // for this touch stream until UP or CANCEL, including over its sibling glyph.
            case MotionEvent.ACTION_MOVE -> { if (tracking) locate(event); }
        }
        boolean handled = super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_DOWN && handled && isEnabled() && isClickable()) {
            tracking = true;
            finishLift = confirmedHold = false;
            locate(event);
            // Show the first glint on DOWN even when View defers its pressed state or UP arrives
            // before the first vsync. A new contact reuses the live lift of the previous one.
            if (lift == 0f) setLift(.22f);
            setPressTarget(1f);
            drive(1f, LIFT_MS);
        }
        return handled;
    }

    private void locate(MotionEvent event) {
        x = event.getX();
        y = event.getY();
        if (pressTarget > 0f) material.get().retargetPress();
        redrawContact();
    }

    private void release(boolean tap) {
        if (!tracking && !finishLift) return;
        tracking = false;
        // Fast taps finish rising while their action already runs. Cancellations never keep a dwell.
        finishLift = tap && animator != null && lift < (confirmedHold ? 1.38f : .72f);
        confirmedHold = false;
        if (!finishLift) {
            setPressTarget(0f);
            drive(0f, RELEASE_MS);
        }
    }

    final void confirmHold() {
        if (!tracking) return;
        confirmedHold = true;
        setPressTarget(1.27f);
        if (animateFeedback()) setLift(lift + .35f * holdProgress());
        drive(1.44f, LIFT_MS);
    }

    private void drive(float target, long time) {
        stopAnimator();
        fading = target == 0f;
        if (!animateFeedback() || !isAttachedToWindow()) {
            setLift(target == 0 ? 0 : STILL);
            return;
        }
        if (lift == target) return;
        animator = ValueAnimator.ofFloat(lift, target);
        animator.setDuration(time);
        animator.setInterpolator(EASE_OUT);
        animator.addUpdateListener(a -> setLift((float) a.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (a != animator) return;
                animator = null;
                if (finishLift) {
                    finishLift = false;
                    setPressTarget(0f);
                    drive(0f, RELEASE_MS);
                }
            }
        });
        animator.start();
    }

    private void stopAnimator() {
        ValueAnimator previous = animator;
        animator = null;
        if (previous != null) previous.cancel();
    }

    final void resetFeedback() {
        tracking = finishLift = confirmedHold = false;
        stopAnimator();
        if (lift != 0f) setLift(0f);
        setPressTarget(0f);
    }

    final void refreshFeedbackPreference() {
        if (animateFeedback()) return;
        setPressTarget(0f);
        material.get().stopPressIfIdle();
        if (animator == null) return;
        finishLift = false;
        stopAnimator();
        setLift(tracking ? STILL : 0f);
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        // A tool may disable its button immediately after a valid tap. Let that released glint
        // settle, but cancel any contact still down when a button loses permission to handle it.
        if (!isEnabled() && tracking) {
            if (confirmedHold) release(true); else resetFeedback();
        }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible && lift > 0) resetFeedback();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && lift > 0) resetFeedback();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE && lift > 0) resetFeedback();
    }

    @Override protected void onDetachedFromWindow() {
        resetFeedback();
        material.get().unbindButton(this);
        super.onDetachedFromWindow();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        material.get().bindButton(this);
    }

    final float pressTarget() { return pressTarget; }

    private void setPressTarget(float amount) {
        float target = amount > 0f && animateFeedback() && isAttachedToWindow() ? amount : 0f;
        if (pressTarget == target) return;
        pressTarget = target;
        material.get().retargetPress();
    }

    private void setLift(float value) {
        lift = value;
        MaterialPanel panel = value > 0 ? material.get() : null;
        if (litPanel != panel) {
            if (litPanel != null) litPanel.contact(this, false);
            litPanel = panel;
            if (panel != null) panel.contact(this, true);
        }
        redrawContact();
    }

    final void redrawContact() {
        if (litPanel != null) litPanel.invalidate();
        invalidate();
    }

    float holdProgress() { return 0f; }

    final float contactLight() {
        return (lift + .35f * holdProgress()) * getAlpha();
    }

    final float contactSpread() {
        return fading && animator != null ? 1.9f + .88f * animator.getAnimatedFraction()
                : 1.55f + .38f * Math.min(contactLight(), 1f);
    }

    final void mapContact(Matrix transform, float[] point) {
        transformMatrixToGlobal(transform);
        point[0] = x;
        point[1] = y;
    }

    /** Only the drawing moves; View geometry, input region and accessibility bounds stay put. */
    final void drawWithCapsule(Canvas canvas) { material.get().transformGlyph(this, canvas); }

    @Override public void onDrawForeground(Canvas canvas) {
        super.onDrawForeground(canvas);
        if (!isFocused()) return;
        float r = Math.min(getWidth(), getHeight()) / 2f;
        if (r == 0f) return;
        if (focusPaint == null) {
            focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            focusPaint.setColor(0xff0878eb);
            focusPaint.setStyle(Paint.Style.STROKE);
        }
        float inset = r * .077f;
        focusPaint.setStrokeWidth(r * .038f);
        canvas.save(); drawWithCapsule(canvas);
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset, r - inset, r - inset, focusPaint);
        canvas.restore();
    }
}
