package com.endmce.app

import android.app.Application
import android.content.Context
import android.os.Build
import com.endmce.app.core.PrivilegedFs
import io.github.muntashirakon.adb.PRNGFixes
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Application entry:
 *  - 暴露隐藏 API（system Conscrypt / sun-security）供内置无线调试 ADB 客户端建立 TLS 连接；
 *  - 初始化 PrivilegedFs（Android/data 访问：Shizuku / Root / 无线调试 ADB）。
 */
class EndmceApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("L")
            } catch (_: Throwable) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            PRNGFixes.apply()
        } catch (_: Throwable) {
        }
        PrivilegedFs.attachContext(this)
    }
}
