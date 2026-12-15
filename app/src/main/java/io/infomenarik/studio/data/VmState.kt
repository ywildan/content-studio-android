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
