// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.*

@Composable
internal fun HomePage(store: ControlsStore, connection: Connection, c: Controls, manager: () -> Unit, details: () -> Unit) {
    var showRestart by rememberSaveable { mutableStateOf(false) }
    val epoch by store.runtimeEpoch.collectAsState()
    val targets by store.targets.collectAsState()
    val save by store.saveStatus.collectAsState()
    // Config receipt, module build and process liveness stay separate; see RuntimeStatus.
    val summary = remember(epoch, targets, c.revision, c.enabled, connection, save.localFailed) {
        val (home, system) = runtimeHosts(store, c, targets)
        com.flipduo.module.RuntimeStatus.summarize(c.enabled, connection.connected, connection.message, save.localFailed, home, system)
    }
    val status = summary.title
    val dark = isSystemInDarkTheme()
    val success = summary.success
    val ink = if (success) { if (dark) Color(0xff42be65) else Color(0xff198038) }
        else if (dark) Color(0xfff1c21b) else Color(0xff8e6a00)
    val surface = if (success) { if (dark) Color(0xff0e3820) else Color(0xffdefbe6) }
        else if (dark) Color(0xff3b2f05) else Color(0xfffcf4d6)
    PageFrame("FlipDuo", actions = {
        ManagerActionButton(text = "快速重启", compact = true, modifier = Modifier.testTag("quick-restart"),
            onClick = { showRestart = true })
    }) {
        item { Card(Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors(surface, uiColors().text), insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(MiuixIcons.Info, null, tint = ink, modifier = Modifier.size(20.dp))
                Text("外屏控制区", color = ink, fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp)); Text(status, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(summary.detail, color = ink, fontSize = 14.sp, lineHeight = 20.sp)
        } }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "启用控制区", summary = connection.framework, checked = c.enabled, onCheckedChange = { store.update { old -> old.copy(enabled = it) } })
        } }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            ArrowPreference(title = "运行状态", summary = "宿主版本、回执与功能", onClick = details)
            ArrowPreference(title = "LSPosed 管理", summary = "作用域与模块状态", onClick = manager)
        } }
    }
    ScopeRestartDialog(showRestart, dismiss = { showRestart = false }, refreshTargets = store::refreshTargets)
}
