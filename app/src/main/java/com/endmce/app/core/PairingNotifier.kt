package com.endmce.app.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.endmce.app.MainActivity
import com.endmce.app.R

/**
 * 无线调试配对通知（带直接回复输入框）：
 * 系统「使用配对码配对设备」弹窗在切走应用后会取消，因此让用户在通知栏里直接输入 6 位配对码
 * 并发送——设置页保持前台、配对服务存活，广播接收器在后台完成配对并回写通知结果。
 */
object PairingNotifier {
    const val CHANNEL_ID = "endmce_adb_pair"
    const val NOTIFY_ID = 0x50414952
    const val KEY_CODE = "pair_code"
    const val ACTION_PAIR = "com.endmce.app.action.ADB_PAIR_REPLY"

    private fun channel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "无线调试配对",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Android/data 访问权限 · 无线调试配对码输入"
            setShowBadge(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun openAppIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            ctx,
            1002,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun build(
        ctx: Context,
        title: String,
        text: String,
        waiting: Boolean,
        alert: Boolean,
    ): android.app.Notification? {
        return try {
            val app = ctx.applicationContext
            channel(app)
            val b = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_pair_notify)
                .setColor(0xFFE6E6E6.toInt())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setOngoing(waiting)
                .setAutoCancel(false)
                .setOnlyAlertOnce(!alert)
                .setContentIntent(openAppIntent(app))
            if (waiting) {
                val replyIntent = Intent(app, PairingReplyReceiver::class.java).setAction(ACTION_PAIR)
                val pi = PendingIntent.getBroadcast(
                    app,
                    1001,
                    replyIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                val remoteInput = RemoteInput.Builder(KEY_CODE)
                    .setLabel("输入 6 位配对码")
                    .build()
                val action = NotificationCompat.Action.Builder(
                    R.drawable.ic_pair_notify,
                    "输入配对码",
                    pi,
                )
                    .addRemoteInput(remoteInput)
                    .setAllowGeneratedReplies(true)
                    .build()
                b.addAction(action)
            }
            b.build()
        } catch (_: Throwable) {
            null
        }
    }

    private fun post(
        ctx: Context,
        title: String,
        text: String,
        waiting: Boolean,
        alert: Boolean,
    ) {
        try {
            val n = build(ctx, title, text, waiting, alert) ?: return
            NotificationManagerCompat.from(ctx.applicationContext).notify(NOTIFY_ID, n)
        } catch (_: Throwable) {
        }
    }

    /** 前台服务用的「正在配对并连接…」通知（与配对通知同 id）。 */
    fun buildBusy(ctx: Context, text: String = "正在配对并连接…"): android.app.Notification {
        return build(ctx, "配对无线调试", text, waiting = false, alert = false)
            ?: android.app.Notification.Builder(ctx.applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_pair_notify)
                .setContentTitle("配对无线调试")
                .setContentText(text)
                .build()
    }

    /** 发送/更新等待输入的配对通知（带通知栏直接回复）。 */
    fun postWaiting(ctx: Context, text: String = "打开系统「无线调试 → 输入配对码配对设备」，然后下拉通知栏在这里输入 6 位配对码并发送") {
        post(ctx, "配对无线调试", text, waiting = true, alert = true)
    }

    fun postBusy(ctx: Context, text: String = "正在配对并连接…") {
        post(ctx, "配对无线调试", text, waiting = false, alert = false)
    }

    fun postDone(ctx: Context, ok: Boolean, text: String) {
        post(
            ctx,
            if (ok) "无线调试已连接" else "无线调试配对失败",
            text,
            waiting = false,
            alert = true,
        )
    }

    fun cancel(ctx: Context) {
        try {
            NotificationManagerCompat.from(ctx.applicationContext).cancel(NOTIFY_ID)
        } catch (_: Throwable) {
        }
    }
}
