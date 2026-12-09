package com.knox.app.data.local

import com.knox.app.data.db.LocalModelEntity
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.prefs.ModelSetting
import com.knox.app.data.prefs.ToolsMode

data class ToolDecision(val enabled: Boolean, val reason: String)

/** Single decision point for enabling tools on local and remote models. */
object ToolsPolicy {
    fun resolve(model: ModelEntity?, local: LocalModelEntity?, setting: ModelSetting, templateHasTools: Boolean? = null): ToolDecision {
        if (setting.tools == ToolsMode.ON) return ToolDecision(true, "Forced on in Model Options")
        if (setting.tools == ToolsMode.OFF) return ToolDecision(false, "Turned off in Model Options")
        if (local != null) {
            val detected = InstructDetector.detect(
                local.generalName.ifBlank { local.displayName },
                local.fileName,
                local.hasChatTemplate,
            )
            if (!detected.isInstruct) return ToolDecision(false, detected.reason)
            if (templateHasTools == false) return ToolDecision(false, "The chat template has no tool support")
            return ToolDecision(true, "Instruction-tuned")
        }
        val detected = InstructDetector.detect(model?.modelId.orEmpty())
        return ToolDecision(detected.isInstruct, if (detected.isInstruct) "Instruction-tuned" else detected.reason)
    }
}
