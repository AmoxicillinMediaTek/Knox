package com.knox.app.util

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast

fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

fun Context.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

fun Context.copyToClipboard(text: String, label: String = "Knox") {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun Context.shareText(text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val activity = findActivity()
    if (activity != null) {
        activity.startActivity(Intent.createChooser(intent, "Share"))
    } else {
        startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Formats a duration in milliseconds as "0.4s" / "12s". */
fun formatSeconds(millis: Long): String {
    val seconds = millis / 1000.0
    return if (seconds < 10) {
        String.format(java.util.Locale.US, "%.1fs", seconds)
    } else {
        "${seconds.toLong()}s"
    }
}