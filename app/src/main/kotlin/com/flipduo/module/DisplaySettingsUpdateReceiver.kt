package com.flipduo.module

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.flipduo.module.ui.ControlsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Allow the normal framework bind to replay persisted settings even when the manager UI is closed. */
class DisplaySettingsUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = ControlsStore.shared(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { withTimeoutOrNull(6000) { store.saveStatus.first { it.fullyDelivered } } }
            finally { pending.finish() }
        }
    }
}
