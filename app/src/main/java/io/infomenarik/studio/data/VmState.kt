package io.infomenarik.studio.data

enum class RouterPhase {
    IDLE,
    CHECKING,
    READY,
    ERROR
}

data class RouterState(
    val phase: RouterPhase = RouterPhase.IDLE,
    val detail: String = ""
)

data class AutoFlowState(
    val projectId: String,
    val title: String,
    val step: Int,
    val label: String,
    val running: Boolean,
    val error: String? = null,
    val arenaLink: String = "",
    val arenaSendText: String = "",
    val telegramStatus: String? = null,
    val agyJobId: String = "",
    val agyJobStatus: String = "",
    val videoFormat: String = "short"
)
