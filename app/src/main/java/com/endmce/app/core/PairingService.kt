package com.endmce.app.core

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * 无线调试配对前台服务。
 *
 * vivo 等系统的 fast_freezer 会在应用退到后台约 6 秒后冻结进程：用户在系统「无线调试」
 * 配对弹窗上拉下通知栏输入配对码时，endmce 处于后台，goAsync 的广播线程会在 mDNS 发现
 * 中途被冻住，配对永远完不成。改用 specialUse 前台服务执行配对 + 连接，完成后降级为
 * 普通结果通知。
 */
class PairingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getStringExtra(EXTRA_CODE).orEmpty()
        val app = applicationContext
        if (code.length != 6 || !code.all { it.isDigit() }) {
            stopSelf()
            return START_NOT_STICKY
        }
        val n = PairingNotifier.buildBusy(app)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    PairingNotifier.NOTIFY_ID,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(PairingNotifier.NOTIFY_ID, n)
            }
        } catch (_: Throwable) {
        }
        Thread({
            var ok = false
            var msg = "配对失败"
            try {
                val err = AdbShell.pairAndConnect(app, null, null, code)
                if (err == null) {
                    ok = true
                    msg = "已连接，现在可以在 endmce 中访问 Android/data 与 Android/obb"
                    AdbShell.notifyConnected()
                } else {
                    msg = err
                }
            } catch (t: Throwable) {
                msg = "配对失败：${t.message ?: "未知错误"}"
            } finally {
                PairingNotifier.postDone(app, ok, msg)
                try {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } catch (_: Throwable) {
                }
                stopSelf()
            }
        }, "endmce-adb-pair-fg").start()
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_CODE = "code"
        const val ACTION_PAIR = "com.endmce.app.action.ADB_PAIR_SERVICE"

        /** 启动配对前台服务；系统禁止后台启动前台服务时返回 false（由调用方走旧的后台线程兜底）。 */
        fun start(ctx: Context, code: String): Boolean {
            return try {
                val i = Intent(ctx, PairingService::class.java)
                    .setAction(ACTION_PAIR)
                    .putExtra(EXTRA_CODE, code)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(i)
                } else {
                    ctx.startService(i)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
