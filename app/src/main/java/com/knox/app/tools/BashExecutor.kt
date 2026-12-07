package com.knox.app.tools

import java.io.File

/** Result of running a command through proot. */
data class BashResult(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean,
    val error: String? = null,
)

/** Abstraction over the Alpine/proot shell so tools do not depend on Linux setup. */
interface BashExecutor {
    val ready: Boolean
    suspend fun run(
        workspace: File,
        command: String,
        timeoutSeconds: Int,
        onOutput: (String) -> Unit,
    ): BashResult
}
