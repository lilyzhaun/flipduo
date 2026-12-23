// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import android.content.SharedPreferences
import com.flipduo.module.DockConfig
import com.flipduo.module.CameraColors
import com.flipduo.module.CoverBackground
import com.flipduo.module.CoverInputMethodConfig
import com.flipduo.module.CutoutAppConfig
import com.flipduo.module.InnerRecentsConfig
import com.flipduo.module.NavigationLongPress
import com.flipduo.module.HeaderTapAction
import com.flipduo.module.HideOuterApp
import com.flipduo.module.ClockLines
import com.flipduo.module.RecentsStyle
import com.flipduo.module.RustGalleryLayout

/** Existing preference schema, migration defaults and bounds. Shared by local and remote writes. */
internal object ControlsPreferences {
    fun write(p: SharedPreferences, c: Controls, displayBoot: Int = -1, displayTime: Long = -1) {
        val editor = p.edit().putBoolean("enabled", c.enabled).putBoolean("hide_status", c.hideStatus)
            .putBoolean("haptics", c.haptics).putBoolean("animations", c.animations)
            .putBoolean("show_clock", c.showClock).putBoolean("show_trio", c.showTrio)
            .putBoolean("hide_cover_camera", c.hideCoverCamera)
            .putBoolean("notification_fullscreen", c.notificationFullscreen)
            .putBoolean(DockConfig.COVER_NOTIFICATION_LONG_PRESS, c.coverNotificationLongPress)
            .putBoolean(DockConfig.COVER_BIOMETRIC_PROMPT, c.coverBiometricPrompt)
            .putBoolean(com.flipduo.module.BottomGuardRules.KEY, c.hideCoverBottomGuard)
            .putString(CoverInputMethodConfig.KEY, c.coverInputMethod)
            .putInt(CoverInputMethodConfig.USER_KEY, c.coverInputMethodUser)
            .putStringSet(CoverInputMethodConfig.FIT_SERVICES_KEY, c.coverImeFitServices)
            .putString(CoverInputMethodConfig.FIT_KEY, c.coverImeFitServices.firstOrNull().orEmpty())
            .putInt(CoverInputMethodConfig.WIDE_SCALE_KEY, CoverInputMethodConfig.clampScale(c.coverImeWideScale))
            .putInt(CoverInputMethodConfig.SIDE_SCALE_KEY, CoverInputMethodConfig.clampScale(c.coverImeSideScale))
            .putInt(com.flipduo.module.NativeDesktopColumns.KEY, c.desktopColumns)
            .putBoolean(DockConfig.DESKTOP_HIDE_LABELS, c.desktopHideLabels)
            .putBoolean("show_desktop_search", c.showDesktopSearch)
            .putString("tap_trio", c.trioTap.name).putString("tap_clock", c.clockTap.name)
            .putBoolean("desktop_double_tap_lock", c.desktopDoubleTapLock)
            .putString("clock_top_format", c.clockTop).putString("clock_bottom_format", c.clockBottom)
            .putBoolean("hide_fullscreen_buttons", c.hideFullscreenButtons)
            .putBoolean("unrestrict_cover_apps", c.unrestrictCoverApps)
            .putString("recents_style", c.recentsStyle.name)
            .putBoolean("recents_card_long_press", c.recentsCardLongPress)
            .putBoolean("camera_charge_target", c.cameraChargeTarget)
            .putInt("camera_charge_target_percent", com.flipduo.module.ChargeTarget.clamp(c.cameraChargeTargetPercent))
            .putBoolean("visual_focus", c.visualFocus)
            .putBoolean("visual_focus_hide_count", c.visualFocusHideCount)
            .putBoolean("camera_charge_arrival", c.cameraChargeArrival)
            .putInt("offset_y", c.offsetY).putInt("scale", c.scale).putInt("icon_scale", c.iconScale)
            .putInt("status_scale", c.statusScale).putInt("animation_ms", c.animationMs)
            .putInt("trio_stroke", c.trioStroke)
            .putInt("trio_wifi_scale", c.trioWifiScale).putInt("trio_wifi_stroke", c.trioWifiStroke)
            .putInt("trio_network_scale", c.trioNetworkScale).putInt("trio_network_weight", c.trioNetworkWeight)
            .putBoolean("trio_battery_number", c.trioBatteryNumber)
            .putInt("trio_battery_scale", c.trioBatteryScale).putInt("trio_battery_weight", c.trioBatteryWeight)
            .putBoolean("system_corners", c.systemCorners).putString("positions", c.positions)
            .putBoolean("symmetric_corners", c.symmetricCorners)
            .putBoolean(DockConfig.LANDSCAPE_CORNERS, c.landscapeCorners)
            .putInt("status_bar_height", c.statusBarHeight).putBoolean("framed_screenshots", c.framedScreenshots)
            .putStringSet(CutoutAppConfig.KEY, c.fullscreenApps)
            .putStringSet(HideOuterApp.KEY, c.hideOuterApps)
            .putBoolean(RustGalleryLayout.KEY, c.rustGalleryLayout)
            .putStringSet(CutoutAppConfig.TRUE_FULLSCREEN_KEY, c.trueFullscreenApps)
            .putBoolean(CutoutAppConfig.LEGACY_KEY, CutoutAppConfig.LEGACY_TARGET in c.fullscreenApps)
            .putString(CutoutAppConfig.SCALES_KEY, encodeDisplayScales(c.fullscreenScales))
            .putString(CutoutAppConfig.SYSTEM_SCALES_KEY, encodeDisplayScales(c.followSystemScales))
            .putBoolean("event_island", c.eventIsland)
            .putBoolean("island_lock", c.islandLock)
            .putBoolean("landscape_compat", c.landscapeCompat)
            .putBoolean(DockConfig.CONTROL_CENTER_ROTATION_FIX, c.fixControlCenterRotation)
            .putString(CoverBackground.KEY, c.background.key)
            .putBoolean("black_background", c.background == CoverBackground.BLACK)
            .putBoolean("recents_crop", c.recentsCrop)
            .putBoolean("camera_second_ring", c.cameraSecondRing)
            .putBoolean("camera_main_ring", c.cameraMainRing).putBoolean("camera_lower_ring", c.cameraLowerRing)
            .putBoolean("camera_notifications", c.cameraNotifications).putBoolean("camera_breathing", c.cameraBreathing)
            .putBoolean("camera_debug_rings", c.cameraDebugRings)
            .putInt("camera_main_stroke", c.cameraMainStroke).putInt("camera_lower_stroke", c.cameraLowerStroke)
            .putInt("camera_main_x", c.cameraMainX).putInt("camera_main_y", c.cameraMainY)
            .putInt("camera_lower_x", c.cameraLowerX).putInt("camera_lower_y", c.cameraLowerY)
            .putInt("camera_main_radius", c.cameraMainRadius).putInt("camera_lower_radius", c.cameraLowerRadius)
            .putInt("camera_timer_color", c.cameraTimerColor).putInt("camera_progress_color", c.cameraProgressColor)
            .putInt("camera_charge_color", c.cameraChargeColor).putInt("camera_timer_breath_color", c.cameraTimerBreathColor)
            .putInt("camera_notification_color", c.cameraNotificationColor)
            .putString("long_press_back", c.backLongPress.name)
            .putString("long_press_home", c.homeLongPress.name)
            .putString("long_press_recents", c.recentsLongPress.name)
            .putString("long_press_back_app", NavigationLongPress.appPackage(c.backLongPressApp))
            .putString("long_press_home_app", NavigationLongPress.appPackage(c.homeLongPressApp))
            .putString("long_press_recents_app", NavigationLongPress.appPackage(c.recentsLongPressApp))
            .putBoolean(InnerRecentsConfig.KEY, c.innerRecentsCompat)
            .putString("order", c.order).putInt("revision", c.revision)
        if (displayBoot >= 0) editor.putInt(CutoutAppConfig.SYNC_BOOT, displayBoot).putLong(CutoutAppConfig.SYNC_TIME, displayTime)
        check(editor.commit())
    }
    fun read(p: SharedPreferences) = Controls(
        enabled = p.getBoolean("enabled", true),
        hideStatus = p.getBoolean("hide_status", true),
        haptics = p.getBoolean("haptics", true),
        animations = p.getBoolean("animations", true),
        showClock = p.getBoolean("show_clock", true),
        showTrio = p.getBoolean("show_trio", true),
        offsetY = p.getInt("offset_y", 12).coerceIn(0, 14),
        scale = p.getInt("scale", 96).coerceIn(80, 100),
        iconScale = p.getInt("icon_scale", 100).coerceIn(70, 130),
        statusScale = p.getInt("status_scale", 100).coerceIn(80, 120),
        animationMs = p.getInt("animation_ms", 200).coerceIn(120, 280),
        revision = p.getInt("revision", 0),
        order = p.getString("order", null) ?: "BACK,HOME,RECENTS,NOTIFICATIONS,CONTROL_CENTER,MORE",
        systemCorners = if (p.contains("system_corners")) p.getBoolean("system_corners", true) else p.getInt("corner_radius", 32) != 0,
        positions = com.flipduo.module.DockLayout.decode(p.getString("positions", "")).encode(),
        statusBarHeight = p.getInt("status_bar_height", 64).coerceIn(48, 114),
        framedScreenshots = p.getBoolean("framed_screenshots", true),
        fullscreenApps = CutoutAppConfig.read(p),
        fullscreenScales = CutoutAppConfig.readScales(p),
        eventIsland = p.getBoolean("event_island", true),
        innerRecentsCompat = InnerRecentsConfig.read(p),
        symmetricCorners = p.getBoolean("symmetric_corners", false),
        backLongPress = NavigationLongPress.parse(p.getString("long_press_back", null), NavigationLongPress.NONE),
        homeLongPress = NavigationLongPress.parse(p.getString("long_press_home", null), NavigationLongPress.NONE),
        recentsLongPress = NavigationLongPress.parse(p.getString("long_press_recents", null), NavigationLongPress.MINI_WINDOW),
        backLongPressApp = NavigationLongPress.appPackage(p.getString("long_press_back_app", "")),
        homeLongPressApp = NavigationLongPress.appPackage(p.getString("long_press_home_app", "")),
        recentsLongPressApp = NavigationLongPress.appPackage(p.getString("long_press_recents_app", "")),
        cameraSecondRing = p.getBoolean("camera_second_ring", false),
        cameraMainX = p.getInt("camera_main_x", 0).coerceIn(DockConfig.CAMERA_X_MIN, DockConfig.CAMERA_X_MAX),
        cameraMainY = p.getInt("camera_main_y", 0).coerceIn(DockConfig.CAMERA_Y_MIN, DockConfig.CAMERA_Y_MAX),
        cameraLowerX = p.getInt("camera_lower_x", 0).coerceIn(DockConfig.CAMERA_X_MIN, DockConfig.CAMERA_X_MAX),
        cameraLowerY = p.getInt("camera_lower_y", 0).coerceIn(DockConfig.CAMERA_Y_MIN, DockConfig.CAMERA_Y_MAX),
        cameraMainRadius = p.getInt("camera_main_radius", DockConfig.CAMERA_RADIUS_DEFAULT).coerceIn(DockConfig.CAMERA_RADIUS_MIN, DockConfig.CAMERA_RADIUS_MAX),
        cameraLowerRadius = p.getInt("camera_lower_radius", DockConfig.CAMERA_RADIUS_DEFAULT).coerceIn(DockConfig.CAMERA_RADIUS_MIN, DockConfig.CAMERA_RADIUS_MAX),
        cameraDebugRings = p.getBoolean("camera_debug_rings", false),
        cameraMainStroke = p.getInt("camera_main_stroke", DockConfig.CAMERA_STROKE_DEFAULT).coerceIn(DockConfig.CAMERA_STROKE_MIN, DockConfig.CAMERA_STROKE_MAX),
        cameraLowerStroke = p.getInt("camera_lower_stroke", DockConfig.CAMERA_STROKE_DEFAULT).coerceIn(DockConfig.CAMERA_STROKE_MIN, DockConfig.CAMERA_STROKE_MAX),
        cameraMainRing = p.getBoolean("camera_main_ring", true),
        cameraLowerRing = p.getBoolean("camera_lower_ring", true),
        cameraNotifications = p.getBoolean("camera_notifications", true),
        cameraBreathing = p.getBoolean("camera_breathing", true),
        islandLock = p.getBoolean("island_lock", true),
        landscapeCompat = p.getBoolean("landscape_compat", true),
        background = CoverBackground.read(p),
        recentsCrop = p.getBoolean("recents_crop", CoverBackground.read(p) == CoverBackground.BLACK),
        cameraTimerColor = p.getInt("camera_timer_color", CameraColors.TIMER),
        cameraProgressColor = p.getInt("camera_progress_color", CameraColors.PROGRESS),
        cameraChargeColor = p.getInt("camera_charge_color", CameraColors.CHARGE),
        cameraTimerBreathColor = p.getInt("camera_timer_breath_color", CameraColors.TIMER),
        cameraNotificationColor = p.getInt("camera_notification_color", CameraColors.NOTIFICATION),
        trioStroke = p.getInt("trio_stroke", 100).coerceIn(60, 140),
        trioWifiScale = p.getInt("trio_wifi_scale", 100).coerceIn(70, 130),
        trioWifiStroke = p.getInt("trio_wifi_stroke", 100).coerceIn(60, 140),
        trioNetworkScale = p.getInt("trio_network_scale", 100).coerceIn(70, 140),
        trioNetworkWeight = p.getInt("trio_network_weight", 100).coerceIn(70, 130),
        trioBatteryNumber = p.getBoolean("trio_battery_number", true),
        trioBatteryScale = p.getInt("trio_battery_scale", 100).coerceIn(70, 130),
        trioBatteryWeight = p.getInt("trio_battery_weight", 100).coerceIn(70, 130),
        hideCoverCamera = p.getBoolean("hide_cover_camera", false),
        hideFullscreenButtons = p.getBoolean("hide_fullscreen_buttons", false),
        unrestrictCoverApps = p.getBoolean("unrestrict_cover_apps", false),
        recentsStyle = RecentsStyle.read(p.getString("recents_style", null)),
        recentsCardLongPress = p.getBoolean("recents_card_long_press", false),
        cameraChargeTarget = p.getBoolean("camera_charge_target", false),
        cameraChargeTargetPercent = com.flipduo.module.ChargeTarget.clamp(p.getInt("camera_charge_target_percent", com.flipduo.module.ChargeTarget.DEFAULT)),
        visualFocus = p.getBoolean("visual_focus", false),
        visualFocusHideCount = p.getBoolean("visual_focus_hide_count", false),
        cameraChargeArrival = p.getBoolean("camera_charge_arrival", false),
        trueFullscreenApps = CutoutAppConfig.readTrueFullscreen(p),
        notificationFullscreen = p.getBoolean("notification_fullscreen", false),
        hideCoverBottomGuard = p.getBoolean(com.flipduo.module.BottomGuardRules.KEY, false),
        coverInputMethod = p.getString(CoverInputMethodConfig.KEY, "") ?: "",
        coverInputMethodUser = p.getInt(CoverInputMethodConfig.USER_KEY, -1),
        desktopColumns = com.flipduo.module.NativeDesktopColumns.read(p),
        showDesktopSearch = p.getBoolean("show_desktop_search", true),
        trioTap = HeaderTapAction.read(p.getString("tap_trio", null), HeaderTapAction.WIFI),
        clockTap = HeaderTapAction.read(p.getString("tap_clock", null), HeaderTapAction.CLOCK),
        desktopDoubleTapLock = p.getBoolean("desktop_double_tap_lock", false),
        clockTop = ClockLines.read(p.getString("clock_top_format", null), ClockLines.TOP),
        clockBottom = ClockLines.read(p.getString("clock_bottom_format", null), ClockLines.BOTTOM),
        hideOuterApps = HideOuterApp.read(p),
        followSystemScales = CutoutAppConfig.readSystemScales(p),
        rustGalleryLayout = p.getBoolean(RustGalleryLayout.KEY, false),
        fixControlCenterRotation = p.getBoolean(DockConfig.CONTROL_CENTER_ROTATION_FIX, false),
        coverNotificationLongPress = p.getBoolean(DockConfig.COVER_NOTIFICATION_LONG_PRESS, false),
        coverBiometricPrompt = p.getBoolean(DockConfig.COVER_BIOMETRIC_PROMPT, false),
        desktopHideLabels = p.getBoolean(DockConfig.DESKTOP_HIDE_LABELS, false),
        landscapeCorners = p.getBoolean(DockConfig.LANDSCAPE_CORNERS, true),
        coverImeFitServices = CoverInputMethodConfig.readFitServices(p),
        coverImeWideScale = CoverInputMethodConfig.clampScale(p.getInt(CoverInputMethodConfig.WIDE_SCALE_KEY, CoverInputMethodConfig.DEFAULT_WIDE_SCALE)),
        coverImeSideScale = CoverInputMethodConfig.clampScale(p.getInt(CoverInputMethodConfig.SIDE_SCALE_KEY, CoverInputMethodConfig.DEFAULT_SIDE_SCALE)),
    )
}
