package com.knox.app.crash

import android.content.Intent
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.knox.app.MainActivity
import com.knox.app.ui.crash.CrashScreen
import com.knox.app.ui.theme.KnoxTheme
import java.io.File

/**
 * Standalone crash page. It runs in its own ":crash" process so it survives the
 * death of the main process, and it touches only the filesystem and Compose.
 */
class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val report = readReport()
        setContent {
            KnoxTheme(darkTheme = true, fontScale = 1f) {
                BackHandler { exitCrash() }
                CrashScreen(
                    report = report,
                    onExit = { exitCrash() },
                    onRestart = { restartApp() },
                )
            }
        }
    }

    /** Renames the pending report to crash_last.txt so it is never shown twice. */
    private fun readReport(): String? = try {
        val pending = File(filesDir, CRASH_PENDING_FILE)
        val last = File(filesDir, CRASH_LAST_FILE)
        if (pending.exists()) {
            if (last.exists()) last.delete()
            if (!pending.renameTo(last)) {
                last.writeText(pending.readText())
                pending.delete()
            }
        }
        if (last.exists()) last.readText() else null
    } catch (t: Throwable) {
        null
    }

    private fun exitCrash() {
        finishAffinity()
        Process.killProcess(Process.myPid())
    }

    private fun restartApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
        Process.killProcess(Process.myPid())
    }
}
