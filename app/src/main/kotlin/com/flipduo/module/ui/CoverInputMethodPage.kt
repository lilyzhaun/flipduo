// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.flipduo.module.CoverInputMethodConfig
import com.flipduo.module.FlipDuoApplication
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.text.Collator

private data class CoverIme(val id: String, val label: String)

@Composable
internal fun CoverInputMethodPage(store: ControlsStore, controls: Controls, back: () -> Unit, scrollState: LazyListState?) {
    val context = LocalContext.current
    val user = remember { Process.myUid() / 100000 }
    val selected = controls.coverInputMethod.takeIf {
        controls.coverInputMethodUser == user && CoverInputMethodConfig.isSelectable(it)
    }.orEmpty()
    val fitServices = if (controls.coverInputMethodUser == user) controls.coverImeFitServices else emptySet()
    var methods by remember { mutableStateOf<List<CoverIme>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val connection by store.connection.collectAsState()
    val delivery by store.deliveredRevision.collectAsState()
    val failed by store.syncFailed.collectAsState()
    val policy by store.systemPolicy.collectAsState()
    val service by FlipDuoApplication.service.collectAsState()
    val scope = rememberCoroutineScope()
    val follow = selected == CoverInputMethodConfig.FOLLOW_INNER
    val fixedMethods = methods.filter { CoverInputMethodConfig.isSelectable(it.id) }
    val fitMethods = methods.filter { CoverInputMethodConfig.canFit(it.id) }
    val enabledFitPackages = fitMethods.filter { it.id in fitServices }
        .map { CoverInputMethodConfig.servicePackage(it.id) }.filter { it.isNotEmpty() }.distinct()
    var scopeMessage by remember(service, enabledFitPackages) { mutableStateOf("") }
    val grants by produceState<Set<String>?>(null, service, enabledFitPackages, refresh) {
        value = null
        val current = service ?: return@produceState
        if (enabledFitPackages.isEmpty()) return@produceState
        value = try { withContext(Dispatchers.IO) { current.scope.toSet() } } catch (_: XposedService.ServiceException) { null }
    }
    val missingPackages = if (grants == null) enabledFitPackages else enabledFitPackages.filterNot { it in grants.orEmpty() }
    LifecycleResumeEffect(Unit) {
        refresh++; store.refreshSystemPolicy()
        onPauseOrDispose { }
    }
    LaunchedEffect(refresh) {
        loading = true; error = null
        try {
            methods = withContext(Dispatchers.IO) {
                val collator = Collator.getInstance()
                context.getSystemService(InputMethodManager::class.java).enabledInputMethodList
                    .map { CoverIme(it.id, it.loadLabel(context.packageManager).toString()) }
                    .sortedWith { a, b -> collator.compare(a.label, b.label).takeIf { it != 0 } ?: a.id.compareTo(b.id) }
            }
        } catch (_: SecurityException) { methods = emptyList(); error = "无法读取已启用的输入法，请点击刷新重试。" }
        finally { loading = false }
    }
    fun choose(id: String) {
        if (id.isNotEmpty() && !CoverInputMethodConfig.isSelectable(id)) return
        store.update { old ->
            val kept = if (old.coverInputMethodUser == user) old.coverImeFitServices else emptySet()
            old.copy(coverInputMethod = id,
                coverInputMethodUser = if (id.isEmpty() && kept.isEmpty()) -1 else user,
                coverImeFitServices = kept)
        }
    }
    fun toggleFit(id: String, on: Boolean) {
        if (!CoverInputMethodConfig.canFit(id)) return
        scopeMessage = ""
        store.update { old ->
            val current = if (old.coverInputMethodUser == user) old.coverImeFitServices else emptySet()
            val next = if (on) current + id else current - id
            val keptMethod = if (old.coverInputMethodUser == user) old.coverInputMethod else ""
            old.copy(coverInputMethod = keptMethod,
                coverInputMethodUser = if (keptMethod.isEmpty() && next.isEmpty()) -1 else user,
                coverImeFitServices = next)
        }
    }
    PageFrame("外屏输入法", onBack = back, scrollState = scrollState, actions = {
        ManagerActionButton(text = "刷新", compact = true, onClick = { refresh++; store.refreshSystemPolicy() })
    }) {
        item { Text("选择合盖时用哪款键盘。更改后展开再合上手机；已经打开的输入框可收起并重新调出键盘。",
            color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            ArrowPreference(title = "跟随系统", summary = if (selected.isEmpty()) "已选择 · 使用系统原生外屏输入法" else "恢复系统原生外屏输入法",
                onClick = { choose("") })
            ArrowPreference(title = "沿用内屏键盘", summary = (if (follow) "已选择 · " else "") + "下次合盖继续使用内屏当前选中的输入法",
                onClick = { choose(CoverInputMethodConfig.FOLLOW_INNER) })
        } }
        when {
            loading -> item { Text("正在读取已启用的输入法…", modifier = Modifier.padding(16.dp), color = uiColors().secondary) }
            error != null -> item { Text(error!!, modifier = Modifier.padding(16.dp), color = uiColors().secondary) }
            else -> {
                if (selected.isNotEmpty() && !follow && methods.none { it.id == selected }) item {
                    Text("已保存的输入法当前不可用，将使用系统原生流程。重新启用后可继续使用，也可选择其他键盘。\n$selected",
                        color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(8.dp))
                }
                if (fixedMethods.isEmpty()) item { Text("暂无可单独指定的键盘，可沿用内屏键盘或前往系统设置启用。", modifier = Modifier.padding(16.dp)) }
                items(fixedMethods, key = { it.id }) { method ->
                    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        ArrowPreference(title = method.label, summary = (if (method.id == selected) "已选择 · " else "") + method.id,
                            onClick = { choose(method.id) })
                    }
                }
            }
        }
        if (fitMethods.isNotEmpty()) {
            item { SmallTitle("外屏比例与镜头避让") }
            item { Text("可为任意已启用的第三方键盘开启，默认关闭。仅调整外屏竖屏的键区宽度和显示密度，展开回内屏自动恢复；搜狗小米版与系统安全键盘不受影响。",
                color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
            items(fitMethods, key = { "fit:" + it.id }) { method ->
                val checked = method.id in fitServices
                val pkg = CoverInputMethodConfig.servicePackage(method.id)
                val status = when {
                    !checked -> "仅调整这项输入服务的外屏比例与避让"
                    grants != null && pkg !in grants.orEmpty() -> "待授权 · 点下方授权并重启键盘生效"
                    selected.isNotEmpty() && !follow && selected != method.id -> "已开启 · 当前固定了其他外屏键盘"
                    else -> "已开启 · 外屏按下方两向比例自适应"
                }
                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                    SwitchPreference(title = method.label, summary = status, checked = checked,
                        onCheckedChange = { on -> toggleFit(method.id, on) })
                }
            }
        }
        if (fitServices.isNotEmpty()) {
            item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                SettingSlider(title = "镜头在上比例（底部全宽）", value = controls.coverImeWideScale,
                    range = CoverInputMethodConfig.MIN_SCALE.toFloat()..CoverInputMethodConfig.MAX_SCALE.toFloat(), unit = "%",
                    apply = { v -> store.update { it.copy(coverImeWideScale = CoverInputMethodConfig.clampScale(v)) } },
                    summary = "默认 ${CoverInputMethodConfig.DEFAULT_WIDE_SCALE}%。调小更容易把完整键盘压在镜头下方保持全宽；过高会自动退到侧边，100% 不改密度。",
                    fine = true)
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                SettingSlider(title = "镜头在下比例（侧边安全区）", value = controls.coverImeSideScale,
                    range = CoverInputMethodConfig.MIN_SCALE.toFloat()..CoverInputMethodConfig.MAX_SCALE.toFloat(), unit = "%",
                    apply = { v -> store.update { it.copy(coverImeSideScale = CoverInputMethodConfig.clampScale(v)) } },
                    summary = "默认 ${CoverInputMethodConfig.DEFAULT_SIDE_SCALE}%。调小可压低侧边高度并让键宽更舒展；展开回内屏立即恢复原生尺寸。",
                    fine = true)
            } }
        }
        if (enabledFitPackages.isNotEmpty()) item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            val allGranted = grants != null && missingPackages.isEmpty()
            ArrowPreference(title = if (allGranted) "键盘作用域已授权" else "授权所选键盘", summary = scopeMessage.ifEmpty { when {
                service == null -> "连接 LSPosed 后可单独授权所选键盘。"
                allGranted -> "首次开启或新增键盘后，需重启对应键盘进程以加载适配；已加载的键盘调节比例可即时生效。"
                missingPackages.size == 1 -> "仅向 LSPosed 请求 ${missingPackages.first()}。键盘选择本身不需要此作用域。"
                else -> "向 LSPosed 请求 ${missingPackages.size} 个键盘的作用域。键盘选择本身不需要此作用域。"
            } }, onClick = {
                val current = service ?: return@ArrowPreference
                if (allGranted) return@ArrowPreference
                val targets = missingPackages.ifEmpty { enabledFitPackages }
                try {
                    current.requestScope(targets, object : XposedService.OnScopeEventListener {
                        override fun onScopeRequestApproved(packages: List<String>) { scope.launch { refresh++; scopeMessage = "请重新启动已授权的键盘以加载适配。" } }
                        override fun onScopeRequestFailed(reason: String) { scope.launch { refresh++; scopeMessage = "未获得键盘作用域，可点此重试。" } }
                    })
                } catch (_: XposedService.ServiceException) { scopeMessage = "请求未发送，请重新连接 LSPosed 后再试。" }
            })
        } }
        item { ManagerActionButton(text = "管理系统输入法", onClick = {
            try { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            catch (_: ActivityNotFoundException) { error = "当前系统没有提供输入法管理入口。" }
        }) }
        item { Text(when {
            !controls.enabled -> "模块总开关已关闭，当前跟随系统。"
            !connection.connected || failed -> "选择已保存在本机，连接 LSPosed 后同步。"
            delivery != controls.revision -> "正在同步选择…"
            !policy.checked -> "正在核对系统框架版本…"
            policy.loadedVersion == null -> policy.summary
            policy.loadedVersion!! < CoverInputMethodConfig.CURRENT_POLICY_VERSION ->
                "系统框架加载的是旧版本（v${policy.loadedVersion}），如需应用新版外屏输入法选择规则，请手动重启手机一次。"
            else -> "系统框架版本支持当前键盘选择。密码框和横屏弹出仍由系统决定。"
        }, modifier = Modifier.padding(horizontal = 8.dp), color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp) }
        item { UndoGroupCard(store, SettingsGroup.INPUT_METHOD) }
    }
}
