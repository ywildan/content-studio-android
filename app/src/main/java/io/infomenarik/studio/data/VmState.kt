package io.infomenarik.studio.data

enum class VmPhase {
    IDLE,
    CHECKING,
    STARTING,
    WAITING_ROUTER,
    READY,
    STOPPING,
    STOPPED,
    PAUSED,
    ERROR
}

data class VmState(
    val phase: VmPhase = VmPhase.IDLE,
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
    val telegramStatus: String? = null
)
