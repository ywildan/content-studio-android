package io.infomenarik.studio.data

enum class VmPhase {
    IDLE,
    CHECKING,
    STARTING,
    WAITING_ROUTER,
    READY,
    ERROR
}

data class VmState(
    val phase: VmPhase = VmPhase.IDLE,
    val detail: String = ""
)
