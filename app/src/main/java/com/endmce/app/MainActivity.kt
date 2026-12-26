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

    override fun onResume() {
        super.onResume()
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
