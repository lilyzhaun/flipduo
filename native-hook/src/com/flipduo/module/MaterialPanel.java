package com.flipduo.module;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.function.Consumer;

/** A rounded glass tint; reuses the live fill when present, otherwise owns one window blur region. */
final class MaterialPanel extends View {
    private static final int BLUR_RADIUS = 100;
    private static final int DESKTOP_BLUR_RADIUS = 52;
    private static Method viewRoot, createBlur, radius, corner;
    private static boolean unavailable;
    private DockAppearance material;
    private Drawable blurDrawable;
    private boolean wantsBlur, listening, blurEnabled, suppressed, sharedFill, sharedFillVisible;
    private Drawable tintDrawable;
    private final ArrayList<DockPressView> contacts = new ArrayList<>(2);
    private final ArrayList<DockPressView> buttons = new ArrayList<>(3);
    private final DockLiquidContour contour = new DockLiquidContour();
    private final DockPressSpring liftSpring = new DockPressSpring(.24, .38, .5);
    private final DockPressSpring lagSpring = new DockPressSpring(.38, .52, 0);
    private final Runnable pressFrame = this::stepPress;
    private Matrix glyphTransform;
    private Matrix glyphInverse;
    private final float[] glyphCenter = new float[2];
    private float anchorX, anchorY, aimX, aimY;
    private long lastFrame;
    private boolean framePending;
    private Paint contactPaint;
    private Matrix contactTransform;
    private final float[] contactPoint = new float[2];
    private RadialGradient contactGlow;
    private RadialGradient contactShade;
    private boolean translucentTint;
    private boolean desktopGlass;
    private int blurRadius;
    private float blurCorner = -1f;
    private WindowManager windowManager;
    private final Consumer<Boolean> blurListener = enabled -> {
        blurEnabled = enabled;
        updateMaterial();
    };

    MaterialPanel(Context context) {
        super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        setClickable(false); setLongClickable(false); setFocusable(false);
    }
    void contact(DockPressView source, boolean active) {
        if (active) contacts.add(source); else contacts.remove(source);
        invalidate();
    }

    void bindButton(DockPressView button) { buttons.add(button); }
    void unbindButton(DockPressView button) { buttons.remove(button); }

    void placementScale(float x, float y) {
        setScaleX(x); setScaleY(y);
    }

    void retargetPress() {
        float scale = ValueAnimator.getDurationScale();
        if (suppressed || !isAttachedToWindow() || scale == 0f) { resetPress(); return; }
        float target = 0f;
        DockPressView source = null;
        for (int i = 0; i < buttons.size(); i++) {
            DockPressView button = buttons.get(i);
            if (button.pressTarget() > target) {
                target = button.pressTarget();
                source = button;
            }
        }
        long now = SystemClock.uptimeMillis();
        if (source != null) {
            mapContact(source);
            aimX = contactPoint[0];
            aimY = contactPoint[1];
            if (!contour.active() && !framePending) {
                anchorX = aimX;
                anchorY = aimY;
            }
        }
        if (!framePending) lastFrame = now;
        liftSpring.retarget(target, now, scale);
        lagSpring.retarget(target, now, scale);
        if (!framePending) stepPress();
    }

    void stopPressIfIdle() {
        for (int i = 0; i < buttons.size(); i++) if (buttons.get(i).pressTarget() > 0f) return;
        resetPress();
    }

    private void stepPress() {
        framePending = false;
        float scale = ValueAnimator.getDurationScale();
        if (suppressed || !isShown() || scale == 0f) { resetPress(); return; }
        long now = SystemClock.uptimeMillis();
        boolean moving = liftSpring.advance(now, scale) | lagSpring.advance(now, scale);
        float follow = (float) -Math.expm1(-(now - lastFrame) / (45d * scale));
        lastFrame = now;
        anchorX += (aimX - anchorX) * follow;
        anchorY += (aimY - anchorY) * follow;
        updateContour();
        if (moving || contour.active() && Math.abs(aimX - anchorX) + Math.abs(aimY - anchorY) > .3f) {
            framePending = true;
            postOnAnimation(pressFrame);
        }
    }

