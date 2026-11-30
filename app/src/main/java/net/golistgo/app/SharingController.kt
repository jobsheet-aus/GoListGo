package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class SharingPhase { IDLE, CONFIRMING, AUTHENTICATING, UPLOADING, FAILED, MANAGING }

/** The selected list is the only list authorised for conversion. */
internal class SharingController {
    var listId by mutableStateOf<String?>(null)
        private set
    var phase by mutableStateOf(SharingPhase.IDLE)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var invitationEmail by mutableStateOf("")
    var sendingInvitation by mutableStateOf(false)
    var managingAccess by mutableStateOf(false)
    val busy: Boolean
        get() = sendingInvitation || managingAccess || phase == SharingPhase.UPLOADING

    fun open(listId: String, local: Boolean) {
        if (busy || this.listId == listId) return
        invitationEmail = ""
        error = null
        this.listId = listId
        phase = if (local) SharingPhase.CONFIRMING else SharingPhase.MANAGING
    }

    fun awaitAuthentication(): Boolean {
        if (phase != SharingPhase.CONFIRMING && phase != SharingPhase.FAILED) return false
        phase = SharingPhase.AUTHENTICATING
        error = null
        return true
    }

    fun beginUpload(): Boolean {
        if (phase !in setOf(SharingPhase.CONFIRMING, SharingPhase.AUTHENTICATING, SharingPhase.FAILED)) return false
        phase = SharingPhase.UPLOADING
        error = null
        return true
    }

    fun converted() {
        check(phase == SharingPhase.UPLOADING)
        phase = SharingPhase.MANAGING
    }

    fun failed(message: String) {
        if (phase == SharingPhase.UPLOADING || phase == SharingPhase.AUTHENTICATING) {
            error = message
            phase = SharingPhase.FAILED
        }
    }

    fun close() {
        if (busy) return
        listId = null
        phase = SharingPhase.IDLE
        error = null
        invitationEmail = ""
    }
}
