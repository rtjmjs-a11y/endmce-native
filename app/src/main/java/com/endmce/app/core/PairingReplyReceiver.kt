package com.endmce.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** 接收配对通知里的直接回复（6 位配对码）并在后台完成无线调试配对。 */
class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PairingNotifier.ACTION_PAIR) return
        val results = RemoteInput.getResultsFromIntent(intent)
        val raw = results?.getCharSequence(PairingNotifier.KEY_CODE)?.toString() ?: ""
        val code = raw.filter { it.isDigit() }.take(6)
        val app = context.applicationContext
        if (code.length != 6) {
            PairingNotifier.postWaiting(app, "配对码需为 6 位数字，请下拉通知栏重新输入")
            return
        }
        val pending = goAsync()
        Thread({
            try {
                PairingNotifier.postBusy(app, "正在配对并连接…")
                val err = AdbShell.pairAndConnect(app, null, null, code)
                if (err == null) {
                    AdbShell.notifyConnected()
                    PairingNotifier.postDone(app, true, "已连接，现在可以在 endmce 中访问 Android/data 与 Android/obb")
                } else {
                    PairingNotifier.postDone(app, false, err)
                }
            } catch (t: Throwable) {
                PairingNotifier.postDone(app, false, "配对失败：${t.message ?: "未知错误"}")
            } finally {
                try {
                    pending.finish()
                } catch (_: Throwable) {
                }
            }
        }, "endmce-adb-pair-notify").start()
    }
}
