// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module.ui

import com.flipduo.module.ui.ControlsPreferences.read
import com.flipduo.module.ui.ControlsPreferences.write
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import com.flipduo.module.AppDisplaySync
import com.flipduo.module.DockConfig
import com.flipduo.module.FlipDuoApplication
import com.flipduo.module.CutoutAppConfig
import com.flipduo.module.RuntimeStatus
import com.flipduo.module.StatusWire
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.HookedTarget
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class Connection(val connected: Boolean = false, val framework: String = "等待 LSPosed", val message: String = "设置保存在本机；连接框架后同步")
internal data class SystemPolicyStatus(val checked: Boolean = false, val scalingReady: Boolean = false,
    val loadedVersion: Long? = null, val summary: String = "正在核对系统策略", val targetState: HookedTarget.State? = null) {
    fun displayMessage(received: Boolean): String {
        val version = loadedVersion ?: 0L
        val receipt = if (version > 0L) "系统策略已收到当前显示设置（已加载 $version）" else "系统策略已收到当前显示设置"
        return when {
            targetState == HookedTarget.State.FAILED || targetState == HookedTarget.State.RELOADING -> summary
            received && version in 1L until CutoutAppConfig.SYSTEM_APP_COMPAT_SCALE_VERSION ->
                "$receipt；系统应用缩放需手动重启一次加载新版。"
            received -> "$receipt。请完全退出并重新打开对应应用。"
            targetState != HookedTarget.State.STALE && !scalingReady -> summary
            version < CutoutAppConfig.FULLSCREEN_POLICY_VERSION -> "设置已保存；当前系统策略不支持这些显示模式，需手动重启一次加载新版。"
            version < CutoutAppConfig.SYSTEM_SCALE_POLICY_VERSION -> "当前策略支持全屏模式。要在“跟随系统”下调节内容大小，需手动重启一次加载新版。"
            targetState == HookedTarget.State.STALE && version < CutoutAppConfig.DISPLAY_SYNC_VERSION -> "旧策略支持这些设置。请先刷新并重开目标应用；若仍无变化，需手动重启一次，让系统加载新版设置同步功能。"
            version >= CutoutAppConfig.DISPLAY_SYNC_VERSION -> "显示设置已交给框架，尚未收到系统策略确认。可点击刷新重发，然后重开目标应用。"
            else -> summary
        }
    }
}

/**
 * [writer] runs every settings commit (production: a one-thread IO view, see [shared]). Tests that check
 * persisted values may pass Dispatchers.Unconfined; the UI must never write on the main thread.
 */
