package com.knox.app.crash

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds a plain-text crash report from an uncaught exception. */
object CrashReport {

    private const val MAX_LENGTH = 100_000

    fun build(context: Context, thread: Thread, throwable: Throwable): String {
        val versionName: String
        val versionCode: Long
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            versionName = info.versionName ?: "?"
            versionCode = PackageInfoCompat.getLongVersionCode(info)
        } catch (t: Throwable) {
            versionName = "?"
            versionCode = 0L
        }

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val builder = StringBuilder()
        builder.append("App: Knox ").append(versionName).append(" (").append(versionCode).append(")\n")
        builder.append("Time: ").append(time).append('\n')
        builder.append("Android: ").append(Build.VERSION.RELEASE)
            .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
        builder.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        builder.append("Thread: ").append(thread.name).append('\n')
        builder.append('\n')
        builder.append(throwable.stackTraceToString())
        return builder.toString().take(MAX_LENGTH)
    }
}
