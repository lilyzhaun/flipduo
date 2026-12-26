// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import com.flipduo.module.AppDisplaySync
import com.flipduo.module.DockConfig
import com.flipduo.module.CameraColors
import com.flipduo.module.CoverBackground
import com.flipduo.module.CoverInputMethodConfig
import com.flipduo.module.CoverInputMethodConfig.Scales
import com.flipduo.module.CutoutAppConfig
import com.flipduo.module.NavigationLongPress
import com.flipduo.module.HeaderTapAction
import com.flipduo.module.ClockLines
import com.flipduo.module.RecentsStyle

/** Immutable setting values and their view/native projections; no storage or framework connection. */
internal data class Controls(
    val enabled: Boolean = true, val hideStatus: Boolean = true, val haptics: Boolean = true,
    val animations: Boolean = true, val showClock: Boolean = true, val showTrio: Boolean = true,
    val offsetY: Int = 12, val scale: Int = 96, val iconScale: Int = 100, val statusScale: Int = 100,
    val animationMs: Int = 200, val revision: Int = 0,
    val order: String = "BACK,HOME,RECENTS,NOTIFICATIONS,CONTROL_CENTER,MORE",
    val systemCorners: Boolean = true,
    val positions: String = com.flipduo.module.DockLayout().encode(),
    val statusBarHeight: Int = 64, val framedScreenshots: Boolean = true,
    val fullscreenApps: Set<String> = emptySet(),
    val fullscreenScales: Map<String, Int> = emptyMap(),
    val eventIsland: Boolean = true,
    val innerRecentsCompat: Boolean = true,
    val symmetricCorners: Boolean = false,
    val backLongPress: NavigationLongPress = NavigationLongPress.NONE,
    val homeLongPress: NavigationLongPress = NavigationLongPress.NONE,
    val recentsLongPress: NavigationLongPress = NavigationLongPress.MINI_WINDOW,
    val backLongPressApp: String = "",
    val homeLongPressApp: String = "",
    val recentsLongPressApp: String = "",
    val cameraSecondRing: Boolean = false,
    val cameraMainX: Int = 0, val cameraMainY: Int = 0,
    val cameraLowerX: Int = 0, val cameraLowerY: Int = 0,
    val cameraMainRadius: Int = DockConfig.CAMERA_RADIUS_DEFAULT,
    val cameraLowerRadius: Int = DockConfig.CAMERA_RADIUS_DEFAULT,
    val cameraDebugRings: Boolean = false,
    val cameraMainStroke: Int = DockConfig.CAMERA_STROKE_DEFAULT,
    val cameraLowerStroke: Int = DockConfig.CAMERA_STROKE_DEFAULT,
    val cameraMainRing: Boolean = true,
    val cameraLowerRing: Boolean = true,
    val cameraNotifications: Boolean = true,
    val cameraBreathing: Boolean = true,
    val islandLock: Boolean = true,
    val landscapeCompat: Boolean = true,
    val background: CoverBackground = CoverBackground.BLACK,
    val recentsCrop: Boolean = true,
    val cameraTimerColor: Int = CameraColors.TIMER,
    val cameraProgressColor: Int = CameraColors.PROGRESS,
    val cameraChargeColor: Int = CameraColors.CHARGE,
    val cameraTimerBreathColor: Int = CameraColors.TIMER,
    val cameraNotificationColor: Int = CameraColors.NOTIFICATION,
    val trioStroke: Int = 100,
    val trioWifiScale: Int = 100, val trioWifiStroke: Int = 100,
    val trioNetworkScale: Int = 100, val trioNetworkWeight: Int = 100,
    val trioBatteryNumber: Boolean = true,
    val trioBatteryScale: Int = 100, val trioBatteryWeight: Int = 100,
    val hideCoverCamera: Boolean = false,
    val hideFullscreenButtons: Boolean = false,
    val unrestrictCoverApps: Boolean = false,
    val recentsStyle: RecentsStyle = RecentsStyle.SYSTEM,
    val recentsCardLongPress: Boolean = false,
    val cameraChargeTarget: Boolean = false,
    val cameraChargeTargetPercent: Int = com.flipduo.module.ChargeTarget.DEFAULT,
    val visualFocus: Boolean = false,
    val visualFocusHideCount: Boolean = false,
    val cameraChargeArrival: Boolean = false,
    val trueFullscreenApps: Set<String> = emptySet(),
    val notificationFullscreen: Boolean = false,
    val hideCoverBottomGuard: Boolean = false,
    val coverInputMethod: String = "",
    val coverInputMethodUser: Int = -1,
    val desktopColumns: Int = 3,
    val showDesktopSearch: Boolean = true,
    val trioTap: HeaderTapAction = HeaderTapAction.WIFI,
    val clockTap: HeaderTapAction = HeaderTapAction.CLOCK,
    val desktopDoubleTapLock: Boolean = false,
    val clockTop: String = ClockLines.TOP, val clockBottom: String = ClockLines.BOTTOM,
    val hideOuterApps: Set<String> = emptySet(),
    val followSystemScales: Map<String, Int> = emptyMap(),
    val rustGalleryLayout: Boolean = false,
    val fixControlCenterRotation: Boolean = false,
    val coverFusionControlCenter: Boolean = false,
    val coverNotificationLongPress: Boolean = false,
    val coverBiometricPrompt: Boolean = false,
    val desktopHideLabels: Boolean = false,
    val landscapeCorners: Boolean = true,
    val coverImeFitServices: Set<String> = emptySet(),
    val coverImeScales: Map<String, Scales> = emptyMap(),
)

