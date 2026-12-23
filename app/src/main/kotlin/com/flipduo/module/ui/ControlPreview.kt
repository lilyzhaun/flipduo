// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.flipduo.module.DockPreview
import com.flipduo.module.DockLayout
import com.flipduo.module.CoverBackground
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.*

@Composable
internal fun ControlPreview(store: ControlsStore, c: Controls, editable: Boolean = false, cameraPreview: Boolean = false,
    viewportHeight: Dp? = null, compact: Boolean = false, showGuidance: Boolean = true,
    toggleSize: (() -> Unit)? = null) {
    val colors = uiColors()
    val active = LocalRouteActive.current
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(active, lifecycle, store, context) {
        if (!active) return@DisposableEffect onDispose {}
        var receiver: BroadcastReceiver? = null
        var lastBattery = Int.MIN_VALUE
        var lastCharging: Boolean? = null
        fun start() {
            if (receiver != null) return
            store.refreshPreviewStatus(context)
            val listener = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (Intent.ACTION_BATTERY_CHANGED == intent.action) {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        val percent = if (level < 0) -1 else (level * 100f / maxOf(1, scale)).roundToInt()
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
                        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                        val unchanged = percent == lastBattery && charging == lastCharging
                        lastBattery = percent; lastCharging = charging
                        if (isInitialStickyBroadcast || unchanged) return
                    }
                    store.refreshPreviewStatus(context)
                }
            }
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            }
            try {
                context.applicationContext.registerReceiver(listener, filter, Context.RECEIVER_NOT_EXPORTED)
                receiver = listener
            } catch (_: RuntimeException) { /* Ignore preview refresh listener failure; initial pull still ran. */ }
        }
        fun stop() {
            val current = receiver ?: return
            receiver = null
            lastBattery = Int.MIN_VALUE; lastCharging = null
            try { context.applicationContext.unregisterReceiver(current) } catch (_: RuntimeException) {}
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = start()
            override fun onStop(owner: LifecycleOwner) = stop()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stop() }
    }
    val epoch = if (active) store.previewStatusEpoch.collectAsState() else null
    val config = remember(c) { c.nativeConfig() }
    var rotated by rememberSaveable { mutableStateOf(false) }
    val appHaptics = LocalAppearance.current.haptics
    val onPositions by rememberUpdatedState<(String) -> Unit>({ value -> store.update { it.copy(positions = value) } })
    val ratio = DockPreview.MODEL_WIDTH.toFloat() / DockPreview.MODEL_HEIGHT
    val preview: @Composable (Dp) -> Unit = { height ->
        val size = Modifier.height(height).aspectRatio(ratio, matchHeightConstraintsFirst = true)
        AndroidView(factory = { DockPreview(it) }, modifier = size.testTag("cover-preview"),
                update = { view -> view.setPageActive(active); view.setEditorHaptics(appHaptics); view.setCameraPreview(cameraPreview)
                    view.bindSnapshot(config, store.runtime, epoch?.value ?: store.previewStatusEpoch.value, rotated, editable) { onPositions(it) } })
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(if (compact) 12.dp else 16.dp)) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = minOf(viewportHeight ?: 200.dp, maxWidth / ratio)
        val compactHeight = minOf(height, maxWidth * .38f / ratio)
        if (compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            preview(compactHeight)
            Column(Modifier.weight(1f)) {
                Text("外屏预览", color = colors.text, fontWeight = FontWeight.SemiBold)
                Text(if (rotated) "镜头左上" else "镜头右下", color = colors.secondary, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreviewAction("旋转") { rotated = !rotated }
                    if (toggleSize != null) PreviewAction("放大", toggleSize)
                }
            }
        } else Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (editable) "拖动布局" else "外屏预览", color = colors.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                PreviewAction("旋转") { rotated = !rotated }
                if (toggleSize != null) PreviewAction("收起", toggleSize)
            }
            Text(if (rotated) "镜头左上" else "镜头右下", color = colors.secondary, fontSize = 13.sp)
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { preview(height) }
        }
      }
        if (cameraPreview && showGuidance) {
            Spacer(Modifier.height(12.dp))
            Text("预览镜头跟随圆环位置；请以外屏实物对齐为准。", color = colors.secondary, fontSize = 13.sp)
        }
        if (editable && showGuidance) {
            Spacer(Modifier.height(12.dp))
            Text("双按钮组整体拖动，等高控件可交换；松手保存。", color = colors.secondary, fontSize = 13.sp)
            ManagerActionButton(text = "重置控件位置", onClick = { store.update { it.copy(positions = DockLayout().encode()) } }, modifier = Modifier.padding(top = 8.dp))
        }
        if (showGuidance && c.background == CoverBackground.BLUR_FILL) {
            Spacer(Modifier.height(8.dp))
            Text("预览不模拟模糊填充，请在外屏应用中观察。", color = colors.secondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun PreviewAction(label: String, onClick: () -> Unit) {
    ManagerActionButton(text = label, onClick = onClick, compact = true)
}