    private void resetPress() {
        if (framePending) { removeCallbacks(pressFrame); framePending = false; }
        liftSpring.reset();
        lagSpring.reset();
        if (!contour.active()) return;
        contour.clear();
        invalidateContour();
    }

    private void updateContour() {
        boolean wasActive = contour.active();
        contour.flex(getWidth(), getHeight(), anchorX, anchorY, liftSpring.position, lagSpring.position);
        if (contour.active() && getParent() instanceof View dock) {
            float sx = getScaleX(), sy = getScaleY();
            float x = getX() + getPivotX() * (1f - sx);
            float y = getY() + getPivotY() * (1f - sy);
            // The dock ends at the camera-side safe edge even when the host window or
            // shared backdrop continues past it. Leave a pixel for the curved rim.
            contour.fit((1f - x) / sx, (1f - y) / sy,
                    (dock.getWidth() - 1f - x) / sx, (dock.getHeight() - 1f - y) / sy);
        }
        if (wasActive || contour.active()) invalidateContour();
    }

    private void invalidateContour() {
        if (blurDrawable != null) {
            try { positionBlur(); }
            catch (ReflectiveOperationException error) { blurFailed(error); }
        }
        invalidate();
        for (int i = 0; i < buttons.size(); i++) buttons.get(i).invalidate();
    }

    void transformGlyph(View button, Canvas canvas) {
        if (!contour.active()) return;
        if (glyphTransform == null) { glyphTransform = new Matrix(); glyphInverse = new Matrix(); }
        glyphTransform.reset();
        button.transformMatrixToGlobal(glyphTransform);
        transformMatrixToLocal(glyphTransform);
        if (!glyphTransform.invert(glyphInverse)) return;
        float x = button.getWidth() / 2f, y = button.getHeight() / 2f;
        glyphCenter[0] = x; glyphCenter[1] = y;
        glyphTransform.mapPoints(glyphCenter);
        float lift = contour.placeGlyph(glyphCenter);
        glyphInverse.mapPoints(glyphCenter);
        canvas.translate(glyphCenter[0] - x, glyphCenter[1] - y);
        canvas.scale(lift, lift, x, y);
    }

