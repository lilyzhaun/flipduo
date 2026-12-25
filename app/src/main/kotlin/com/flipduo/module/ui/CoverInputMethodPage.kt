// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.flipduo.module.CoverInputMethodConfig
import com.flipduo.module.CoverInputMethodConfig.Scales
import com.flipduo.module.FlipDuoApplication
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.text.Collator

private data class CoverIme(val id: String, val label: String, val icon: ImageBitmap?, val detail: String? = null) {
    val pkg get() = CoverInputMethodConfig.servicePackage(id)
}

private data class KeyboardGrants(val packages: Set<String>, val failed: Boolean = false)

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
    var picker by rememberSaveable { mutableStateOf(false) }
    val save by store.saveStatus.collectAsState()
    val policy by store.systemPolicy.collectAsState()
    val service by FlipDuoApplication.service.collectAsState()
    val scope = rememberCoroutineScope()
    var requesting by remember(service) { mutableStateOf<String?>(null) }
    var denied by remember(service) { mutableStateOf<String?>(null) }
    val grants by produceState<KeyboardGrants?>(null, service, refresh, fitServices.isNotEmpty()) {
        value = null
        val current = service ?: return@produceState
        if (fitServices.isEmpty()) return@produceState
        value = try { withContext(Dispatchers.IO) { KeyboardGrants(current.scope.toSet()) } }
        catch (_: XposedService.ServiceException) { KeyboardGrants(emptySet(), failed = true) }
    }
    fun requestKeyboard(pkg: String) {
        val current = service ?: return
        val known = grants ?: return
        if (known.failed || requesting != null || pkg in known.packages) return
        requesting = pkg
        denied = null
        fun finish(approved: Boolean) {
            scope.launch {
                requesting = null
                if (!approved) denied = pkg
                refresh++
            }
        }
        try {
            current.requestScope(listOf(pkg), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(packages: List<String>) = finish(pkg in packages)
                override fun onScopeRequestFailed(reason: String) = finish(false)
            })
        } catch (_: XposedService.ServiceException) { finish(false) }
    }
    LifecycleResumeEffect(Unit) {
        refresh++; store.refreshSystemPolicy()
        onPauseOrDispose { }
    }
    LaunchedEffect(refresh) {
        loading = true; error = null
        try {
            methods = withContext(Dispatchers.IO) {
                val collator = Collator.getInstance()
                val pm = context.packageManager
                val enabled = context.getSystemService(InputMethodManager::class.java).enabledInputMethodList
                    .filter { CoverInputMethodConfig.isSelectable(it.id) }
                    .map { info ->
                        val icon = try { info.loadIcon(pm)?.toBitmap(112, 112)?.asImageBitmap() }
                            catch (_: android.content.res.Resources.NotFoundException) { null }
                        CoverIme(info.id, info.loadLabel(pm).toString(), icon)
                    }.sortedWith { a, b -> collator.compare(a.label, b.label).takeIf { it != 0 } ?: a.id.compareTo(b.id) }
                val counts = enabled.groupingBy { it.label }.eachCount()
                enabled.map { if (counts[it.label] == 1) it else it.copy(detail = it.id) }
            }
        } catch (_: SecurityException) { methods = emptyList(); error = "无法读取输入法，请点右上角刷新。" }
        finally { loading = false }
    }
    val fixed = selected.isNotEmpty() && selected != CoverInputMethodConfig.FOLLOW_INNER
    val chosen = methods.find { it.id == selected }
    val fitMethods = methods.filter { CoverInputMethodConfig.canFit(it.id) }.sortedBy { it.id != selected }
    val warning = when {
        save.localFailed -> "本机保存失败，请点右上角刷新重试。"
        !controls.enabled -> "模块总开关已关闭，当前由系统管理键盘。"
        save.remoteFailed -> "设置未同步到 LSPosed，请点右上角刷新重试。"
        !save.connected -> "连接 LSPosed 后自动同步设置。"
        !save.fullyDelivered -> "正在同步设置…"
        selected.isEmpty() -> null
        !policy.checked || policy.loadedVersion == null || policy.targetState == HookedTarget.State.FAILED ||
            policy.targetState == HookedTarget.State.RELOADING -> policy.summary
        policy.loadedVersion!! < CoverInputMethodConfig.CURRENT_POLICY_VERSION ->
            "系统框架仍在使用旧版选择规则（v${policy.loadedVersion}），请手动重启手机一次。"
        else -> null
    }
    PageFrame("外屏输入法", onBack = back, scrollState = scrollState, actions = {
        ManagerActionButton(text = "刷新", compact = true, onClick = {
            refresh++; store.refreshSystemPolicy()
            if (save.localFailed || save.remoteFailed) store.retrySync()
        })
    }) {
        item {
            SmallTitle("合盖时使用")
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                val title = when {
                    !fixed -> if (selected.isEmpty()) "跟随系统" else "沿用内屏键盘"
                    chosen != null -> chosen.label
                    loading || error != null -> "已固定键盘"
                    else -> "已选键盘不可用"
                }
                ArrowPreference(title = title, modifier = Modifier.testTag("ime-picker"), summary = when {
                    selected.isEmpty() -> "由系统选择外屏键盘"
                    !fixed -> "合盖后继续使用内屏当前的键盘"
                    chosen != null -> chosen.detail ?: "每次合盖都使用这款键盘"
                    loading || error != null -> selected
                    else -> "暂时跟随系统。可重新启用或换一款键盘。\n$selected"
                }, startAction = { KeyboardIcon(chosen?.icon) }, onClick = { picker = true })
            }
            ImeHint("只切换键盘无需单独授权。展开再合盖后生效。")
            if (chosen != null && !CoverInputMethodConfig.canFit(selected)) ImeHint("这款键盘使用原生布局，无需设置镜头避让。")
            if (warning != null) ImeHint(warning)
        }
        if (fitMethods.isNotEmpty()) {
            item {
                SmallTitle("镜头避让与比例")
                ImeHint("开启后可单独调节这款键盘，仅外屏竖屏生效。")
            }
            items(fitMethods, key = { "fit:${it.id}" }) { method ->
                val id = method.id
                val pkg = method.pkg
                val checked = id in fitServices
                val granted = pkg in grants?.packages.orEmpty()
                val status = when {
                    !checked -> null
                    service == null -> "连接 LSPosed 后可授权这款键盘。"
                    granted -> "已授权。首次开启或更新模块后，请重启这款输入法。之后调节比例直接生效。"
                    requesting == pkg -> "请在 LSPosed 中确认授权。"
                    grants == null -> "正在核对授权状态…"
                    grants?.failed == true -> "无法读取授权状态，请点右上角刷新。"
                    denied == pkg -> "未获得授权，请重试。"
                    else -> "请先授权这款键盘，再重启该输入法。"
                }
                val summary = when {
                    selected == id -> "已固定为外屏键盘"
                    fixed && checked -> "已固定其他键盘，切换到这款后生效"
                    else -> null
                }
                Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                    SwitchPreference(title = method.label, modifier = Modifier.testTag("fit:$id"),
                        summary = listOfNotNull(method.detail, summary).joinToString("\n").ifEmpty { null },
                        startAction = { KeyboardIcon(method.icon) }, checked = checked,
                        onCheckedChange = { on -> store.update { it.withCoverImeFit(user, id, on) } })
                    if (checked) Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).testTag("sizes:$id")) {
                        if (status != null) Text(status, color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp)
                        if (service != null && grants?.failed == false && !granted && requesting != pkg) {
                            ManagerActionButton(text = "授权这款键盘", compact = true, enabled = requesting == null,
                                onClick = { requestKeyboard(pkg) }, modifier = Modifier.align(Alignment.End))
                        }
                        KeyboardScales(controls.coverImeScales[id] ?: CoverInputMethodConfig.DEFAULT_SCALES) { change ->
                            store.update { it.withCoverImeScales(user, id, change) }
                        }
                    }
                }
            }
        }
        item {
            when {
                error != null -> ImeHint(error.orEmpty())
                loading && methods.isEmpty() -> ImeHint("正在读取已启用的输入法…")
                fitMethods.isEmpty() -> ImeHint("暂无可调整的键盘。可在系统设置中启用第三方输入法。")
            }
            ManagerActionButton(text = "管理系统输入法", modifier = Modifier.fillMaxWidth(), onClick = {
                try { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                catch (_: ActivityNotFoundException) { error = "当前系统没有提供输入法管理入口。" }
            })
            ImeHint("密码框和横屏键盘由系统处理。展开手机后恢复内屏布局。")
        }
        item { UndoGroupCard(store, SettingsGroup.INPUT_METHOD) }
    }
    KeyboardPicker(picker, methods, selected, dismiss = { picker = false }) { id ->
        picker = false
        store.update { it.withCoverImeChoice(user, id) }
    }
}

