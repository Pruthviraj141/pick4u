package com.pruthviraj.callassistant

internal enum class AssistantStage {
    IDLE, ELIGIBILITY_CHECK, ANSWERING, GREETING, CONSENT, LISTENING, PROCESSING,
    CONFIRMATION, COMPLETED, CANCELLED, FAILED, MANUAL_HANDLING,
}

/** Cellular stages require proof of both audio directions and a working consent transport. */
internal class AssistantSession {
    var stage = AssistantStage.IDLE
        private set

    fun startCellular(requested: Boolean, eligible: Boolean, media: CellularMedia) {
        move(AssistantStage.ELIGIBILITY_CHECK)
        move(if (requested && eligible && media.canAnswerWithAi) AssistantStage.ANSWERING
            else AssistantStage.MANUAL_HANDLING)
    }

    fun startImport() {
        move(AssistantStage.CONSENT)
        move(AssistantStage.PROCESSING)
    }

    fun move(next: AssistantStage) {
        val allowed = when (stage) {
            AssistantStage.IDLE -> setOf(AssistantStage.ELIGIBILITY_CHECK, AssistantStage.CONSENT)
            AssistantStage.ELIGIBILITY_CHECK -> setOf(AssistantStage.ANSWERING, AssistantStage.MANUAL_HANDLING)
            AssistantStage.ANSWERING -> setOf(AssistantStage.GREETING)
            AssistantStage.GREETING -> setOf(AssistantStage.CONSENT)
            AssistantStage.CONSENT -> setOf(AssistantStage.LISTENING, AssistantStage.PROCESSING, AssistantStage.MANUAL_HANDLING)
            AssistantStage.LISTENING -> setOf(AssistantStage.PROCESSING)
            AssistantStage.PROCESSING -> setOf(AssistantStage.CONFIRMATION, AssistantStage.COMPLETED)
            AssistantStage.CONFIRMATION -> setOf(AssistantStage.COMPLETED)
            else -> error("Assistant session has finished")
        }
        check(next in allowed || next == AssistantStage.FAILED || next == AssistantStage.CANCELLED)
        stage = next
    }
}
