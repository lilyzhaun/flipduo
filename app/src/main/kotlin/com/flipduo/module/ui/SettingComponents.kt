// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.*

/** B05: one undo level per page for this app session; distinct from each page's "恢复默认". */
@Composable
internal fun UndoGroupCard(store: ControlsStore, group: SettingsGroup) {
    val available by store.undoable.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ManagerActionButton(text = "撤销本页上次修改", enabled = group in available, onClick = { store.undo(group) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
        if (group in available) Text("仅撤销本页，不影响其他设置", color = uiColors().secondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

/** Each layout/settings sub-page undoes the SettingsGroup of the same name; the menu pages have none (checked by SettingsUndoTest). */
internal val LayoutPanel.undoGroup: SettingsGroup? get() = SettingsGroup.entries.firstOrNull { it.name == name }
internal val SettingsPanel.undoGroup: SettingsGroup? get() = SettingsGroup.entries.firstOrNull { it.name == name }

@Composable
internal fun SettingSlider(title: String, value: Int, range: ClosedFloatingPointRange<Float>, unit: String,
    apply: (Int) -> Unit, summary: String? = null, fine: Boolean = false) {
    var draft by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val colors = uiColors()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, modifier = Modifier.weight(1f), fontSize = 16.sp, color = colors.text)
            Text("${draft.roundToInt()}$unit", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = colors.accent, style = TextStyle(fontFeatureSettings = "tnum"))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (fine) 8.dp else 0.dp)) {
            if (fine) FineStepButton(title, unit, increase = false, enabled = draft > range.start) {
                draft = (draft.roundToInt() - 1).toFloat().coerceIn(range); apply(draft.roundToInt())
            }
            Slider(value = draft, onValueChange = { draft = it }, valueRange = range,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = title },
                onValueChangeFinished = { apply(draft.roundToInt()) })
            if (fine) FineStepButton(title, unit, increase = true, enabled = draft < range.endInclusive) {
                draft = (draft.roundToInt() + 1).toFloat().coerceIn(range); apply(draft.roundToInt())
            }
        }
        if (summary != null) {
            Spacer(Modifier.height(8.dp))
            Text(summary, color = colors.secondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun FineStepButton(title: String, unit: String, increase: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ink = uiColors().text.copy(alpha = if (enabled) 1f else .38f)
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp).semantics {
        contentDescription = "$title，${if (increase) "增加" else "减少"} 1 ${if (unit == "%") "个百分点" else "像素"}"
    }) {
        Canvas(Modifier.size(18.dp)) {
            drawLine(ink, Offset(0f, center.y), Offset(size.width, center.y), strokeWidth = 2.dp.toPx())
            if (increase) drawLine(ink, Offset(center.x, 0f), Offset(center.x, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}
