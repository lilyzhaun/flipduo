// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipduo.module.BuildConfig
import com.flipduo.module.CoverBackground
import com.flipduo.module.NavigationLongPress
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.*
import top.yukonga.miuix.kmp.squircle.squircleSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsPage(store: ControlsStore, c: Controls, appearance: () -> Unit, about: () -> Unit, fullscreenApps: () -> Unit,
    chooseLongPressApp: (NavigationKey) -> Unit, manager: () -> Unit, selectPanel: (SettingsPanel) -> Unit,
    panel: SettingsPanel = SettingsPanel.MENU, back: () -> Unit = {}, scrollState: LazyListState? = null) {
    if (panel == SettingsPanel.INPUT_METHOD) {
        CoverInputMethodPage(store, c, back, scrollState)
        return
    }
    if (panel == SettingsPanel.HIDE_OUTER) {
        HideOuterPage(store, c, back, scrollState)
        return
    }
    // Each category is a real saveable NavEntry, using the same push/pop animation as About.
    PageFrame(panel.title, onBack = if (panel == SettingsPanel.MENU) null else back, scrollState = scrollState,
        itemSpacing = if (panel == SettingsPanel.MENU) 0.dp else 12.dp) {
        when (panel) {
        SettingsPanel.INPUT_METHOD, SettingsPanel.HIDE_OUTER -> Unit // Dedicated pickers above share the category's navigation entry.
        SettingsPanel.MENU -> {
        item("cover-title", "section") { SmallTitle("外屏功能", modifier = Modifier.padding(bottom = 12.dp)) }
        item("fullscreen", "menu-row") {
            ArrowPreference(title = COVER_APP_DISPLAY_TITLE, modifier = menuRowSurface(first = true),
                summary = "按应用设置全屏模式与内容大小 · 已设置 ${c.configuredDisplayApps.size} 个应用", onClick = fullscreenApps)
        }
        for (destination in SettingsPanel.entries) if (destination != SettingsPanel.MENU) {
            item(destination.route, "menu-row") {
                ArrowPreference(title = destination.title, modifier = menuRowSurface(last = destination == SettingsPanel.entries.last()),
                    summary = destination.summary, onClick = { selectPanel(destination) })
            }
        }
        item("manager-title", "section") { SmallTitle("管理应用", modifier = Modifier.padding(vertical = 12.dp)) }
        item("appearance", "menu-row") {
            ArrowPreference(title = "应用外观", modifier = menuRowSurface(first = true), summary = "主题、底栏与应用内交互", onClick = appearance)
        }
        item("manager", "menu-row") {
            ArrowPreference(title = "LSPosed 管理", modifier = menuRowSurface(), summary = "查看模块启用与作用域", onClick = manager)
        }
        item("about", "menu-row") {
            ArrowPreference(title = "关于 FlipDuo", modifier = menuRowSurface(last = true), summary = BuildConfig.VERSION_NAME, onClick = about)
        }
        }
        SettingsPanel.BEHAVIOR -> {
        item { SmallTitle("背景") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val backgrounds = CoverBackground.entries
            OverlayDropdownPreference(title = "外屏背景", items = backgrounds.map { it.title }, selectedIndex = backgrounds.indexOf(c.background),
                onSelectedIndexChange = { index -> store.update { old -> old.copy(background = backgrounds[index]) } })
            Text(when (c.background) {
                CoverBackground.BLACK -> "使用纯黑侧区，不改变导航、圆环和通知。最近任务由下方开关独立控制。"
                CoverBackground.SYSTEM -> "保留系统原本的背景，不改变导航、圆环和通知。"
                CoverBackground.BLUR_FILL -> "试验：侧区与应用圆角外侧使用同一实时模糊背景，小组件展开时仍保留。无可用来源或系统报告模糊不可用时暂停填充，恢复后重新就绪。首次需加载新版系统界面与外屏桌面。"
             }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = uiColors().secondary, fontSize = 12.sp, lineHeight = 18.sp)
        } }
        item { SmallTitle("最近任务") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "裁切最近任务", checked = c.recentsCrop,
                summary = "开启后仅应用区参与任务动画，圆角仍由“布局 → 应用侧圆角”控制。关闭使用系统完整画面，不额外设置任务圆角。",
                onCheckedChange = { store.update { old -> old.copy(recentsCrop = it) } })
            val recentsStyles = com.flipduo.module.RecentsStyle.entries
            OverlayDropdownPreference(title = "最近任务样式", items = recentsStyles.map { it.title },
                selectedIndex = recentsStyles.indexOf(c.recentsStyle),
                onSelectedIndexChange = { index -> store.update { it.copy(recentsStyle = recentsStyles[index]) } })
            SwitchPreference(title = "最近任务卡片长按功能", checked = c.recentsCardLongPress,
                summary = "纵向可锁定任务、查看应用信息或调整该应用的外屏显示；横向仍直接打开应用信息。",
                onCheckedChange = { value -> store.update { it.copy(recentsCardLongPress = value) } })
            Text("更改后退出并重新进入最近任务生效；跟随系统会恢复原生样式，不修改系统默认设置。", modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                color = uiColors().secondary, fontSize = 12.sp, lineHeight = 18.sp)
        } }
        item { SmallTitle("控制区") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "纵向事件岛", summary = "外侧导航三键，内侧显示活动与通知；点击展开原生操作", checked = c.eventIsland,
                onCheckedChange = { store.update { old -> old.copy(eventIsland = it) } })
            SwitchPreference(title = "空闲锁屏按钮", summary = "事件岛下方显示一键锁屏；有活动或面板接管时自动隐藏。不影响经典布局的锁屏工具。",
                checked = c.islandLock, onCheckedChange = { store.update { old -> old.copy(islandLock = it) } })
            SwitchPreference(title = "外屏横屏适配", summary = "横屏时重排导航与事件岛，圆环仍贴合镜头；关闭后横屏使用系统原布局。不强制旋转应用或改变视频比例。",
                  checked = c.landscapeCompat, onCheckedChange = { store.update { old -> old.copy(landscapeCompat = it) } })
            SwitchPreference(title = "修正外屏控制中心旋转偏移", checked = c.fixControlCenterRotation,
                summary = "横屏转回竖屏后，如果控制中心卡片偏到镜头下方或被裁切，可开启此项。无需开启横屏适配。",
                onCheckedChange = { value -> store.update { it.copy(fixControlCenterRotation = value) } })
        } }
        item { SmallTitle("系统入口") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val policy by store.systemPolicy.collectAsState()
            SwitchPreference(title = "解锁外屏融合控制中心", checked = c.coverFusionControlCenter,
                summary = "显示系统智能设备卡片，设备列表和锁屏权限跟随系统。首次使用需重载系统界面和外屏桌面。",
                onCheckedChange = { value -> store.update { it.copy(coverFusionControlCenter = value) } })
            if (c.coverFusionControlCenter) {
                val fusionScope by store.fusionScope.collectAsState()
                ArrowPreference(title = "融合设备卡片与详情页", summary = fusionScope, onClick = store::requestFusionScope)
            }
            SwitchPreference(title = "恢复外屏长按菜单", checked = c.coverNotificationLongPress,
                summary = "解锁后，长按通知打开系统菜单；长按控制中心的音量或亮度滑杆打开原生详情。首次使用需重载系统界面。",
                onCheckedChange = { value -> store.update { it.copy(coverNotificationLongPress = value) } })
            SwitchPreference(title = "允许外屏指纹与人脸弹窗", checked = c.coverBiometricPrompt,
                summary = "解锁后，在外屏显示系统指纹、人脸和密码验证弹窗，不再直接提示展开到内屏。不改变系统安全校验与人脸安全等级；外屏不可用的验证仍按原提示展开。首次使用需重载系统界面。",
                onCheckedChange = { value -> store.update { it.copy(coverBiometricPrompt = value) } })
            SwitchPreference(title = "通知全宽", checked = c.notificationFullscreen,
                summary = "扩展外屏通知列表和长按后的通知卡片。镜头可能遮住部分卡片内容，菜单按钮仍避让镜头。首次需系统界面加载新版。",
                onCheckedChange = { value -> store.update { it.copy(notificationFullscreen = value) } })
            SwitchPreference(title = "隐藏外屏底部遮罩", checked = c.hideCoverBottomGuard,
                summary = "隐藏底部防误触层，保留原生输入区域；有原生豁免接口的系统还会移除应用底部兼容留白。切换后需重新启动受影响应用；一代OS3暂仅支持前者。",
                onCheckedChange = { value -> store.update { it.copy(hideCoverBottomGuard = value) } })
            if (c.hideCoverBottomGuard && (policy.loadedVersion ?: 0L) < com.flipduo.module.BottomGuardRules.POLICY_VERSION)
                Text("这项需要系统框架加载新版；仅重载外屏桌面或系统界面不会生效。",
                    color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            SwitchPreference(title = "隐藏外屏系统状态栏", summary = "仅隐藏已解锁外屏的显示，保留顶部占位与下拉手势", checked = c.hideStatus, onCheckedChange = { store.update { old -> old.copy(hideStatus = it) } })
            SwitchPreference(title = "隐藏外屏相机按钮", summary = "隐藏外屏锁屏页的相机快捷按钮；不影响内屏入口或相机应用。",
                checked = c.hideCoverCamera, onCheckedChange = { store.update { old -> old.copy(hideCoverCamera = it) } })
        } }
        if (c.hideStatus) item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
            SettingSlider("状态栏占位高度", c.statusBarHeight, 48f..114f, "px",
                { store.update { old -> old.copy(statusBarHeight = it) } }, summary = "降低顶部留白，保留下拉手势。")
        } }
        }
        SettingsPanel.DESKTOP -> {
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            OverlayDropdownPreference(title = "桌面列数", items = listOf("3 列（原生）", "4 列"),
                selectedIndex = if (c.desktopColumns == 3) 0 else 1,
                onSelectedIndexChange = { index -> store.update { it.copy(desktopColumns = if (index == 0) 3 else 4) } })
            SwitchPreference(title = "无字模式", summary = "隐藏应用名称并收紧图标行距，保留编辑和搜索入口。",
                checked = c.desktopHideLabels, onCheckedChange = { value -> store.update { it.copy(desktopHideLabels = value) } })
            SwitchPreference(title = "显示搜索按钮", summary = "在桌面底部的“编辑”旁显示“搜索”", checked = c.showDesktopSearch,
                onCheckedChange = { value -> store.update { it.copy(showDesktopSearch = value) } })
            SwitchPreference(title = "双击空白处锁屏", summary = "在桌面应用列表的空白处连续轻点两下", checked = c.desktopDoubleTapLock,
                onCheckedChange = { value -> store.update { it.copy(desktopDoubleTapLock = value) } })
        } }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("原生桌面", fontSize = 16.sp, color = uiColors().text)
                Text("上下滚动、长按拖动排序和编辑应用均使用系统原有操作。",
                    fontSize = 13.sp, lineHeight = 20.sp, color = uiColors().secondary)
                Text("默认3列；选择4列时图标相应缩小。应用顺序沿用原生桌面，不限制总行数。更新后需让外屏桌面重新加载新版。",
                    fontSize = 13.sp, lineHeight = 20.sp, color = uiColors().secondary)
            }
        } }
        }
        SettingsPanel.NAVIGATION -> {
        item { SmallTitle("点按") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val actions = com.flipduo.module.HeaderTapAction.entries
            val labels = actions.map { it.title }
            OverlayDropdownPreference(title = "三合一图标", items = labels, selectedIndex = actions.indexOf(c.trioTap),
                onSelectedIndexChange = { i -> store.update { it.copy(trioTap = actions[i]) } })
            OverlayDropdownPreference(title = "时钟", items = labels, selectedIndex = actions.indexOf(c.clockTap),
                onSelectedIndexChange = { i -> store.update { it.copy(clockTap = actions[i]) } })
        } }
        item { SmallTitle("导航键长按") }
        item { NavigationLongPressPreferences(c, chooseLongPressApp) { change -> store.update(change) } }
        }
        SettingsPanel.FEEDBACK -> {
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "控件触感", summary = "遵守系统触感设置", checked = c.haptics, onCheckedChange = { store.update { old -> old.copy(haptics = it) } })
            SwitchPreference(title = "展开与收起动画", summary = "从当前进度反向接管，遵守系统动画开关", checked = c.animations, onCheckedChange = { store.update { old -> old.copy(animations = it) } })
        } }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
            SettingSlider("工具过渡时长", c.animationMs, 120f..280f, "ms", { store.update { old -> old.copy(animationMs = it) } })
        } }
        }
        SettingsPanel.SCREENSHOTS -> {
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val screenshotScope by store.screenshotScope.collectAsState()
            SwitchPreference(title = "带壳截图", summary = "加入机身、镜头与闪光灯，PNG 保留机身四角外的透明区域", checked = c.framedScreenshots,
                onCheckedChange = { store.update { old -> old.copy(framedScreenshots = it) } })
            ArrowPreference(title = "截图作用域", summary = screenshotScope, onClick = store::requestScreenshotScope)
        } }
        }
        SettingsPanel.COMPATIBILITY -> {
        item { SmallTitle("外屏应用") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val connection by store.connection.collectAsState()
            val syncFailed by store.syncFailed.collectAsState()
            val deliveredRevision by store.deliveredRevision.collectAsState()
            val policy by store.systemPolicy.collectAsState()
            SwitchPreference(title = "解除外屏应用限制", checked = c.unrestrictCoverApps,
                summary = "解除系统对外屏启动资格的限制；显示模式、内容大小和折叠接续仍由各自设置控制。首次需系统框架加载新版。",
                onCheckedChange = { value -> store.update { it.copy(unrestrictCoverApps = value) } })
            Text(when {
                !connection.connected || syncFailed -> "设置仅保存在本机，连接 LSPosed 后同步。"
                deliveredRevision != c.revision -> "正在同步设置…"
                (policy.loadedVersion ?: 0L) < com.flipduo.module.CoverAppCompatRules.POLICY_VERSION -> "本项首次加载需要用户手动重启手机；本应用不会自动重启。"
                else -> "已加载版本支持此功能；更改后重新打开对应应用。"
            }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = uiColors().secondary, fontSize = 12.sp, lineHeight = 18.sp)
        } }
        item { SmallTitle("内屏兼容") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val connection by store.connection.collectAsState()
            val syncFailed by store.syncFailed.collectAsState()
            val deliveredRevision by store.deliveredRevision.collectAsState()
            val policy by store.systemPolicy.collectAsState()
            val status = when {
                !connection.connected || syncFailed -> "设置仅保存在本机，连接 LSPosed 后同步"
                deliveredRevision != c.revision -> "正在同步设置"
                !policy.checked -> "正在核对系统策略"
                (policy.loadedVersion ?: 0L) < com.flipduo.module.InnerRecentsConfig.TOGGLE_POLICY_VERSION ->
                    "本次升级需重启一次，加载后即可随时切换"
                !policy.scalingReady -> policy.summary
                else -> "更改后重新进入最近任务生效，无需重启"
            }
            SwitchPreference(title = "内屏最近任务兼容", summary = "等比显示外屏旧预览，可能留白；关闭使用系统原生预览。\n$status",
                checked = c.innerRecentsCompat,
                onCheckedChange = { store.update { old -> old.copy(innerRecentsCompat = it) } })
        } }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val systemScope by store.systemScope.collectAsState()
            ArrowPreference(title = "系统框架作用域", summary = systemScope, onClick = store::requestSystemScope)
        } }
        item { SmallTitle("指南针") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val compassScope by store.compassScope.collectAsState()
            ArrowPreference(title = "外屏指南针方向修复",
                summary = "适用于小米指南针 16.x、17.x。外屏倒置时同步修正表盘、度数和方位文字，随模块总开关启停。\n$compassScope",
                onClick = store::requestCompassScope)
        } }
        item { SmallTitle("输入法") }
        item { Text("搜狗浅色输入法白弧修复需勾选系统搜狗作用域；保留原生键盘布局，其他皮肤保持原样。",
            modifier = Modifier.padding(horizontal = 8.dp), color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp) }
        }
        }
        panel.undoGroup?.let { group -> item { UndoGroupCard(store, group) } }
    }
}

