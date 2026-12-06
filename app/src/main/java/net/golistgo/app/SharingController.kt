package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class SharingPhase {
    IDLE,
    CONFIRMING,
    AUTHENTICATING,
    UPLOADING,
    FAILED,
    MANAGING
}

/**
 * Identity of an individual asynchronous sharing operation.
 * Reference equality distinguishes repeated operations.
 */
internal class SharingOperation(
    val workspace: Any,
    val accountId: String
)

/**
 * Authoritative sharing workspace and operation state.
 *
 * All transitions occur on the main thread.
 * Replacing a workspace invalidates its outstanding operations.
 */
internal class SharingController {

    var listId by mutableStateOf<String?>(null)
        private set

    var workspaceIdentity by mutableStateOf<Any?>(null)
        private set

    var accountId by mutableStateOf<String?>(null)
        private set

    var phase by mutableStateOf(SharingPhase.IDLE)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var invitationEmail by mutableStateOf("")

    var sharedListInfo by mutableStateOf<SharedListInfo?>(null)
        private set

    var sharedListInfoLoading by mutableStateOf(false)
        private set

    var sharedListInfoError by mutableStateOf<String?>(null)
        private set

    var sharingFeedback by mutableStateOf<FeedbackMessage?>(null)
        private set

    var sharingReloadGeneration by mutableStateOf(0)
        private set

    private var loadOperation by
        mutableStateOf<SharingOperation?>(null)

    private var mutationOperation by
        mutableStateOf<SharingOperation?>(null)

    private var conversionOperation by
        mutableStateOf<SharingOperation?>(null)

    val busy: Boolean
        get() = mutationOperation != null ||
            conversionOperation != null

    private fun resetPresentation() {
        loadOperation = null
        mutationOperation = null
        conversionOperation = null

        sharedListInfo = null
        sharedListInfoLoading = false
        sharedListInfoError = null
        sharingFeedback = null
        sharingReloadGeneration = 0
        invitationEmail = ""
    }

    private fun clearWorkspace() {
        resetPresentation()
        workspaceIdentity = null
        listId = null
        phase = SharingPhase.IDLE
        error = null
    }

    fun updateAccount(newAccountId: String?) {
        if (accountId == newAccountId) return

        // A signed-out local conversion explicitly awaiting
        // authentication may continue after successful sign-in.
        val continueAuthentication =
            accountId == null &&
                newAccountId != null &&
                phase == SharingPhase.AUTHENTICATING

        if (!continueAuthentication) {
            clearWorkspace()
        }

        accountId = newAccountId
    }

    fun open(
        listId: String,
        local: Boolean,
        accountId: String?
    ) {
        updateAccount(accountId)

        if (!local && accountId == null) return

        if (busy || this.listId == listId) return

        clearWorkspace()

        this.listId = listId
        workspaceIdentity = Any()

        phase = if (local) {
            SharingPhase.CONFIRMING
        } else {
            SharingPhase.MANAGING
        }
    }

    fun isWorkspace(
        identity: Any?,
        expectedAccountId: String?
    ): Boolean =
        identity != null &&
            workspaceIdentity === identity &&
            accountId == expectedAccountId

    private fun newOperation(
        expectedAccountId: String
    ): SharingOperation? {
        val identity = workspaceIdentity ?: return null

        if (accountId != expectedAccountId) return null

        return SharingOperation(
            identity,
            expectedAccountId
        )
    }

    private fun belongsToWorkspace(
        operation: SharingOperation
    ): Boolean =
        isWorkspace(
            operation.workspace,
            operation.accountId
        )

    fun awaitAuthentication(): Boolean {
        if (phase != SharingPhase.CONFIRMING &&
            phase != SharingPhase.FAILED
        ) return false

        phase = SharingPhase.AUTHENTICATING
        error = null

        return true
    }

    fun beginUpload(
        expectedAccountId: String
    ): SharingOperation? {
        if (busy || phase !in setOf(
                SharingPhase.CONFIRMING,
                SharingPhase.AUTHENTICATING,
                SharingPhase.FAILED
            )
        ) return null

        val operation =
            newOperation(expectedAccountId) ?: return null

        conversionOperation = operation
        phase = SharingPhase.UPLOADING
        error = null

        return operation
    }

    fun isConversionCurrent(
        operation: SharingOperation
    ): Boolean =
        belongsToWorkspace(operation) &&
            conversionOperation === operation &&
            phase == SharingPhase.UPLOADING

    fun converted(
        operation: SharingOperation
    ): Boolean {
        if (!isConversionCurrent(operation)) return false

        conversionOperation = null
        phase = SharingPhase.MANAGING
        sharedListInfoLoading = true

        return true
    }

    fun failConversion(
        operation: SharingOperation,
        message: String
    ) {
        if (!isConversionCurrent(operation)) return

        conversionOperation = null
        error = message
        phase = SharingPhase.FAILED
    }

    fun failAuthentication(
        identity: Any?,
        expectedAccountId: String?,
        message: String
    ) {
        if (!isWorkspace(identity, expectedAccountId) ||
            phase != SharingPhase.AUTHENTICATING
        ) return

        error = message
        phase = SharingPhase.FAILED
    }

    fun requestReload(expectedListId: String) {
        if (listId != expectedListId ||
            phase != SharingPhase.MANAGING ||
            busy
        ) return

        loadOperation = null
        sharedListInfoLoading = true
        sharingReloadGeneration += 1
    }

    fun beginLoad(
        expectedAccountId: String
    ): SharingOperation? {
        if (phase != SharingPhase.MANAGING || busy) {
            return null
        }

        val operation =
            newOperation(expectedAccountId) ?: return null

        loadOperation = operation
        sharedListInfoLoading = true
        sharedListInfoError = null

        return operation
    }

    private fun isLoadCurrent(
        operation: SharingOperation
    ): Boolean =
        belongsToWorkspace(operation) &&
            loadOperation === operation

    fun loaded(
        operation: SharingOperation,
        result: SharedListInfo
    ) {
        if (!isLoadCurrent(operation)) return

        sharedListInfo = result
        sharedListInfoError = null
    }

    fun loadFailed(
        operation: SharingOperation,
        message: String
    ) {
        if (!isLoadCurrent(operation)) return

        sharedListInfoError = message
    }

    fun finishLoad(operation: SharingOperation) {
        if (!isLoadCurrent(operation)) return

        loadOperation = null
        sharedListInfoLoading = false
    }

    fun beginMutation(
        expectedAccountId: String
    ): SharingOperation? {
        if (phase != SharingPhase.MANAGING ||
            busy ||
            sharedListInfoLoading ||
            sharedListInfoError != null ||
            sharedListInfo == null
        ) return null

        val operation =
            newOperation(expectedAccountId) ?: return null

        mutationOperation = operation
        sharingFeedback = null

        return operation
    }

    fun isMutationCurrent(
        operation: SharingOperation
    ): Boolean =
        belongsToWorkspace(operation) &&
            mutationOperation === operation

    fun mutationFeedback(
        operation: SharingOperation,
        result: FeedbackMessage,
        clearEmail: Boolean = false
    ) {
        if (!isMutationCurrent(operation)) return

        sharingFeedback = result

        if (clearEmail) {
            invitationEmail = ""
        }
    }

    fun finishMutation(operation: SharingOperation) {
        if (!isMutationCurrent(operation)) return

        // Require authoritative information before another
        // access mutation can be performed.
        sharedListInfoLoading = true
        sharingReloadGeneration += 1
        mutationOperation = null
    }

    fun close() {
        if (busy) return

        clearWorkspace()
    }

    fun invalidate() {
        clearWorkspace()
    }
}
