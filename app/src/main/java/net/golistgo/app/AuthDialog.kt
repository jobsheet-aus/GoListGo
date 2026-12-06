package net.golistgo.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun AuthDialog(
    emailVerification: EmailVerificationController,
    repository: AuthRepository,
    authState: AuthState,
    profileController: ProfileController,
    onOpenNotificationSettings: () -> Unit,
    onDeleteOnlineAccount: () -> Unit,
    onProfileReady: (newlyAuthenticated: Boolean) -> Unit,
    continueAfterProfile: Boolean = false,
    invitationSignIn: Boolean = false,
    onDismiss: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val displayNameFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    var email by remember {
        mutableStateOf(emailVerification.pendingEmail ?: authState.email.orEmpty())
    }
    var code by remember {
        mutableStateOf("")
    }
    val codeRequested = emailVerification.pendingEmail != null
    var busy by remember {
        mutableStateOf(false)
    }
    var message by remember {
        mutableStateOf<String?>(null)
    }
    val profileState = profileController.state

    val profileMatchesAccount =
        profileState.accountId == authState.userId &&
            repository.currentUserId() == authState.userId

    val profile =
        profileState.profile.takeIf { profileMatchesAccount }

    val profileLoaded =
        profileMatchesAccount &&
            profileState.status in setOf(
                ProfileStatus.REQUIRED,
                ProfileStatus.READY
            )

    val profileBusy =
        authState.isSignedIn &&
            (
                !profileMatchesAccount ||
                    profileState.status ==
                        ProfileStatus.LOADING ||
                    profileState.saving
            )

    var displayName by remember(authState.userId) {
        mutableStateOf("")
    }

    var editingDisplayName by remember(authState.userId) {
        mutableStateOf(false)
    }

    var displayNameEdit by remember(authState.userId) {
        mutableStateOf(TextFieldValue(""))
    }

    var awaitingProfileCompletion by remember {
        mutableStateOf(false)
    }

    var completedAccount by remember {
        mutableStateOf<String?>(null)
    }

    LaunchedEffect(
        authState.initialized,
        authState.userId,
        profileState.status,
        awaitingProfileCompletion,
        continueAfterProfile
    ) {
        val accountId = authState.userId

        if (accountId == null) {
            completedAccount = null
            return@LaunchedEffect
        }

        emailVerification.clear()

        if (profileController.isReady(accountId) &&
            (awaitingProfileCompletion || continueAfterProfile) &&
            completedAccount != accountId
        ) {
            val newlyAuthenticated =
                awaitingProfileCompletion

            completedAccount = accountId
            awaitingProfileCompletion = false

            onProfileReady(newlyAuthenticated)
        }
    }

    fun sendCode() {
        val requestedEmail = email.trim()
        if (busy || requestedEmail.isEmpty()) return
        busy = true
        message = null
        coroutineScope.launch {
            try {
                repository.requestEmailOtp(requestedEmail)
                emailVerification.awaitCode(requestedEmail)
                email = requestedEmail
                code = ""
                message = "Code sent"
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                message = "Could not send code"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && !profileState.saving) onDismiss() },
        title = {
            Text(if (authState.isSignedIn) "Account profile" else if (codeRequested) "Verify email" else "Sign in")
        },
        text = {
            Column {
                if (!authState.initialized) {
                    Text("Loading account")
                } else if (authState.isSignedIn) {
                    if (!profileLoaded) {
                        if (profileBusy) {
                            Text("Loading account profile")
                        } else {
                            TextButton(
                                onClick = {
                                    val accountId =
                                        authState.userId
                                            ?: return@TextButton

                                    coroutineScope.launch {
                                        profileController.refresh(accountId)
                                    }
                                }
                            ) {
                                Text("Retry")
                            }
                        }
                    } else if (
                        profileState.status == ProfileStatus.REQUIRED
                    ) {
                        Text("Choose your display name")

                        Text(
                            "This is how other people will identify you when sharing lists."
                        )

                        authState.email?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = "Display name",
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { value ->
                                if (value.length <= DISPLAY_NAME_MAX_LENGTH) {
                                    displayName = value
                                    message = null
                                }
                            },
                            singleLine = true,
                            enabled = !busy && !profileBusy,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                val accountId =
                                    authState.userId
                                        ?: return@Button

                                message = null

                                coroutineScope.launch {
                                    profileController.save(
                                        accountId,
                                        displayName
                                    )
                                }
                            },

                            enabled =
                                !busy &&
                                    !profileBusy &&
                                    !requiresDisplayName(displayName)
                        ) {
                            Text("Continue")
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = profile!!.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        Text(
                            text = "Email address",
                            style = MaterialTheme.typography.labelMedium,
                            color =
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = authState.email ?: email,
                            style = MaterialTheme.typography.bodyMedium,
                            color =
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(
                                    R.drawable.ic_cloud_connected
                                ),
                                contentDescription = null,
                                tint =
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            Text(
                                text = "Cloud connected",
                                style = MaterialTheme.typography.bodyMedium,
                                color =
                                    MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    val currentName =
                                        profile!!.displayName

                                    displayNameEdit =
                                        TextFieldValue(
                                            text = currentName,
                                            selection =
                                                TextRange(
                                                    0,
                                                    currentName.length
                                                )
                                        )

                                    editingDisplayName = true
                                    message = null
                                }
                            ) {
                                Text("Edit display name")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    HorizontalDivider()

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Notifications",
                        fontWeight = FontWeight.Medium
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        "Manage invitations and sharing alerts in Android"
                    )

                    TextButton(
                        onClick = onOpenNotificationSettings
                    ) {
                        Text("Notification settings")
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    HorizontalDivider()

                    Spacer(modifier = Modifier.height(8.dp))

                    TextButton(
                        onClick = onDeleteOnlineAccount,
                        enabled = !busy && !profileBusy
                    ) {
                        Text(
                            text = "Delete online account",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Text(
                        if (invitationSignIn)
                            "Sign in using the email address that received your invitation"
                        else
                            "Sign in to access your lists online and share them with others"
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        "Local lists on this device continue to work without sign-in"
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Email address",
                        fontWeight = FontWeight.Medium
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    OutlinedTextField(
                        value = email,
                        onValueChange = {
                            email = it
                            message = null
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Next
                        ),
                        enabled = !busy && !profileBusy && !codeRequested,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (!codeRequested) {
                        Text(
                            "We'll email you a 6-digit verification code"
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = { sendCode() },
                            enabled = !busy && !profileBusy && email.isNotBlank()
                        ) {
                            Text("Send code")
                        }

                        TextButton(
                            onClick = {
                                email = email.trim()
                                emailVerification.awaitCode(email)
                                message = null
                            },
                            enabled = !busy && !profileBusy && email.isNotBlank()
                        ) {
                            Text("Enter verification code")
                        }
                    } else {
                        Text("Enter the 6-digit code emailed to you")

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = code,
                            onValueChange = { value ->
                                if (
                                    value.length <= 6 &&
                                    value.all { it.isDigit() }
                                ) {
                                    code = value
                                    message = null
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done
                            ),
                            enabled = !busy && !profileBusy,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                busy = true
                                message = null

                                coroutineScope.launch {
                                    try {
                                        awaitingProfileCompletion = true

                                        repository.verifyEmailOtp(
                                            email = requireNotNull(emailVerification.pendingEmail),
                                            code = code
                                        )

                                        emailVerification.clear()
                                        code = ""
                                        message = null
                                    } catch (error: kotlinx.coroutines.CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        awaitingProfileCompletion = false
                                        message =
                                            "Could not verify code"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled =
                                !busy &&
                                    code.length == 6 &&
                                    code.all { it.isDigit() }
                        ) {
                            Text("Verify")
                        }

                        TextButton(
                            onClick = { sendCode() },
                            enabled = !busy && !profileBusy
                        ) {
                            Text("Resend code")
                        }

                        TextButton(
                            onClick = {
                                code = ""
                                emailVerification.clear()
                                message = null
                            },
                            enabled = !busy && !profileBusy
                        ) {
                            Text("Use a different email address")
                        }
                    }
                }

                val visibleMessage =
                    message ?: profileState.error.takeIf {
                        authState.isSignedIn && profileMatchesAccount
                    }

                visibleMessage?.let {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(it)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy && !profileState.saving
            ) {
                Text("Close")
            }
        }
    )

    if (editingDisplayName && profile != null) {
        AlertDialog(
            onDismissRequest = { if (!busy && !profileBusy) editingDisplayName = false },
            title = { Text("Edit display name") },
            text = {
                Column {
                    LaunchedEffect(Unit) {
                        displayNameFocusRequester.requestFocus()
                        keyboardController?.show()
                    }
                    OutlinedTextField(
                        value = displayNameEdit,
                        onValueChange = { value ->
                            if (value.text.length <= DISPLAY_NAME_MAX_LENGTH) {
                                displayNameEdit = value
                                message = null
                            }
                        },
                        singleLine = true,
                        enabled = !busy && !profileBusy,
                        modifier = Modifier.fillMaxWidth().focusRequester(displayNameFocusRequester)
                    )
                    (message ?: profileState.error)?.let {
                        Text(it)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy &&
                        !profileBusy &&
                        !requiresDisplayName(displayNameEdit.text) &&
                        displayNameEdit.text.trim() != profile?.displayName,
                    onClick = {
                        val accountId =
                            authState.userId
                                ?: return@TextButton

                        message = null

                        coroutineScope.launch {
                            if (profileController.save(
                                    accountId,
                                    displayNameEdit.text
                                )
                            ) {
                                editingDisplayName = false
                                message = "Display name saved"
                            }
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy && !profileBusy,
                    onClick = { editingDisplayName = false; message = null }
                ) { Text("Cancel") }
            }
        )
    }
}
