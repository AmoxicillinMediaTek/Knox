package com.knox.app.linux

import com.knox.app.tools.BashExecutor
import com.knox.app.tools.BashResult
import java.io.File

/** Bridges the bash tool to proot, reusing the Alpine install state. */
class AlpineShell(
    private val manager: AlpineManager,
    private val launcher: ProotLauncher,
) : BashExecutor {

    override val ready: Boolean get() = manager.state.value is AlpineState.Ready

    override suspend fun run(
        workspace: File,
        command: String,
        timeoutSeconds: Int,
        onOutput: (String) -> Unit,
    ): BashResult {
        val result = launcher.run(
            workspace = workspace,
            command = command,
            timeoutSeconds = timeoutSeconds,
            noSeccomp = manager.noSeccompEnabled,
            onOutput = onOutput,
        )
        return BashResult(result.exitCode, result.output, result.timedOut, result.error)
    }
}