/** Separate lazy items, visually one MIUIX card; the pressed indication stays inside its end corners. */
@Composable
private fun menuRowSurface(first: Boolean = false, last: Boolean = false): Modifier {
    val color = CardDefaults.defaultColors().color
    if (!first && !last) return Modifier.fillMaxWidth().background(color)
    val top = if (first) CardDefaults.CornerRadius else 0.dp
    val bottom = if (last) CardDefaults.CornerRadius else 0.dp
    return Modifier.fillMaxWidth().squircleSurface(color, top, top, bottom, bottom)
}

@Composable
internal fun NavigationLongPressPreferences(c: Controls, chooseApp: (NavigationKey) -> Unit, update: ((Controls) -> Controls) -> Unit) {
    val context = LocalContext.current
    val actions = remember { NavigationLongPress.values().toList() }
    val labels = remember { actions.map { it.title } }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        for (key in NavigationKey.entries) {
            OverlayDropdownPreference(title = key.title, items = labels, selectedIndex = actions.indexOf(c.longPress(key)), maxHeight = 400.dp,
                onSelectedIndexChange = { index ->
                    val action = actions[index]
                    if (action == NavigationLongPress.LAUNCH_APP) chooseApp(key)
                    else update { it.withLongPress(key, action) }
                })
            if (c.longPress(key) == NavigationLongPress.LAUNCH_APP) {
                val pkg = c.longPressApp(key)
                val label by key(pkg) {
                    produceState(pkg.ifEmpty { "请选择应用" }, context) {
                        if (pkg.isNotEmpty()) value = withContext(Dispatchers.IO) {
                            try { context.packageManager.getApplicationInfo(pkg, 0).loadLabel(context.packageManager).toString() }
                            catch (_: android.content.pm.PackageManager.NameNotFoundException) { "应用已卸载，请重新选择" }
                        }
                    }
                }
                ArrowPreference(title = "${key.title}打开的应用", summary = label, onClick = { chooseApp(key) })
            }
        }
        Text("仅更改长按，短按保持不变。小窗、上一个应用仅适用于已解锁外屏的普通应用；语音助手未设默认时由系统选择。",
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            color = uiColors().secondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