// A disabled service retains its custom size, but never grants permission or enables adaptation.
internal fun Controls.withCoverImeChoice(user: Int, id: String): Controls {
    if (id.isNotEmpty() && !CoverInputMethodConfig.isSelectable(id)) return this
    val sameUser = coverInputMethodUser == user
    val fit = if (sameUser) coverImeFitServices else emptySet()
    val scales = if (sameUser) coverImeScales else emptyMap()
    return copy(coverInputMethod = id, coverImeFitServices = fit, coverImeScales = scales,
        coverInputMethodUser = if (id.isEmpty() && fit.isEmpty() && scales.isEmpty()) -1 else user)
}

internal fun Controls.withCoverImeFit(user: Int, id: String, enabled: Boolean): Controls {
    if (!CoverInputMethodConfig.canFit(id)) return this
    val current = if (coverInputMethodUser == user) this else withCoverImeChoice(user, "")
    val fit = if (enabled) current.coverImeFitServices + id else current.coverImeFitServices - id
    return current.copy(coverImeFitServices = fit, coverInputMethodUser =
        if (current.coverInputMethod.isEmpty() && fit.isEmpty() && current.coverImeScales.isEmpty()) -1 else user)
}

internal fun Controls.withCoverImeScales(user: Int, id: String, change: (Scales) -> Scales): Controls {
    if (coverInputMethodUser != user || id !in coverImeFitServices) return this
    val next = change(coverImeScales[id] ?: CoverInputMethodConfig.DEFAULT_SCALES)
    return copy(coverImeScales = if (next == CoverInputMethodConfig.DEFAULT_SCALES) coverImeScales - id
        else coverImeScales + (id to next))
}

internal val Controls.configuredDisplayApps: Set<String> get() = fullscreenApps + followSystemScales.keys

internal fun Controls.withContentScale(pkg: String, percent: Int): Controls {
    val scale = CutoutAppConfig.clampScale(percent)
    return if (pkg in fullscreenApps) copy(fullscreenScales = fullscreenScales + (pkg to scale))
    else copy(followSystemScales = if (scale == CutoutAppConfig.SYSTEM_SCALE) followSystemScales - pkg else followSystemScales + (pkg to scale))
}