internal class ControlsStore(context: Context, private val scope: CoroutineScope, writer: CoroutineDispatcher) {
    companion object {
        @Volatile private var instance: ControlsStore? = null
        /** One store per process: activity recreation (fold/unfold) neither loses a pending save nor reads it back stale. */
        fun shared(context: Context): ControlsStore = instance ?: synchronized(this) {
            instance ?: ControlsStore(context.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main),
                Dispatchers.IO.limitedParallelism(1)).also { instance = it }
        }
    }
    private val local = context.getSharedPreferences("controls_local", Context.MODE_PRIVATE)
    val runtime: SharedPreferences = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
    val state = MutableStateFlow(read(local))
    val connection = MutableStateFlow(Connection())
    val deliveredRevision = MutableStateFlow(-1)
    val syncFailed = MutableStateFlow(false)
    val compassScope = MutableStateFlow("点击授权小米指南针，授权后请完全退出并重新打开指南针")
    val fusionScope = MutableStateFlow("连接 LSPosed 后可授权小米互联服务")
    val screenshotScope = MutableStateFlow("授权系统截图，用于外屏带壳截图")
    val systemScope = MutableStateFlow("授权系统框架，用于$COVER_APP_DISPLAY_TITLE")
    val systemPolicy = MutableStateFlow(SystemPolicyStatus())
    val receivedDisplay = MutableStateFlow<AppDisplaySync.Values?>(null)
    @Volatile private var displayReplay = 0L
    @Volatile private var pendingDisplayTime = -1L
    val runtimeEpoch = MutableStateFlow(0)
    val previewStatusEpoch = MutableStateFlow(0)
    /** Framework running targets, queried on bind, on a new host receipt and on manual refresh only. */
    val targets = MutableStateFlow(RuntimeStatus.Targets.disconnected())
    private val runtimeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("status_")) previewStatusEpoch.value++
        if (key == null || key.startsWith("fliphome_") || key.startsWith("systemui_")) runtimeEpoch.value++
        // Battery/signal status writes share this file; one key per new host receipt justifies a framework query.
        if (key == "fliphome_time" || key == "systemui_time") refreshTargets()
    }
    private var targetQuery: Job? = null
    private var policyQuery: Job? = null
    /** Set by the first real edit; a framework snapshot is adopted only before any edit and without local data. */
    private var edited = false
    private val pipeline = SettingsPipeline(state.value, local.contains("revision"), { it.revision }, { write(local, it) }, writer, ::onSave)
    /** Local commit and framework delivery, tracked separately; the UI value itself is [state]. */
    val saveStatus = MutableStateFlow(pipeline.status)
    private val undoPoints = SettingsUndo()
    /** Pages with an undo point in this app session (B05); empty after a restart. */
    val undoable = MutableStateFlow<Set<SettingsGroup>>(emptySet())
    init {
        runtime.registerOnSharedPreferenceChangeListener(runtimeListener)
        scope.launch { FlipDuoApplication.service.collect { service ->
            receivedDisplay.value = null
            pendingDisplayTime = -1L
            pipeline.detach()
            connection.value = Connection()
            fusionScope.value = "连接 LSPosed 后可授权小米互联服务"
            if (service == null) {
                compassScope.value = "连接 LSPosed 后可授权小米指南针"
                targets.value = RuntimeStatus.Targets.disconnected()
                systemPolicy.value = SystemPolicyStatus(true, summary = "连接 LSPosed 后确认生效状态")
                return@collect
            }
            try {
                val (prefs, grants, framework) = withContext(Dispatchers.IO) {
                    Triple(service.getRemotePreferences(DockConfig.GROUP), service.scope.toSet(), "${service.frameworkName} · API ${service.apiVersion}")
                }
                if (FlipDuoApplication.service.value !== service) return@collect
                compassScope.value = if ("com.miui.compass" in grants) "指南针作用域已授权；请完全退出并重新打开指南针" else "点击授权小米指南针作用域"
                fusionScope.value = fusionScopeText(grants)
                screenshotScope.value = if ("com.miui.screenshot" in grants) "截图作用域已授权" else "点击授权系统截图作用域"
                systemScope.value = if ("system" in grants || "android" in grants) "系统框架已授权；首次加载需重启手机" else "点击授权系统框架作用域"
                if (!edited && !local.contains("revision")) {
                    val adopted = withContext(Dispatchers.IO) { read(prefs) }
                    if (FlipDuoApplication.service.value !== service) return@collect
                    if (!edited) { state.value = adopted; pipeline.submit(adopted) }
                }
                connection.value = Connection(true, framework, "正在同步设置…")
                attachWriter(context.applicationContext, service, prefs)
                refreshSystemPolicy()
                refreshTargets()
            } catch (_: Exception) { pipeline.detach(); connection.value = Connection(false, "框架连接异常", "本机设置已保留，可重新打开应用重试") }
        } }
    }
    private fun attachWriter(context: Context, service: XposedService, prefs: SharedPreferences) {
        // This closure belongs to one framework binding; the pipeline serializes all its writes.
        var last: AppDisplaySync.Values? = null
        var lastReplay = -1L
        val primaryUser = Process.myUserHandle() == UserHandle.getUserHandleForUid(Process.SYSTEM_UID)
        pipeline.attach { value ->
            val display = value.displayValues()
            val replay = displayReplay
            val boot = if (primaryUser) try {
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            } catch (_: SecurityException) { -1 } else -1
            val time = SystemClock.elapsedRealtimeNanos()
            // Each complete group write carries its own order, even if only another setting changed.
            write(prefs, value, boot, time)
            if ((last != display || lastReplay != replay) && FlipDuoApplication.service.value === service) {
                pendingDisplayTime = time
                receivedDisplay.value = null
                try {
                    if (boot >= 0 && service.scope.any { it == "system" || it == "android" }) {
                        AppDisplaySync.send(context, display, boot, time) { accepted ->
                            if (accepted && pendingDisplayTime == time && FlipDuoApplication.service.value === service)
                                receivedDisplay.value = display
                        }
                    }
                } catch (_: RuntimeException) { /* No receipt: the display page can replay the same commit. */ }
            }
            last = display; lastReplay = replay
        }
    }

    fun refreshAppDisplay(force: Boolean = false) {
        refreshSystemPolicy()
        if (connection.value.connected && (force || !pipeline.status.busy && receivedDisplay.value != state.value.displayValues())) {
            displayReplay++
            pipeline.replayRemote()
        } else if (force && !connection.value.connected) retrySync()
    }
    /** Main thread. The value shows at once; local commit and framework delivery follow on the serial writer. */
    fun update(change: (Controls) -> Controls) {
        val current = state.value
        val changed = change(current)
        if (changed == current) return // unchanged: no write, no new revision, nothing published
        val next = changed.copy(revision = current.revision + 1)
        undoPoints.committed(current, next); undoable.value = undoPoints.available()
        edited = true
        state.value = next
        pipeline.submit(next)
    }
    /** Restores only [group]'s values from before its last saved change, as a normal new revision. Not itself undoable. */
    fun undo(group: SettingsGroup) {
        val current = state.value
        val restored = undoPoints.take(group, current)
        undoable.value = undoPoints.available()
        if (restored == null || restored == current) return
        val next = restored.copy(revision = current.revision + 1)
        edited = true
        state.value = next
        pipeline.submit(next)
    }
    private fun onSave(s: SettingsPipeline.Status) {
        saveStatus.value = s
        deliveredRevision.value = if (s.connected) s.delivered else -1
        syncFailed.value = s.remoteFailed
        connection.update { c -> if (!c.connected) c else c.copy(message = when {
            s.localFailed -> "本机保存失败，设置尚未持久化；可在“运行状态”页重试"
            s.remoteFailed -> "同步失败；设置仍保存在本机"
            s.fullyDelivered -> "设置已交给框架，等待宿主回执"
            else -> "正在同步设置…"
        }) }
    }
    fun reset() = update { Controls(revision = it.revision) }
    /** Same snapshot through the same path; never creates a revision. */
    fun retrySync() = pipeline.retry()
    /** Re-run existing queries; retry only an unsaved or undelivered snapshot. Never bumps revision or reloads a host. */
    fun refreshRuntime() {
        val s = pipeline.status
        if (s.localFailed || s.remoteFailed || s.localPending || !s.fullyDelivered) retrySync()
        refreshSystemPolicy(); refreshTargets()
    }
    fun refreshTargets() {
        targetQuery?.cancel()
        targetQuery = scope.launch {
            val service = FlipDuoApplication.service.value
            if (service == null) { targets.value = RuntimeStatus.Targets.disconnected(); return@launch }
            val api = service.apiVersion
            val result = try {
                withContext(Dispatchers.IO) {
                    if (api < XposedService.API_102) RuntimeStatus.Targets.unsupported(api)
                    else RuntimeStatus.Targets.available(api, service.runningTargets.map {
                        RuntimeStatus.Target(it.processName, it.pid, RuntimeStatus.TargetState.of(it.state.name), it.loadedVersionCode)
                    })
                }
            } catch (_: XposedService.ServiceException) { RuntimeStatus.Targets.failed(api) }
            catch (_: UnsupportedOperationException) { RuntimeStatus.Targets.unsupported(api) }
            if (FlipDuoApplication.service.value === service) targets.value = result
        }
    }
    fun receipt(host: String): RuntimeStatus.Receipt {
        val r = runtime
        if (!r.contains("${host}_revision")) return RuntimeStatus.Receipt.none()
        return RuntimeStatus.Receipt(true, r.getInt("${host}_revision", -1), r.getBoolean("${host}_enabled", false),
            r.getInt("${host}_module", -1), r.getString("${host}_module_name", ""), r.getInt("${host}_pid", -1),
            r.getLong("${host}_process_start", -1L), r.getLong("${host}_time", -1L), r.getLong("${host}_elapsed", -1L),
            r.getString("${host}_caps", null))
    }
    fun refreshSystemPolicy() {
        policyQuery?.cancel()
        policyQuery = scope.launch {
            val service = FlipDuoApplication.service.value
            if (service == null) { systemPolicy.value = SystemPolicyStatus(true, summary = "连接 LSPosed 后确认生效状态"); return@launch }
            val result = try {
                withContext(Dispatchers.IO) {
                    if (service.apiVersion < 102) SystemPolicyStatus(true, summary = "当前框架无法查询已加载的策略版本")
                    else {
                        val target = service.runningTargets.firstOrNull { it.processName in setOf("system_server", "system", "android") }
                        when {
                            target == null -> SystemPolicyStatus(true, summary = "系统策略尚未加载；授权系统框架后重启生效")
                            target.state == HookedTarget.State.STALE -> SystemPolicyStatus(true,
                                loadedVersion = target.loadedVersionCode, targetState = target.state,
                                summary = "系统框架仍运行先前版本；依赖新版代码的功能需手动重启一次。")
                            target.state == HookedTarget.State.RELOADING -> SystemPolicyStatus(true,
                                loadedVersion = target.loadedVersionCode, targetState = target.state, summary = "正在加载更新，完成后点击刷新确认。")
                            target.state == HookedTarget.State.FAILED -> SystemPolicyStatus(true,
                                loadedVersion = target.loadedVersionCode, targetState = target.state, summary = "更新加载未完成，请重启手机后重试。")
                            target.loadedVersionCode < CutoutAppConfig.FULLSCREEN_POLICY_VERSION -> SystemPolicyStatus(true,
                                loadedVersion = target.loadedVersionCode, summary = "设置已保存。新的全屏模式需系统框架加载新版；重启手机后再重新打开应用。")
                            else -> SystemPolicyStatus(true, true, target.loadedVersionCode,
                                "设置自动保存，重新打开对应应用后生效")
                        }
                    }
                }
            } catch (_: XposedService.ServiceException) {
                SystemPolicyStatus(true, summary = "暂时无法读取系统策略，点击刷新重试")
            } catch (_: UnsupportedOperationException) {
                SystemPolicyStatus(true, summary = "当前框架无法查询已加载的策略版本")
            }
            if (FlipDuoApplication.service.value === service) systemPolicy.value = result
        }
    }
    private fun fusionScopeText(grants: Collection<String>) = if ("com.milink.service" in grants)
        "已授权。首次授权或更新后，需重新加载小米互联服务的界面进程。"
    else "点击授权小米互联服务，让展开的设备卡片和详情页避开镜头。"

    fun requestFusionScope() {
        val service = FlipDuoApplication.service.value
        if (service == null) { fusionScope.value = "请先连接 LSPosed"; return }
        try {
            val grants = service.scope
            if ("com.milink.service" in grants) { fusionScope.value = fusionScopeText(grants); return }
            service.requestScope(listOf("com.milink.service"), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(packages: List<String>) {
                    if (FlipDuoApplication.service.value === service) fusionScope.value = fusionScopeText(packages)
                }
                override fun onScopeRequestFailed(message: String) {
                    if (FlipDuoApplication.service.value === service) fusionScope.value = "未获得授权，点击重试。"
                }
            })
        } catch (_: XposedService.ServiceException) { fusionScope.value = "暂时无法请求授权，点击重试。" }
    }

    fun requestCompassScope() {
        val service = FlipDuoApplication.service.value
        if (service == null) { compassScope.value = "请先连接 LSPosed"; return }
        if ("com.miui.compass" in service.scope) {
            compassScope.value = "指南针作用域已授权；请完全退出并重新打开指南针"
            return
        }
        service.requestScope(listOf("com.miui.compass"), object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(packages: List<String>) {
                compassScope.value = if ("com.miui.compass" in packages) "指南针作用域已授权；请完全退出并重新打开指南针" else "未获得指南针作用域，可点击重试"
            }
            override fun onScopeRequestFailed(message: String) { compassScope.value = "授权未完成：$message" }
        })
    }
    fun requestScreenshotScope() {
        val service = FlipDuoApplication.service.value
        if (service == null) { screenshotScope.value = "请先连接 LSPosed"; return }
        if ("com.miui.screenshot" in service.scope) { screenshotScope.value = "截图作用域已授权"; return }
        service.requestScope(listOf("com.miui.screenshot"), object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(packages: List<String>) {
                screenshotScope.value = "截图作用域已授权；重新启动截图进程后生效"
            }
            override fun onScopeRequestFailed(message: String) { screenshotScope.value = "授权未完成：$message" }
        })
    }
    fun close() { runtime.unregisterOnSharedPreferenceChangeListener(runtimeListener) }
    /** Pulls live radio state only while a foreground manager preview is active. */
    fun refreshPreviewStatus(context: Context) {
        try { StatusWire.requestPreview(context.applicationContext, ::applyPreviewStatus) }
        catch (_: RuntimeException) { /* Keep the cached preview snapshot when SystemUI is unavailable. */ }
    }
    internal fun applyPreviewStatus(state: Bundle) {
        var changed = false
        val editor = runtime.edit()
        for (key in listOf("battery", "wl", "ml")) {
            val next = state.getInt(key, -1)
            val prefKey = "status_$key"
            if (!runtime.contains(prefKey) || runtime.getInt(prefKey, -1) != next) {
                editor.putInt(prefKey, next); changed = true
            }
        }
        for (key in listOf("charging", "saver", "wk", "we", "wc", "mk", "sim", "service", "air")) {
            val next = state.getBoolean(key)
            val prefKey = "status_$key"
            if (!runtime.contains(prefKey) || runtime.getBoolean(prefKey, false) != next) {
                editor.putBoolean(prefKey, next); changed = true
            }
        }
        val rat = state.getString("rat", "") ?: ""
        if (!runtime.contains("status_rat") || runtime.getString("status_rat", "") != rat) {
            editor.putString("status_rat", rat); changed = true
        }
        if (changed) editor.apply()
    }
    fun requestSystemScope() {
        val service = FlipDuoApplication.service.value
        if (service == null) { systemScope.value = "请先连接 LSPosed"; return }
        if ("system" in service.scope || "android" in service.scope) { systemScope.value = "系统框架已授权"; return }
        service.requestScope(listOf("system"), object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(packages: List<String>) {
                systemScope.value = "系统框架已授权；首次加载需重启手机"
            }
            override fun onScopeRequestFailed(message: String) { systemScope.value = "授权未完成：$message" }
        })
    }
}
