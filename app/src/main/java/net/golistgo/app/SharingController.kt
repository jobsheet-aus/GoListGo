package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Owns the selected sharing session and its transient operation state. */
internal class SharingController {
    var listId by mutableStateOf<String?>(null)
        private set
    var invitationEmail by mutableStateOf("")
    var sendingInvitation by mutableStateOf(false)
    var makingOnlineListId by mutableStateOf<String?>(null)
    val busy: Boolean
        get() = sendingInvitation || makingOnlineListId != null

    fun open(listId: String) {
        if (busy || this.listId == listId) return
        invitationEmail = ""
        this.listId = listId
    }

    fun close() {
        if (busy) return
        listId = null
        invitationEmail = ""
    }
}
