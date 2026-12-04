// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.animation.ValueAnimator;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Set;
import java.util.WeakHashMap;

/** Size only native QS detail panels, using the current display's camera-safe column. */
final class CoverControlCenterDetail {
    private static final Set<ClassLoader> installed = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<ClassLoader> slidersInstalled = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<ViewGroup, State> panels = new WeakHashMap<>();
    private record StatusTop(int rotation, int height) { }
    private static final HashMap<Integer, StatusTop> compressedStatusTops = new HashMap<>();

    static void setCompressedStatusTop(int displayId, int rotation, int height) {
        if (height < 0) clearCompressedStatusTop(displayId);
        else compressedStatusTops.put(displayId, new StatusTop(rotation, height));
    }

    static void clearCompressedStatusTop(int displayId) { compressedStatusTops.remove(displayId); }

    static void install(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        if (installed.contains(loader)) return;
        Class<?> controller = loader.loadClass("miui.systemui.controlcenter.panel.secondary.detail.DetailPanelController");
        Class<?> delegate = loader.loadClass("miui.systemui.controlcenter.panel.secondary.detail.DetailPanelDelegate");
        Class<?> params = loader.loadClass("miui.systemui.controlcenter.panel.secondary.DetailPanelParams");
        Method getContainer = controller.getMethod("getContainer");
        Class<?> maxHeight = loader.loadClass("miui.systemui.controlcenter.widget.MaxHeightLinearLayout");
        Method getMax = maxHeight.getMethod("getMaxHeight");
        Method setMax = maxHeight.getMethod("setMaxHeight", int.class);
        Field binding = delegate.getDeclaredField("binding"); binding.setAccessible(true);
        Field detailContainer = binding.getType().getField("detailContainer");
        Field[] fields = anchorFields(loader);
        Method create = controller.getDeclaredMethod("onCreate");
        Method show = delegate.getDeclaredMethod("prepareShow", params);
        Method config = controller.getDeclaredMethod("onConfigurationChanged", int.class);
        module.hook(create).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            ViewGroup panel = (ViewGroup) getContainer.invoke(chain.getThisObject());
            register(panel, fields, getMax, setMax, null);
            return result;
        });
        module.hook(show).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            ViewGroup panel = (ViewGroup) detailContainer.get(binding.get(chain.getThisObject()));
            State state = panels.get(panel);
            if (state != null) state.restore(panel);
            Object result = chain.proceed();
            register(panel, fields, getMax, setMax, null); refresh(panel);
            return result; // Before the native animator prepares its destination measurements.
        });
        module.hook(config).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            ViewGroup panel = (ViewGroup) getContainer.invoke(chain.getThisObject());
            State state = panels.get(panel);
            if (state != null) state.restore(panel);
            Object result = chain.proceed(); refresh(panel); return result;
        });
        installed.add(loader);
        NativeModule.info("Cover QS detail: camera-safe layout and compact native content installed");
    }

    static void installSliders(NativeModule module, ClassLoader loader) throws ReflectiveOperationException {
        if (slidersInstalled.contains(loader)) return;
        String prefix = "miui.systemui.controlcenter.panel.secondary.";
        Class<?> base = loader.loadClass(prefix + "SecondaryPanelControllerBase");
        Class<?> brightness = loader.loadClass(prefix + "brightness.BrightnessPanelController");
        Class<?> params = loader.loadClass(prefix + "SecondaryParams");
        Class<?> animator = loader.loadClass(prefix + "SecondaryPanelAnimatorBase");
        Class<?> secondaryPanel = loader.loadClass("miui.systemui.controlcenter.panel.SecondaryPanelRouter$SecondaryPanel");
        Method container = base.getMethod("getSecondaryPanelContainer");
        Method prepare = base.getDeclaredMethod("prepareShow", params);
        Method prepareExpand = animator.getDeclaredMethod("prepareExpand", params);
        Method config = base.getDeclaredMethod("onConfigurationChanged", int.class);
        Method hidden = base.getDeclaredMethod("onHidden", secondaryPanel);
        Method cancelled = base.getDeclaredMethod("cancelPrepare");
        Field animatorBase = base.getDeclaredField("animatorBase");
        animatorBase.setAccessible(true);
        Field[] fields = anchorFields(loader);
        Class<?> dimen = loader.loadClass("miui.systemui.controlcenter.R$dimen");
        int width = dimen.getField("control_center_secondary_panel_content_width").getInt(null);
        int height = dimen.getField("control_center_brightness_volume_panel_content_height_vertical").getInt(null);
        VolumeContract volume = VolumeContract.install(module, loader);
        var brightnessSize = new SliderSize(width, height, null);
        var volumeSize = new SliderSize(width, height, volume);
        ThreadLocal<SliderOpening> opening = new ThreadLocal<>();
        module.hook(prepare).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object controller = chain.getThisObject();
            boolean isBrightness = brightness.isInstance(controller);
            if (!isBrightness && (volume == null || !volume.controller.isInstance(controller))) return chain.proceed();
            ViewGroup panel = (ViewGroup) container.invoke(controller);
            if (panel == null) return chain.proceed();
            State state = panels.get(panel);
            if (state != null) {
                state.unbindVolume();
                state.volumeStockRoute = false;
                state.restore(panel);
            }
            SliderSize size = isBrightness ? brightnessSize : volumeSize;
            SliderOpening previous = opening.get();
            opening.set(new SliderOpening(animatorBase.get(controller), panel, size));
            try {
                Object result = chain.proceed();
                if (Boolean.TRUE.equals(result)) {
                    if (!panels.containsKey(panel)) register(panel, fields, null, null, size);
                    if (!isBrightness) {
                        State prepared = panels.get(panel);
                        if (NativeModule.config().coverNotificationLongPress && CoverPanelInsets.coverUnlocked(panel))
                            volume.prepare(controller, opening.get().animator, prepared);
                        else prepared.useStockVolume();
                    }
                }
                return result;
            } finally {
                if (previous == null) opening.remove(); else opening.set(previous);
            }
        });
        module.hook(prepareExpand).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            SliderOpening active = opening.get();
            if (active != null && active.animator == chain.getThisObject()) {
                // Both native delegates have already sized their controls. The router lays
                // out the destination before the animator reads positions for expand().
                if (panels.containsKey(active.panel)) refresh(active.panel);
                else register(active.panel, fields, null, null, active.size);
            }
            return chain.proceed();
        });
        for (Method method : new Method[]{config, hidden, cancelled}) {
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object controller = chain.getThisObject();
                if (!brightness.isInstance(controller) && (volume == null || !volume.controller.isInstance(controller)))
                    return chain.proceed();
                ViewGroup panel = (ViewGroup) container.invoke(controller);
                State state = method == config ? panels.get(panel) : panels.remove(panel);
                if (state == null) return chain.proceed();
                if (method == config) state.restore(panel);
                Object result = chain.proceed();
                if (method == config) state.onGlobalLayout(); else state.unregister(panel);
                return result;
            });
        }
        slidersInstalled.add(loader);
        NativeModule.info("Cover slider details: camera-safe native layout installed");
    }

    private static Field[] anchorFields(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> lp = loader.loadClass("androidx.constraintlayout.widget.ConstraintLayout$LayoutParams");
        String[] anchors = {"leftToLeft", "rightToRight", "topToTop", "bottomToBottom",
                "leftToRight", "rightToLeft", "topToBottom", "bottomToTop",
                "startToStart", "startToEnd", "endToStart", "endToEnd"};
        Field[] fields = new Field[anchors.length];
        for (int i = 0; i < anchors.length; i++) fields[i] = lp.getField(anchors[i]);
        return fields;
    }

    private record SliderSize(int width, int height, VolumeContract volume) { }
    private record SliderOpening(Object animator, ViewGroup panel, SliderSize size) { }

    private record VolumeContract(Class<?> controller, VolumeMotion transition, CoverVolumeBackdrop background,
                                  CoverVolumeCard.Ids ids) {
        static VolumeContract install(NativeModule module, ClassLoader loader) {
            try {
                String prefix = "miui.systemui.controlcenter.panel.secondary.volume.";
                Class<?> controller = loader.loadClass(prefix + "VolumePanelController");
                Class<?> animator = loader.loadClass(prefix + "VolumePanelAnimator");
                Class<?> motion = loader.loadClass("com.android.systemui.miui.volume.MiuiVolumeDialogMotion");
                Class<?> ids = loader.loadClass("com.android.systemui.miui.volume.R$id");
                CoverVolumeBackdrop background = null;
                try { background = new CoverVolumeBackdrop(module, loader, controller.getSuperclass()); }
                catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    NativeModule.warning("Cover volume background contract unavailable", error);
                }
                var views = new CoverVolumeCard.Ids(ids.getField("volume_dialog").getInt(null), ids.getField("blur_frame").getInt(null),
                        ids.getField("volume_dialog_columns").getInt(null), ids.getField("miui_ringer_state_layout").getInt(null));
                var contract = new VolumeContract(controller, new VolumeMotion(module, animator), background, views);
                Field dialog = field(motion, "mVolumeView");
                Method[] updates = {motion.getDeclaredMethod("updateStateToExpand", boolean.class),
                        motion.getDeclaredMethod("updateStates", boolean.class), motion.getDeclaredMethod("updateVolumePanelSize")};
                for (Method update : updates) {
                    module.hook(update).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                        View body = (View) dialog.get(chain.getThisObject());
                        State state = getVolumeState(body);
                        if (state == null || state.updatingVolume) return chain.proceed();
                        state.updatingVolume = true;
                        try {
                            // Let the native setter read and write its own layout parameters.
                            state.volumeCard.restoreNativePlacement();
                            return chain.proceed();
                        } finally {
                            state.updatingVolume = false;
                            state.onGlobalLayout();
                        }
                    });
                }
                installDialogDismiss(module, loader);
                return contract;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                NativeModule.warning("Cover volume detail contract unavailable; keeping native volume layout", error);
                return null;
            }
        }

        private static void installDialogDismiss(NativeModule module, ClassLoader loader) {
            try {
                Class<?> type = loader.loadClass("com.android.systemui.miui.volume.VolumePanelViewController");
                Class<?> events = loader.loadClass("com.android.systemui.volume.Events");
                int floatingDismiss = events.getField("DISMISS_REASON_VOLUME_CONTROLLER").getInt(null);
                Method content = type.getMethod("getVolumeContent");
                Method dismiss = type.getDeclaredMethod("dismissH", int.class);
                Method update = type.getDeclaredMethod("updateExpandedH", boolean.class, boolean.class, boolean.class);
                Field floating = field(type, "mNeedShowDialog"), showing = field(type, "mShowing");
                for (Method method : new Method[]{dismiss, update}) {
                    module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                        Object owner = chain.getThisObject();
                        // Both controllers receive the floating dialog's dismiss broadcast. A late
                        // dismiss completion dispatches updateExpandedH(false, true, false), even
                        // if the same embedded controller has already been shown for a new route.
                        boolean dialogClose = method == dismiss ? (int) chain.getArg(0) == floatingDismiss
                                : !(boolean) chain.getArg(0) && (boolean) chain.getArg(1) && !(boolean) chain.getArg(2);
                        if (dialogClose && !floating.getBoolean(owner) && (method == dismiss || showing.getBoolean(owner))) {
                            View body = (View) content.invoke(owner);
                            State state = getVolumeState(body);
                            if (state != null && state.volumeAnimator != null && body.isShown()
                                    && NativeModule.config().coverNotificationLongPress && CoverPanelInsets.coverUnlocked(body)) {
                                NativeModule.info(method == dismiss ? "Cover volume detail kept open on floating dialog dismissal"
                                        : "Cover volume detail ignored previous dismissal completion");
                                return null;
                            }
                        }
                        return chain.proceed();
                    });
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                NativeModule.warning("Cover volume dialog dismissal contract unavailable", error);
            }
        }

        void prepare(Object owner, Object animator, State state) throws ReflectiveOperationException {
            state.pendingVolumeController = new WeakReference<>(owner);
            state.volumeSource = new WeakReference<>(transition.sourceView(animator));
            state.volumeAnimator = new WeakReference<>(animator);
            transition.active.put(animator, new WeakReference<>(state));
            // A previously GONE secondary parent may still be zero-sized here. Its global
            // layout precedes startShow/expand; keep the route pending until that first frame.
            state.onGlobalLayout();
        }

        void bindMeasured(State state) throws ReflectiveOperationException {
            Object owner = state.pendingVolumeController.get();
            state.pendingVolumeController = null;
            if (owner == null || !state.volumeCard.captureSource(state.panel.get(), state.volumeSource.get())) {
                NativeModule.info("Cover volume detail: no measured source, keeping the native layout");
                state.useStockVolume();
                return;
            }
            if (background != null) {
                try { state.volumeBackdrop = background.bind(owner); }
                catch (ReflectiveOperationException error) { NativeModule.warning("Cannot bind cover volume background", error); }
            }
            NativeModule.info("Cover volume detail: native per-column morph bound to the measured cover layout");
        }

        private static Field field(Class<?> type, String name) throws NoSuchFieldException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static State getVolumeState(View body) {
            for (View view = body; view != null; view = view.getParent() instanceof View parent ? parent : null) {
                State state = panels.get(view);
                if (state != null && state.volumeCard != null && state.volumeCard.containsDialog(body)) return state;
            }
            return null;
        }
    }

    /** Keep the ROM's per-column animator, including its glass/blend tracks, footer and touch handoff. */
    private static final class VolumeMotion {
        final WeakHashMap<Object, WeakReference<State>> active = new WeakHashMap<>();
        final Field source, size, color, sliderScale, columnSizes, animator;
        final Method sourceContent, expanding, collapsing, expanded, complete, cancel, updateHeader;

        VolumeMotion(NativeModule module, Class<?> type) throws ReflectiveOperationException {
            source = VolumeContract.field(type, "fromView");
            size = VolumeContract.field(type, "size");
            color = VolumeContract.field(type, "color");
            sliderScale = VolumeContract.field(type, "scaleSlider");
            columnSizes = VolumeContract.field(type, "volumesSizeX");
            animator = VolumeContract.field(type, "anim");
            sourceContent = source.getType().getMethod("getContent");
            expanding = type.getMethod("isExpanding");
            collapsing = type.getMethod("isCollapsing");
            expanded = type.getMethod("isExpanded");
            complete = type.getDeclaredMethod("onAnimComplete");
            cancel = animator.getType().getMethod("cancel");
            updateHeader = type.getMethod("doUpdateClipHeaderCheck", float.class);
            Method expand = type.getDeclaredMethod("expand"), collapse = type.getDeclaredMethod("collapse", boolean.class);
            Method calculate = type.getDeclaredMethod("calculateViewValues"), frame = type.getDeclaredMethod("frameCallback");
            module.hook(calculate).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                State state = get(chain.getThisObject());
                if (state == null || state.volumeCard == null) return chain.proceed();
                CoverVolumeCard card = state.volumeCard;
                // The ROM measures column origins with getLocationOnScreen, but the other
                // destinations without transforms. Collect them in one space before drawing.
                card.nativeCoordinates();
                try { return chain.proceed(); }
                finally { card.render(state.volumeSize, state.volumeVisible); }
            });
            for (Method entrance : new Method[]{expand, collapse}) {
                module.hook(entrance).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object owner = chain.getThisObject();
                    State state = get(owner);
                    if (state != null && state.pendingVolumeController != null) {
                        state.onGlobalLayout();
                        // The last safe decision point. Never install a new coordinate system
                        // in the middle of an already-running stock morph.
                        if (state.pendingVolumeController != null) {
                            NativeModule.info("Cover volume detail: destination unavailable at first frame, keeping the native layout");
                            state.useStockVolume();
                        }
                    }
                    if (state == null || state.volumeCard == null) return chain.proceed();
                    state.stopVolumeDeadline();
                    Object result = chain.proceed();
                    if (get(owner) == state && isMoving(owner)) {
                        if (ValueAnimator.areAnimatorsEnabled()) scheduleEnd(owner, state);
                        else settle(owner, state);
                    }
                    return result;
                });
            }
            module.hook(frame).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                Object owner = chain.getThisObject();
                State state = get(owner);
                if (state != null) {
                    if (isMoving(owner)) {
                        state.lastVolumeFrame = SystemClock.uptimeMillis();
                        state.renderVolume(size.getFloat(owner), color.getFloat(owner), true);
                    } else {
                        float end = (boolean) expanded.invoke(owner) ? 1f : 0f;
                        state.renderVolume(end, end, end == 1f);
                    }
                }
                return result;
            });
            module.hook(complete).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object owner = chain.getThisObject();
                State state = get(owner);
                if (state != null) state.stopVolumeDeadline();
                // The host performs its final frame before discarding its measured values.
                return chain.proceed();
            });
        }

        State get(Object owner) {
            WeakReference<State> reference = active.get(owner);
            return reference == null ? null : reference.get();
        }

        View sourceView(Object owner) throws ReflectiveOperationException {
            Object trigger = source.get(owner);
            return trigger == null ? null : (View) sourceContent.invoke(trigger);
        }

        private boolean isMoving(Object owner) throws ReflectiveOperationException {
            return (boolean) expanding.invoke(owner) || (boolean) collapsing.invoke(owner);
        }

        private void settle(Object owner, State state) throws ReflectiveOperationException {
            // Stop the driver before writing the terminal pose, including every column's spring.
            // Cancellation can synchronously finish or reverse a transition in the native router.
            boolean opening = (boolean) expanding.invoke(owner);
            Runnable expected = state.volumeDeadline;
            cancel.invoke(animator.get(owner));
            if (get(owner) != state || state.volumeDeadline != expected || !isMoving(owner)
                    || (boolean) expanding.invoke(owner) != opening) return;
            float end = opening ? 1f : 0f;
            size.setFloat(owner, end);
            color.setFloat(owner, end);
            sliderScale.setFloat(owner, end);
            Float[] columns = (Float[]) columnSizes.get(owner);
            if (columns != null) java.util.Arrays.fill(columns, end);
            updateHeader.invoke(owner, end);
            complete.invoke(owner);
        }

        private void scheduleEnd(Object owner, State state) {
            View panel = state.panel.get();
            if (panel == null || !panel.isAttachedToWindow()) return;
            long idleLimit = Math.max(800L, Math.round(650 * ValueAnimator.getDurationScale()) + 150L);
            state.lastVolumeFrame = SystemClock.uptimeMillis();
            state.volumeDeadline = new Runnable() {
                public void run() {
                    if (get(owner) != state || state.volumeDeadline != this) return;
                    // A healthy per-column spring may outlive the initial deadline. Only finish
                    // a stalled route, never cut a moving spring off at a fixed wall-clock time.
                    long remaining = idleLimit - (SystemClock.uptimeMillis() - state.lastVolumeFrame);
                    if (remaining > 0 && panel.postDelayed(this, remaining)) return;
                    try {
                        if (isMoving(owner)) settle(owner, state);
                    } catch (ReflectiveOperationException error) {
                        NativeModule.warning("Cannot settle cover volume detail transition", error);
                    } finally {
                        if (state.volumeDeadline == this) state.volumeDeadline = null;
                    }
                }
            };
            panel.postDelayed(state.volumeDeadline, idleLimit);
        }
    }

    static void refresh() { for (ViewGroup panel : new java.util.ArrayList<>(panels.keySet())) refresh(panel); }
    private static void refresh(ViewGroup panel) { State state = panels.get(panel); if (state != null) state.onGlobalLayout(); }
    private static void register(ViewGroup panel, Field[] fields, Method getMax, Method setMax, SliderSize slider) {
        if (panels.containsKey(panel)) return;
        State state = new State(panel, fields, getMax, setMax, slider); panels.put(panel, state);
        panel.addOnAttachStateChangeListener(state);
        if (panel.isAttachedToWindow()) state.onViewAttachedToWindow(panel);
    }

    private static final class State implements ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
        final WeakReference<ViewGroup> panel;
        final Field[] anchors;
        final Method getMax, setMax;
        final SliderSize slider;
        final CoverDetailContent content = new CoverDetailContent();
        CoverVolumeCard volumeCard;
        CoverVolumeBackdrop.Scene volumeBackdrop;
        boolean updatingVolume, volumeStockRoute, volumeVisible;
        WeakReference<Object> volumeAnimator, pendingVolumeController;
        WeakReference<View> volumeSource;
        Runnable volumeDeadline;
        long lastVolumeFrame;
        float volumeSize, volumeAlpha;
        int[] original, applied;
        int originalMax, appliedMax;
        ViewTreeObserver observer;

        State(ViewGroup panel, Field[] anchors, Method getMax, Method setMax, SliderSize slider) {
            this.panel = new WeakReference<>(panel); this.anchors = anchors; this.getMax = getMax; this.setMax = setMax;
            this.slider = slider;
        }

        public void onViewAttachedToWindow(View v) {
            if (observer == null) { observer = v.getViewTreeObserver(); observer.addOnGlobalLayoutListener(this); }
            onGlobalLayout();
        }
        public void onViewDetachedFromWindow(View v) {
            if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
            observer = null;
            unbindVolume();
            if (slider != null && slider.volume != null) volumeStockRoute = true;
            try { restore((ViewGroup) v); }
            catch (ReflectiveOperationException error) { NativeModule.warning("Cannot restore QS detail layout", error); }
        }

        void unregister(ViewGroup v) {
            v.removeOnAttachStateChangeListener(this);
            onViewDetachedFromWindow(v);
        }

        void stopVolumeDeadline() {
            ViewGroup v = panel.get();
            if (v != null && volumeDeadline != null) v.removeCallbacks(volumeDeadline);
            volumeDeadline = null;
        }

        void unbindVolume() {
            suspendVolumeBackdrop();
            volumeBackdrop = null;
            pendingVolumeController = null;
            if (volumeAnimator == null) return;
            stopVolumeDeadline();
            slider.volume.transition.active.remove(volumeAnimator.get());
            volumeAnimator = null;
            volumeSource = null;
            volumeVisible = false;
            volumeSize = volumeAlpha = 0;
        }

        void useStockVolume() throws ReflectiveOperationException {
            unbindVolume();
            volumeStockRoute = true;
            ViewGroup v = panel.get();
            if (v != null) restore(v);
        }

        void suspendVolumeBackdrop() {
            if (volumeBackdrop == null) return;
            try { volumeBackdrop.restore(); }
            catch (ReflectiveOperationException error) {
                volumeBackdrop = null;
                NativeModule.warning("Cannot restore cover volume background", error);
            }
        }

        void renderVolume(float size, float alpha, boolean visible) {
            volumeSize = size;
            volumeAlpha = alpha;
            volumeVisible = visible;
            if (volumeCard != null) volumeCard.render(size, visible);
            if (volumeCard != null && volumeBackdrop != null) {
                try { volumeBackdrop.render(alpha); }
                catch (ReflectiveOperationException error) {
                    suspendVolumeBackdrop();
                    volumeBackdrop = null;
                    NativeModule.warning("Cannot adapt cover volume background", error);
                }
            }
        }
        public void onGlobalLayout() {
            ViewGroup v = panel.get(); if (v == null || updatingVolume || volumeStockRoute) return;
            try {
                Rect safe = area(v);
                if (safe == null || (slider != null && (!NativeModule.config().coverNotificationLongPress
                        || !CoverPanelInsets.coverUnlocked(v)))) {
                    restore(v);
                    return;
                }
                View parent = (View) v.getParent();
                if (slider != null && slider.volume != null) {
                    if (volumeCard == null || !volumeCard.isCurrent(v)) {
                        if (volumeCard != null) volumeCard.restore();
                        volumeCard = CoverVolumeCard.find(v, slider.volume.ids);
                    }
                    if (volumeCard != null) {
                        safe.offset(parent.getScrollX() - v.getLeft(), parent.getScrollY() - v.getTop());
                        View trigger = volumeSource == null || pendingVolumeController != null ? null : volumeSource.get();
                        if (volumeCard.fit(v, safe, parent.getWidth(), parent.getHeight(), trigger)) {
                            if (pendingVolumeController != null) slider.volume.bindMeasured(this);
                            renderVolume(volumeSize, volumeAlpha, volumeVisible);
                        } else restore(v);
                    }
                    return; // The native volume animator writes window coordinates into a full-window panel.
                }
                if (!(v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams p)) return;
                int[] current = read(p);
                if (original == null) { original = current.clone(); applied = current.clone(); }
                for (int i = 0; i < current.length; i++) if (current[i] != applied[i]) original[i] = current[i];
                int[] next = original.clone();
                next[0] = safe.width(); next[1] = original[1] > 0 ? Math.min(original[1], safe.height()) : original[1];
                CoverDetailGeometry.SliderLayout fitted = null;
                if (slider != null) {
                    var resources = v.getResources();
                    int stockHeight = original[1] > 0
                             ? original[1] : resources.getDimensionPixelSize(slider.height);
                    int stockWidth = resources.getDimensionPixelSize(slider.width);
                    fitted = CoverDetailGeometry.fitSliderPanel(safe, stockWidth, stockHeight);
                    if (fitted == null) { restore(v); return; }
                    safe = fitted.bounds();
                    next[0] = safe.width(); next[1] = safe.height();
                }
                next[2] = safe.left - parent.getPaddingLeft(); next[3] = safe.top - parent.getPaddingTop();
                next[4] = parent.getWidth() - parent.getPaddingRight() - safe.right;
                next[5] = parent.getHeight() - parent.getPaddingBottom() - safe.bottom;
                next[6] = next[7] = Integer.MIN_VALUE; // Physical anchors; old RTL margins must not override them.
                for (int i = 0; i < anchors.length; i++) next[8 + i] = i < 4 ? 0 : -1;
                write(v, p, current, next); applied = next;
                if (fitted != null) {
                    content.applyBrightnessPanel(v, fitted.scale());
                    return;
                }
                int max = (int) getMax.invoke(v);
                if (max != appliedMax) originalMax = max;
                int limited = originalMax > 0 ? Math.min(originalMax, safe.height()) : safe.height();
                if (max != limited) setMax.invoke(v, limited);
                appliedMax = limited;
                content.apply(v);
            } catch (ReflectiveOperationException error) { NativeModule.warning("Cannot adapt QS detail layout", error); }
        }

        void restore(ViewGroup v) throws ReflectiveOperationException {
            content.restore();
            if (volumeCard != null) {
                volumeCard.restore();
                volumeCard = null;
            }
            suspendVolumeBackdrop();
            if (original == null) return;
            if (v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams p) {
                int[] current = read(p), next = current.clone();
                for (int i = 0; i < current.length; i++) if (current[i] == applied[i]) next[i] = original[i];
                write(v, p, current, next);
            }
            if (getMax != null && (int) getMax.invoke(v) == appliedMax) setMax.invoke(v, originalMax);
            original = applied = null; appliedMax = 0;
        }

        int[] read(ViewGroup.MarginLayoutParams p) throws IllegalAccessException {
            int[] result = new int[8 + anchors.length];
            result[0] = p.width; result[1] = p.height; result[2] = p.leftMargin; result[3] = p.topMargin;
            result[4] = p.rightMargin; result[5] = p.bottomMargin;
            result[6] = p.isMarginRelative() ? p.getMarginStart() : Integer.MIN_VALUE;
            result[7] = p.isMarginRelative() ? p.getMarginEnd() : Integer.MIN_VALUE;
            for (int i = 0; i < anchors.length; i++) result[8 + i] = anchors[i].getInt(p);
            return result;
        }
        void write(ViewGroup v, ViewGroup.MarginLayoutParams p, int[] old, int[] next) throws IllegalAccessException {
            if (java.util.Arrays.equals(old, next)) return;
            p.width = next[0]; p.height = next[1]; p.setMargins(next[2], next[3], next[4], next[5]);
            p.setMarginStart(next[6]); p.setMarginEnd(next[7]);
            for (int i = 0; i < anchors.length; i++) anchors[i].setInt(p, next[8 + i]);
            v.setLayoutParams(p);
        }
    }

    private static Rect area(ViewGroup panel) {
        DockConfig config = NativeModule.config();
        if (!config.enabled || !panel.isAttachedToWindow() || !(panel.getParent() instanceof View root)) return null;
        Display display = panel.getDisplay(); if (display == null) return null;
        DisplayMetrics metrics = new DisplayMetrics(); display.getRealMetrics(metrics);
        if (!CutoutAppConfig.isCoverDisplay(metrics.widthPixels, metrics.heightPixels) || root.getWidth() <= 0 || root.getHeight() <= 0) return null;
        DisplayCutout cutout = display.getCutout();
        int left = 0, top = 0, right = 0, bottom = 0;
        if (cutout != null) {
            left = cutout.getSafeInsetLeft(); top = cutout.getSafeInsetTop();
            right = cutout.getSafeInsetRight(); bottom = cutout.getSafeInsetBottom();
        }
        // The status window has already resolved its hidden height. Do not resize the detail
        // while WindowInsets catches up; other inset types and the cutout still use live geometry.
        StatusTop status = config.hideStatus ? compressedStatusTops.get(display.getDisplayId()) : null;
        boolean stableTop = status != null && status.rotation() == display.getRotation();
        if (stableTop) top = Math.max(top, status.height());
        WindowInsets window = root.getRootWindowInsets();
        if (window != null) {
            int types = WindowInsets.Type.systemBars();
            Insets bars = window.getInsetsIgnoringVisibility(types);
            int barTop = stableTop ? window.getInsetsIgnoringVisibility(types & ~WindowInsets.Type.statusBars()).top : bars.top;
            left = Math.max(left, bars.left); top = Math.max(top, barTop);
            right = Math.max(right, bars.right); bottom = Math.max(bottom, bars.bottom);
        }
        Rect safe = CoverDetailGeometry.area(metrics.widthPixels, metrics.heightPixels, left, top, right, bottom,
                panel.getResources().getDisplayMetrics().density);
        if (safe == null) return null;
        int[] position = new int[2]; root.getLocationOnScreen(position); safe.offset(-position[0], -position[1]);
        return safe.intersect(root.getPaddingLeft(), root.getPaddingTop(), root.getWidth() - root.getPaddingRight(),
                root.getHeight() - root.getPaddingBottom()) ? safe : null;
    }
}
