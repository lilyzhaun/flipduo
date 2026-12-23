// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.*

@Composable
internal fun AppearancePage(store: AppearanceStore, back: () -> Unit) {
    val state by store.state.collectAsState()
    PageFrame("应用外观", onBack = back) {
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "悬浮底栏", checked = state.floating, onCheckedChange = { store.set("floating_nav", it) })
            SwitchPreference(title = "模糊效果", checked = state.blur, onCheckedChange = { store.set("blur_enabled", it) })
            SwitchPreference(title = "液态玻璃", summary = "作用于应用内底栏，不读取其他应用", checked = state.liquid, onCheckedChange = { store.set("liquid_glass_enabled", it) })
        } }
        item { SmallTitle("应用交互") }
        item { Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(title = "预测性返回", summary = "返回时跟手预览上一页", checked = state.predictiveBack, onCheckedChange = { store.set("predictive_back_enabled", it) })
            SwitchPreference(title = "触感反馈", summary = "应用内操作反馈，遵守系统设置", checked = state.haptics, onCheckedChange = { store.set("haptics_enabled", it) })
        } }
    }
}
