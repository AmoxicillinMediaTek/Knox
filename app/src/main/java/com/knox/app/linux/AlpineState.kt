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