internal fun encodeDisplayScales(scales: Map<String, Int>) = scales.toSortedMap().entries.joinToString(";") { "${it.key}=${CutoutAppConfig.clampScale(it.value)}" }
internal fun Controls.displayValues() = AppDisplaySync.Values(fullscreenApps, trueFullscreenApps, encodeDisplayScales(fullscreenScales), encodeDisplayScales(followSystemScales))
internal enum class NavigationKey(val id: String, val title: String) {
    BACK("back", "返回键"), HOME("home", "桌面键"), RECENTS("recents", "最近任务键")
}
internal fun Controls.longPress(key: NavigationKey) = when (key) {
    NavigationKey.BACK -> backLongPress
    NavigationKey.HOME -> homeLongPress
    NavigationKey.RECENTS -> recentsLongPress
}
internal fun Controls.longPressApp(key: NavigationKey) = when (key) {
    NavigationKey.BACK -> backLongPressApp
    NavigationKey.HOME -> homeLongPressApp
    NavigationKey.RECENTS -> recentsLongPressApp
}
internal fun Controls.withLongPress(key: NavigationKey, action: NavigationLongPress) = when (key) {
    NavigationKey.BACK -> copy(backLongPress = action)
    NavigationKey.HOME -> copy(homeLongPress = action)
    NavigationKey.RECENTS -> copy(recentsLongPress = action)
}
internal fun Controls.withLongPressApp(key: NavigationKey, target: String): Controls {
    val pkg = NavigationLongPress.appPackage(target)
    require(pkg.isNotEmpty())
    return when (key) {
        NavigationKey.BACK -> copy(backLongPress = NavigationLongPress.LAUNCH_APP, backLongPressApp = pkg)
        NavigationKey.HOME -> copy(homeLongPress = NavigationLongPress.LAUNCH_APP, homeLongPressApp = pkg)
        NavigationKey.RECENTS -> copy(recentsLongPress = NavigationLongPress.LAUNCH_APP, recentsLongPressApp = pkg)
    }
}
internal fun Controls.nativeConfig() = DockConfig().also {
    it.enabled = enabled; it.hideStatus = hideStatus; it.haptics = haptics; it.animations = animations
    it.showClock = showClock; it.showTrio = showTrio; it.offsetY = offsetY; it.scale = scale
    it.hideCoverCamera = hideCoverCamera
    it.notificationFullscreen = notificationFullscreen
    it.coverNotificationLongPress = coverNotificationLongPress
    it.coverBiometricPrompt = coverBiometricPrompt
    it.hideCoverBottomGuard = hideCoverBottomGuard
    it.coverInputMethod = coverInputMethod; it.coverInputMethodUser = coverInputMethodUser
    it.desktopColumns = desktopColumns
    it.desktopHideLabels = desktopHideLabels
    it.showDesktopSearch = showDesktopSearch; it.trioTap = trioTap; it.clockTap = clockTap
    it.desktopDoubleTapLock = desktopDoubleTapLock; it.clockTop = clockTop; it.clockBottom = clockBottom
    it.hideFullscreenButtons = hideFullscreenButtons; it.unrestrictCoverApps = unrestrictCoverApps
    it.recentsStyle = recentsStyle; it.recentsCardLongPress = recentsCardLongPress
    it.cameraChargeTarget = cameraChargeTarget; it.cameraChargeTargetPercent = cameraChargeTargetPercent
    it.visualFocus = visualFocus; it.visualFocusHideCount = visualFocusHideCount; it.cameraChargeArrival = cameraChargeArrival
    it.iconScale = iconScale; it.statusScale = statusScale; it.animationMs = animationMs
    it.trioStroke = trioStroke
    it.trioWifiScale = trioWifiScale; it.trioWifiStroke = trioWifiStroke
    it.trioNetworkScale = trioNetworkScale; it.trioNetworkWeight = trioNetworkWeight
    it.trioBatteryNumber = trioBatteryNumber
    it.trioBatteryScale = trioBatteryScale; it.trioBatteryWeight = trioBatteryWeight
    it.systemCorners = systemCorners; it.positions = positions; it.revision = revision; it.order = order
    it.statusBarHeight = statusBarHeight; it.framedScreenshots = framedScreenshots
    it.eventIsland = eventIsland
    it.islandLock = islandLock
    it.landscapeCompat = landscapeCompat
    it.fixControlCenterRotation = fixControlCenterRotation
    it.coverFusionControlCenter = coverFusionControlCenter
    it.background = background
    it.recentsCrop = recentsCrop
    it.symmetricCorners = symmetricCorners
    it.landscapeCorners = landscapeCorners
    it.backLongPress = backLongPress; it.homeLongPress = homeLongPress; it.recentsLongPress = recentsLongPress
    it.backLongPressApp = backLongPressApp; it.homeLongPressApp = homeLongPressApp; it.recentsLongPressApp = recentsLongPressApp
    it.cameraSecondRing = cameraSecondRing
    it.cameraMainRing = cameraMainRing; it.cameraLowerRing = cameraLowerRing
    it.cameraNotifications = cameraNotifications; it.cameraBreathing = cameraBreathing
    it.cameraMainX = cameraMainX; it.cameraMainY = cameraMainY; it.cameraMainRadius = cameraMainRadius
    it.cameraLowerX = cameraLowerX; it.cameraLowerY = cameraLowerY; it.cameraLowerRadius = cameraLowerRadius
    it.cameraDebugRings = cameraDebugRings; it.cameraMainStroke = cameraMainStroke; it.cameraLowerStroke = cameraLowerStroke
    it.cameraTimerColor = cameraTimerColor; it.cameraProgressColor = cameraProgressColor
    it.cameraChargeColor = cameraChargeColor; it.cameraTimerBreathColor = cameraTimerBreathColor
    it.cameraNotificationColor = cameraNotificationColor
}