    private void mapContact(DockPressView source) {
        if (contactTransform == null) contactTransform = new Matrix();
        contactTransform.reset();
        source.mapContact(contactTransform, contactPoint);
        transformMatrixToLocal(contactTransform);
        contactTransform.mapPoints(contactPoint);
        // Clamp at the whole capsule, so the deformation and light can cross its seam.
        contactPoint[0] = Math.max(0, Math.min(getWidth(), contactPoint[0]));
        contactPoint[1] = Math.max(0, Math.min(getHeight(), contactPoint[1]));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (suppressed || material == null || contacts.isEmpty()) return;
        float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
        if (r <= 0f) return;
        if (contactGlow == null) {
            contactPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            float[] stops = {0f, .44f, 1f};
            contactGlow = new RadialGradient(0, 0, 1f, new int[]{0xffffffff, 0x70ffffff, 0x00ffffff}, stops, Shader.TileMode.CLAMP);
            contactShade = new RadialGradient(0, 0, 1f, new int[]{0xff263747, 0x60263747, 0x00263747}, stops, Shader.TileMode.CLAMP);
        }
        float lightMaterial = material.immersion * (1f - material.darkness);
        for (int i = 0; i < contacts.size(); i++) {
            DockPressView source = contacts.get(i);
            if (!source.isShown()) continue;
            float light = source.contactLight();
            if (light <= 0f) continue;
            mapContact(source);
            float spread = r * source.contactSpread();
            contactTransform.setScale(spread, spread);
            contactTransform.postTranslate(contactPoint[0], contactPoint[1]);
            contactGlow.setLocalMatrix(contactTransform);
            // The spot and its brighter edge are clipped to the *whole* circle/pill. No extra
            // blur region, per-segment disc, or ripple can cover an adjacent button's glyph.
            float intensity = Math.min(1.45f, light);
            contactPaint.setStyle(Paint.Style.FILL);
            if (lightMaterial > 0f) {
                // The white surface needs a faint refractive-looking trough as well as light.
                contactTransform.postTranslate(0, r * .45f);
                contactShade.setLocalMatrix(contactTransform);
                contactPaint.setShader(contactShade);
                contactPaint.setAlpha(Math.round(38 * lightMaterial * intensity));
                drawContactSurface(canvas, w, h, r, 0f);
            }
            contactPaint.setShader(contactGlow);
            contactPaint.setAlpha(Math.round(intensity * (60 - 29 * lightMaterial)));
            drawContactSurface(canvas, w, h, r, 0f);
            float edge = Math.max(1f, r * .022f);
            contactPaint.setStyle(Paint.Style.STROKE);
            contactPaint.setStrokeWidth(edge * 1.4f);
            contactPaint.setAlpha(Math.round(intensity * (102 - 21 * lightMaterial)));
            drawContactSurface(canvas, w, h, r, edge);
        }
    }
    private void drawContactSurface(Canvas canvas, float w, float h, float r, float inset) {
        if (contour.active()) canvas.drawPath(inset == 0f ? contour.body : contour.rim, contactPaint);
        else canvas.drawRoundRect(inset, inset, w - inset, h - inset, r - inset, r - inset, contactPaint);
    }
    void appearance(DockAppearance appearance, boolean useBlur) {
        boolean desktopChanged = desktopGlass != appearance.desktopGlass;
        if (material == appearance && wantsBlur == useBlur && !desktopChanged && tintDrawable != null) { invalidate(); return; }
        if (material != appearance) tintDrawable = null;
        material = appearance; wantsBlur = useBlur;
        desktopGlass = appearance.desktopGlass;
        if (isAttachedToWindow()) updateListener();
        updateMaterial();
    }
    void sharedFill(boolean active, boolean visible) {
        visible &= active;
        if (sharedFill == active && sharedFillVisible == visible) return;
        sharedFill = active; sharedFillVisible = visible;
        if (isAttachedToWindow()) updateListener();
        updateMaterial();
    }
    void suppress(boolean value) {
        if (suppressed == value) return;
        suppressed = value;
        if (value) resetPress();
        if (isAttachedToWindow()) updateListener();
        updateMaterial();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateListener(); updateMaterial();
    }
    @Override protected void onDetachedFromWindow() {
        resetPress();
        if (listening) windowManager.removeCrossWindowBlurEnabledListener(blurListener);
        listening = false;
        releaseBlur();
        super.onDetachedFromWindow();
    }
    private void updateListener() {
        if (wantsBlur && !sharedFill && !suppressed && !unavailable && !listening) {
            windowManager = getContext().getSystemService(WindowManager.class);
            blurEnabled = windowManager.isCrossWindowBlurEnabled();
            listening = true;
            windowManager.addCrossWindowBlurEnabledListener(getContext().getMainExecutor(), blurListener);
        } else if ((!wantsBlur || sharedFill || suppressed || unavailable) && listening) {
            windowManager.removeCrossWindowBlurEnabledListener(blurListener);
            listening = false;
        }
    }
    private void updateMaterial() {
        // BackgroundBlurDrawable is submitted to the compositor independently of ancestor View.alpha.
        // Remove both layers while the native pager/card owns the slot; layout/theme callbacks must not recreate them.
        if (suppressed) { releaseBlur(); setBackground(null); return; }
        if (material == null) return;
        // The full live backdrop has already been blurred. Sampling it again for every
        // control creates overlapping regions (and clears more of the same window buffer).
        // While the source is pending, keep the existing denser, readable material instead.
        if (sharedFill) {
            releaseBlur(); showTint(sharedFillVisible && isAttachedToWindow()); return;
        }
        if (!wantsBlur || !blurEnabled || unavailable || !isAttachedToWindow()) {
            releaseBlur(); showTint(false); return;
        }
        try {
            if (viewRoot == null) {
                viewRoot = View.class.getDeclaredMethod("getViewRootImpl"); viewRoot.setAccessible(true);
                createBlur = Class.forName("android.view.ViewRootImpl").getMethod("createBackgroundBlurDrawable");
                Class<?> type = Class.forName("com.android.internal.graphics.drawable.BackgroundBlurDrawable");
                radius = type.getMethod("setBlurRadius", int.class);
                corner = type.getMethod("setCornerRadius", float.class);
            }
            if (blurDrawable == null) {
                blurDrawable = (Drawable) createBlur.invoke(viewRoot.invoke(this));
            }
            int desiredRadius = desktopGlass ? DESKTOP_BLUR_RADIUS : BLUR_RADIUS;
            if (blurRadius != desiredRadius) { radius.invoke(blurDrawable, desiredRadius); blurRadius = desiredRadius; }
            Drawable tint = tint(true);
            Drawable background = getBackground();
            if (!(background instanceof LayerDrawable layers) || layers.getNumberOfLayers() != 2
                    || layers.getDrawable(0) != blurDrawable || layers.getDrawable(1) != tint) {
                // Detach before adopting reused children, preserving their invalidation callbacks.
                setBackground(null);
                setBackground(new LayerDrawable(new Drawable[]{blurDrawable, tint}) {
                    @Override public void draw(Canvas canvas) {
                        if (!contour.active()) { super.draw(canvas); return; }
                        // The existing compositor region stays rounded. Clip its window hole to
                        // the moving skin; the shared fill needs no local blur region at all.
                        canvas.save();
                        canvas.clipPath(contour.body);
                        getDrawable(0).draw(canvas);
                        canvas.restore();
                        getDrawable(1).draw(canvas);
                    }
                });
            }
            positionBlur();
            syncBlurVisibility();
        } catch (ReflectiveOperationException error) {
            blurFailed(error);
        }
    }
    private void positionBlur() throws ReflectiveOperationException {
        int outset = desktopGlass ? contour.blurOutset() : 0;
        int x = Math.round(contour.shiftX);
        int y = Math.round(contour.shiftY);
        float r = Math.min(getWidth(), getHeight()) / 2f + outset;
        if (blurCorner != r) { corner.invoke(blurDrawable, r); blurCorner = r; }
        // SurfaceFlinger has a rounded rectangle, not a path. Move the largest uniform
        // expansion that stays inside the flexed skin; Canvas clips its final draw to the skin.
        int left = x - outset, top = y - outset, right = x + getWidth() + outset, bottom = y + getHeight() + outset;
        Rect current = blurDrawable.getBounds();
        if (current.left != left || current.top != top || current.right != right || current.bottom != bottom)
            blurDrawable.setBounds(left, top, right, bottom);
    }

