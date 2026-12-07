// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.flipduo.module.FlipDuoApplication
import com.flipduo.module.HideOuterApp
import com.flipduo.module.RustGalleryLayout
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private data class OuterRow(
    val app: HideOuterApp,
    val label: String,
    val icon: ImageBitmap?,
    val unavailable: String?,
    val hasCode: Boolean = true,
    val rustGallery: Boolean = false,
)

@Composable
internal fun HideOuterPage(store: ControlsStore, controls: Controls, back: () -> Unit, scrollState: LazyListState?) {
    val pm = LocalContext.current.packageManager
    val service by FlipDuoApplication.service.collectAsState()
    val policy by store.systemPolicy.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    var epoch by remember { mutableIntStateOf(0) }
    var grantsEpoch by remember { mutableIntStateOf(0) }
    var message by remember(service) { mutableStateOf("") }

    val selected = controls.hideOuterApps
    val anySelected = selected.isNotEmpty() || controls.rustGalleryLayout
    LifecycleResumeEffect(Unit) { epoch++; onPauseOrDispose { } }
    LaunchedEffect(service, epoch, anySelected) { if (anySelected) store.refreshSystemPolicy() }

    val rows by produceState<List<OuterRow>>(emptyList(), pm, epoch, selected, controls.rustGalleryLayout) {
        value = withContext(Dispatchers.IO) {
            HideOuterApp.entries.mapNotNull { app ->
                val wasSelected = app.pkg in selected || (app == HideOuterApp.GALLERY && controls.rustGalleryLayout)
                try {
                    val info = pm.getApplicationInfo(app.pkg, PackageManager.ApplicationInfoFlags.of(0))
                    val rustGallery = RustGalleryLayout.isNativeGallery(info)
                    val hasCode = !rustGallery && HideOuterApp.hasAppCode(info)
                    OuterRow(
                        app = app,
                        label = info.loadLabel(pm).toString(),
                        icon = info.loadIcon(pm).toBitmap(96, 96).asImageBitmap(),
                        unavailable = if (!info.enabled) "应用已停用" else null,
                        hasCode = hasCode,
                        rustGallery = rustGallery,
                    )
                } catch (_: PackageManager.NameNotFoundException) {
                    if (app.alwaysShow || wasSelected) OuterRow(app, app.title, null, "未安装") else null
                } catch (_: SecurityException) {
                    if (app.alwaysShow || wasSelected) OuterRow(app, app.title, null, "无法读取应用信息") else null
                }
            }
        }
    }

    val grants by produceState<Set<String>?>(null, service, epoch, grantsEpoch) {
        val current = service
        value = if (current == null) null else try { withContext(Dispatchers.IO) { current.scope.toSet() } }
        catch (_: XposedService.ServiceException) { null }
    }

    fun checked(row: OuterRow): Boolean = if (row.rustGallery) controls.rustGalleryLayout
    else row.app.pkg in selected || (row.app == HideOuterApp.GALLERY && row.unavailable != null && controls.rustGalleryLayout)

    fun granted(name: String): Boolean = name in grants.orEmpty() || (name == "system" && "android" in grants.orEmpty())

    val activeRows = rows.filter { it.unavailable == null && checked(it) }
    val missing = if (activeRows.isEmpty()) emptyList() else buildList {
        if (!granted("system")) add("system")
        for (row in activeRows) {
            if (row.hasCode && !granted(row.app.pkg)) add(row.app.pkg)
        }
    }.distinct()
    val loadedSystemVersion = policy.loadedVersion ?: 0

    PageFrame("隐藏外屏状态", onBack = back, scrollState = scrollState) {
        item {
            Text(
                "让支持外屏专属界面的所选应用在外屏尽量使用普通布局。勾选后授权系统框架及对应应用作用域；更改后请完全退出并重新打开该应用。",
                color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        item {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                for (row in rows) key(row.app) {
                    val pkg = row.app.pkg
                    val isChecked = checked(row)
                    val needSystem = isChecked && grants != null && !granted("system")
                    val needApp = isChecked && row.hasCode && grants != null && !granted(pkg)
                    val minPolicy = if (row.rustGallery) RustGalleryLayout.POLICY_VERSION else HideOuterApp.SYSTEM_POLICY_VERSION
                    val staleSystem = isChecked && policy.checked && (!policy.scalingReady || loadedSystemVersion < minPolicy)
                    val note = row.unavailable ?: when {
                        needSystem && needApp -> "待授权系统框架与本应用"
                        needSystem -> if (row.rustGallery) "实验 · 待授权系统框架" else "待授权系统框架"
                        needApp -> "待授权本应用"
                        staleSystem -> "需系统框架加载新版模块；升级后手动重启手机一次"
                        row.rustGallery -> "实验 · 尝试在外屏显示相册普通首页；不支持时保留原布局"
                        !row.hasCode -> "原生运行时 · 由系统框架接管（无需单独授权本应用）"
                        row.app.flipHomeSecondEntry -> "含外屏桌面小屏入口接管"
                        else -> null
                    }
                    SwitchPreference(
                        title = row.label,
                        summary = if (note == null) pkg else "$pkg\n$note",
                        startAction = {
                            Box(Modifier.padding(end = 12.dp).size(36.dp)) {
                                row.icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
                            }
                        },
                        checked = isChecked,
                        enabled = row.unavailable == null || isChecked,
                        onCheckedChange = { on ->
                            message = ""
                            store.update { c ->
                                when {
                                    row.app == HideOuterApp.GALLERY && row.unavailable != null && !on ->
                                        c.copy(rustGalleryLayout = false, hideOuterApps = c.hideOuterApps - pkg)
                                    row.rustGallery -> c.copy(rustGalleryLayout = on)
                                    else -> c.copy(hideOuterApps = if (on) c.hideOuterApps + pkg else c.hideOuterApps - pkg)
                                }
                            }
                        },
                    )
                }
            }
        }
        if (!controls.enabled || service == null || grants == null || message.isNotBlank()) {
            item {
                Text(when {
                    !controls.enabled -> "模块总开关已关闭，应用使用原有布局。"
                    service == null -> "选择可保存在本机，连接 LSPosed 后即可授权。"
                    message.isNotBlank() -> message
                    else -> "暂时无法读取作用域，可在 LSPosed 中勾选系统框架及所选应用。"
                }, color = uiColors().secondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
            }
        }
        if (service != null && missing.isNotEmpty()) {
            item {
                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                    ArrowPreference(
                        title = "授权所选应用",
                        summary = if ("system" in missing) "包含系统框架及所选应用共 ${missing.size} 项作用域"
                        else "向 LSPosed 请求 ${missing.size} 个应用的作用域",
                        onClick = {
                            val current = service ?: return@ArrowPreference
                            try {
                                current.requestScope(missing, object : XposedService.OnScopeEventListener {
                                    override fun onScopeRequestApproved(packages: List<String>) {
                                        coroutineScope.launch {
                                            grantsEpoch++
                                            message = if ("system" in missing) "已授权；系统框架加载新版需重启手机，应用请完全退出后重开。"
                                            else "请完全退出并重新启动已授权的应用。"
                                        }
                                    }
                                    override fun onScopeRequestFailed(reason: String) {
                                        coroutineScope.launch { grantsEpoch++; message = "未获得授权，可重试或在 LSPosed 中勾选。" }
                                    }
                                })
                            } catch (_: XposedService.ServiceException) {
                                message = "作用域请求未发送，请重新连接 LSPosed。"
                            }
                        },
                    )
                }
            }
        }
        item { UndoGroupCard(store, SettingsGroup.HIDE_OUTER) }
    }
}
