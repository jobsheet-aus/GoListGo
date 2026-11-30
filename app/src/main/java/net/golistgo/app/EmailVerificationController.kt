package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Retains the verification target independently of dialog and sharing state. */
internal class EmailVerificationController(
    initialEmail: String?,
    private val persist: (String?) -> Unit
) {
    var pendingEmail by mutableStateOf(initialEmail?.trim()?.takeIf { it.isNotEmpty() })
        private set

    fun awaitCode(email: String) {
        val target = email.trim()
        require(target.isNotEmpty())
        persist(target)
        pendingEmail = target
    }

    fun clear() {
        if (pendingEmail == null) return
        persist(null)
        pendingEmail = null
    }
}