@Composable
private fun ImeHint(text: String) {
    Text(text, color = uiColors().secondary, fontSize = 13.sp, lineHeight = 19.sp,
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp))
}

@Composable
private fun KeyboardIcon(icon: ImageBitmap?) {
    if (icon != null) Image(icon, null, Modifier.padding(end = 12.dp).size(36.dp))
}

@Composable
private fun KeyboardScales(scales: Scales, update: ((Scales) -> Scales) -> Unit) {
    val range = CoverInputMethodConfig.MIN_SCALE.toFloat()..CoverInputMethodConfig.MAX_SCALE.toFloat()
    HorizontalDivider(Modifier.padding(vertical = 12.dp))
    SettingSlider("镜头在上", scales.wide(), range, "%", fine = true,
        summary = "优先在镜头下方全宽显示，空间不足时改用侧边。",
        apply = { value -> update { Scales(value, it.side()) } })
    Spacer(Modifier.height(18.dp))
    SettingSlider("镜头在下", scales.side(), range, "%", fine = true,
        summary = "键盘靠镜头旁边显示，调小可降低键盘高度。",
        apply = { value -> update { Scales(it.wide(), value) } })
    if (scales != CoverInputMethodConfig.DEFAULT_SCALES) {
        ManagerActionButton(text = "恢复这款键盘的默认比例", compact = true, modifier = Modifier.fillMaxWidth(),
            onClick = { update { CoverInputMethodConfig.DEFAULT_SCALES } })
    } else Spacer(Modifier.height(18.dp))
}