    private void blurFailed(ReflectiveOperationException error) {
        unavailable = true; releaseBlur(); updateListener();
        setBackground(null); showTint(false);
        NativeLog.warning("Compositor group blur unavailable; denser glass tint retained", error);
    }
    private Drawable tint(boolean translucent) {
        if (tintDrawable == null || translucentTint != translucent) {
            tintDrawable = material.surface(translucent, contour); translucentTint = translucent;
        }
        return tintDrawable;
    }
    private void showTint(boolean translucent) {
        Drawable tint = tint(translucent);
        if (getBackground() != tint) setBackground(tint);
    }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);
        updateContour();
        if (blurDrawable != null) updateMaterial();
    }
    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility); syncBlurVisibility();
        if (visibility != VISIBLE) resetPress();
    }
    @Override public void setAlpha(float alpha) {
        super.setAlpha(alpha); syncBlurVisibility();
    }
    private void syncBlurVisibility() {
        if (blurDrawable == null) return;
        // The compositor region has its own alpha; View.alpha alone only fades the tint buffer.
        blurDrawable.setAlpha(Math.round(getAlpha() * 255));
        boolean visible = !sharedFill && !suppressed && isShown() && wantsBlur && blurEnabled && getAlpha() > 0;
        if (blurDrawable.setVisible(visible, false) && visible) {
            // BackgroundBlurDrawable builds an empty path when laid out while hidden (the tools panel).
            android.graphics.Rect bounds = blurDrawable.getBounds();
            blurDrawable.setBounds(bounds.left, bounds.top, bounds.right, bounds.bottom);
        }
    }
    private void releaseBlur() {
        if (blurDrawable != null) blurDrawable.setVisible(false, false);
        blurDrawable = null;
        blurRadius = 0; blurCorner = -1f;
    }
    String describeBlur() {
        return "requested=" + wantsBlur + " enabled=" + blurEnabled + " suppressed=" + suppressed
                + " sharedFill=" + sharedFill + " sharedVisible=" + sharedFillVisible + " drawable=" + blurDrawable;
    }
}
