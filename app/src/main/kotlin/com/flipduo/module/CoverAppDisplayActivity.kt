package com.flipduo.module

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flipduo.module.ui.FlipDuoUi

/** An ordinary settings activity: Back returns to the caller, without replacing the manager's navigation. */
class CoverAppDisplayActivity : ComponentActivity() {
    private var target by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accept(intent)
        if (target == null) return
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent { target?.let { FlipDuoUi(it, ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        accept(intent)
    }

    private fun accept(intent: Intent?) {
        target = CoverAppDisplayLink.target(intent)
        if (target == null) finish()
    }
}