@Composable
private fun KeyboardPicker(show: Boolean, methods: List<CoverIme>, selected: String, dismiss: () -> Unit, choose: (String) -> Unit) {
    OverlayDialog(show = show, title = "选择合盖键盘", onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()) {
                KeyboardOption("跟随系统", "由系统选择外屏键盘", null, selected.isEmpty()) { choose("") }
                KeyboardOption("沿用内屏键盘", "合盖时沿用当前输入法", null, selected == CoverInputMethodConfig.FOLLOW_INNER) {
                    choose(CoverInputMethodConfig.FOLLOW_INNER)
                }
                if (methods.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("固定使用", color = uiColors().secondary, fontSize = 13.sp)
                    methods.forEach { method ->
                        KeyboardOption(method.label, method.detail, method.icon, selected == method.id) { choose(method.id) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(text = "取消", onClick = dismiss, modifier = Modifier.fillMaxWidth(), minHeight = 48.dp)
        }
    }
}

@Composable
private fun KeyboardOption(title: String, detail: String?, icon: ImageBitmap?, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        KeyboardIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = if (selected) uiColors().accent else uiColors().text)
            if (detail != null) Text(detail, fontSize = 13.sp, lineHeight = 19.sp, color = uiColors().secondary)
        }
        RadioButton(selected, onClick = null, modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics { })
    }
}
