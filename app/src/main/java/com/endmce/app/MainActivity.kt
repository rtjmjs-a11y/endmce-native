package com.endmce.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import com.endmce.app.core.PrivilegedFs
import com.endmce.app.ui.BackgroundStore
import com.endmce.app.ui.BrowserHub
import com.endmce.app.ui.EndmceRoot

class MainActivity : ComponentActivity() {
    private var appState: AppState? = null
    private var pendingBridgeFile: String? = null
    private var pendingBridgeOriginal: String? = null
    private var pendingBgToast: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.endmce.app.ui.AppIconManager.ensureApplied(applicationContext)
        BackgroundStore.init(applicationContext)
        PrivilegedFs.hostActivity = this
        pendingBridgeFile = intent?.getStringExtra("endmceBridgeFile")
        pendingBridgeOriginal = intent?.getStringExtra("endmceBridgeOriginal")
        intent?.removeExtra("endmceBridgeFile")
        intent?.removeExtra("endmceBridgeOriginal")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        applyHighRefreshRate()
        setContent {
            val state = remember {
                AppState(applicationContext).also { s ->
                    appState = s
                    val bf = pendingBridgeFile
                    if (!bf.isNullOrBlank()) {
                        val bo = pendingBridgeOriginal
                        pendingBridgeFile = null
                        pendingBridgeOriginal = null
                        s.onEndmceBridgeReturn(bf, bo)
                    }
                }
            }
            EndmceRoot(state = state)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val bf = intent.getStringExtra("endmceBridgeFile")
        if (!bf.isNullOrBlank()) {
            val bo = intent.getStringExtra("endmceBridgeOriginal")
            intent.removeExtra("endmceBridgeFile")
            intent.removeExtra("endmceBridgeOriginal")
            val s = appState
            if (s != null) s.onEndmceBridgeReturn(bf, bo) else {
                pendingBridgeFile = bf
                pendingBridgeOriginal = bo
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == BrowserHub.FILE_CHOOSER_REQUEST_CODE) {
            val uris = if (resultCode == Activity.RESULT_OK) BrowserHub.collectFileChooserUris(data) else null
            BrowserHub.onFileChooserResult(uris)
            return
        }
        if (requestCode == BackgroundStore.REQ_IMAGE || requestCode == BackgroundStore.REQ_HTML) {
            val kind = if (requestCode == BackgroundStore.REQ_HTML) BackgroundStore.MODE_HTML else BackgroundStore.MODE_IMAGE
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri != null) {
                BackgroundStore.importAsync(applicationContext, kind, uri) { msg ->
                    val s = appState
                    if (s != null) {
                        s.toast(msg)
                    } else {
                        pendingBgToast = msg
                    }
                }
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    /**
     * Request the highest refresh-rate display mode (same physical resolution) so
     * scrolling, drawing and animations run at the screen's max Hz instead of the
     * system's 60 Hz default. On Android 15+ also opt out of the UI power-savings
     * frame-rate throttling and request the frame rate on the decor view.
     */
    private fun applyHighRefreshRate() {
        try {
            val display = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val modes = display?.supportedModes ?: return
            if (modes.isEmpty()) return
            val current = display.mode
            val sameRes = modes.filter {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
            }
            val candidates = if (sameRes.isNotEmpty()) sameRes else modes.toList()
            val best = candidates.maxByOrNull { it.refreshRate } ?: return
            val lp = window.attributes
            if (lp.preferredDisplayModeId != best.modeId || lp.preferredRefreshRate != best.refreshRate) {
                lp.preferredDisplayModeId = best.modeId
                lp.preferredRefreshRate = best.refreshRate
                window.attributes = lp
            }
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                try {
                    window.setFrameRateBoostOnTouchEnabled(true)
                } catch (_: Throwable) {
                }
                try {
                    window.setFrameRatePowerSavingsBalanced(false)
                } catch (_: Throwable) {
                }
                try {
                    window.decorView.setRequestedFrameRate(best.refreshRate)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        applyHighRefreshRate()
        // Returning from the "all files access" settings page refreshes the tree.
        appState?.onAppResume()
        pendingBgToast?.let { msg ->
            pendingBgToast = null
            appState?.toast(msg)
        }
    }

    override fun onPause() {
        super.onPause()
        // Snapshot open tabs + dirty drafts before the process can be frozen/killed.
        appState?.onAppBackground()
    }

    override fun onStop() {
        super.onStop()
        appState?.onAppBackground()
    }

    override fun onDestroy() {
        if (PrivilegedFs.hostActivity === this) PrivilegedFs.hostActivity = null
        super.onDestroy()
    }
}
