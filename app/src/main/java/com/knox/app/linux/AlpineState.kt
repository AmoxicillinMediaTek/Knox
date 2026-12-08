package com.knox.app.linux

/** Lifecycle of the bundled Alpine rootfs. */
sealed interface AlpineState {
    data object NotInstalled : AlpineState
    data class Downloading(val progress: Float) : AlpineState
    data object Extracting : AlpineState
    data object Verifying : AlpineState
    data class Ready(val version: String, val arch: String) : AlpineState
    data class Error(val message: String, val report: String = message) : AlpineState
}

/** Whether apk can reach and update the package repositories on this device. */
enum class ApkPackageManagerStatus {
    NOT_TESTED,
    TESTING,
    WORKING,
    NOT_WORKING;

    val label: String
        get() = when (this) {
            NOT_TESTED -> "Not tested"
            TESTING -> "Testing…"
            WORKING -> "Working"
            NOT_WORKING -> "Not working"
        }
}

/** Result of the last apk self-test, persisted so it survives restarts. */
data class ApkSelfTestResult(
    val status: ApkPackageManagerStatus = ApkPackageManagerStatus.NOT_TESTED,
    val rung: String? = null,
    val timestampMs: Long = 0L,
    val report: String = "",
    val versionCode: Int = 0,
    val apkVersion: String = "",
    /** True when apk works through the apk-tools 2 compatibility shim. */
    val shim: Boolean = false,
)
