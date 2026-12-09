package com.knox.app.data.local

import android.content.Context
import android.os.Build
import java.io.File

/** Device and packaged-binary facts for the on-device engine. */
object LocalSupport {

    const val BASELINE_BINARY = "libllama-server.so"
    const val DOTPROD_BINARY = "libllama-server-dotprod.so"

    fun hasArm64(): Boolean = Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }

    fun baselineBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, BASELINE_BINARY)

    fun dotprodBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, DOTPROD_BINARY)

    fun binaryFor(context: Context, dotprod: Boolean): File =
        if (dotprod) dotprodBinary(context) else baselineBinary(context)

    fun supported(context: Context): Boolean =
        hasArm64() && baselineBinary(context).let { it.isFile && it.length() > 0L }

    fun hasDotprodCpu(): Boolean {
        val features = cpuFeatures() ?: return false
        val words = features.lowercase().split(Regex("[\\s,]+")).toSet()
        return "asimddp" in words
    }

    fun cpuFeatures(): String? = runCatching {
        File("/proc/cpuinfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("Features", ignoreCase = true) }
        }
    }.getOrNull()

    fun engineVersion(context: Context): String? = runCatching {
        context.assets.open("llama_cpp_version.txt").bufferedReader().use { it.readText().trim() }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun freeMemoryBytes(context: Context): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return 0L
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.availMem
    }

    fun totalMemoryBytes(context: Context): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return 0L
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }
}
