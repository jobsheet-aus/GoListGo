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
    profileRepository: ProfileRepository,
    onOpenNotificationSettings: () -> Unit,
    onDeleteOnlineAccount: () -> Unit,
    onSignedIn: () -> Unit,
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
    var profile by remember {
        mutableStateOf<Profile?>(null)
    }
    var profileLoaded by remember {
        mutableStateOf(false)
    }
    var displayName by remember {
        mutableStateOf("")
    }
    var editingDisplayName by remember {
        mutableStateOf(false)
    }
    var displayNameEdit by remember {
        mutableStateOf(TextFieldValue(""))
    }
    LaunchedEffect(
        authState.initialized,
        authState.userId
    ) {
        if (!authState.initialized) {
            return@LaunchedEffect
        }

        if (!authState.isSignedIn) {
            profile = null
            profileLoaded = false
            displayName = ""
        } else {
            emailVerification.clear()
            busy = true
            message = null

            try {
                profile = profileRepository.loadOrCreateMyProfile()
                displayName = profile?.displayName ?: ""
                profileLoaded = true
            } catch (error: Exception) {
                message =
                    "Could not load online account details"
            } finally {
                busy = false
            }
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
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(if (authState.isSignedIn) "Account profile" else if (codeRequested) "Verify email" else "Sign in")
        },
        text = {
            Column {
                if (!authState.initialized) {
                    Text("Loading account")
                } else if (authState.isSignedIn) {
                    if (!profileLoaded) {
                        Text("Loading account profile")
                    } else if (profile == null) {
                        Text("What should we call you?")

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = "Display name",
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { value ->
                                if (value.length <= 50) {
                                    displayName = value
                                    message = null
                                }
                            },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                busy = true
                                message = null

                                coroutineScope.launch {
                                    try {
                                        profile =
                                            profileRepository.saveMyDisplayName(
                                                displayName
                                            )
                                        displayName =
                                            profile?.displayName ?: displayName
                                    } catch (error: Exception) {
                                        message =
                                            "Could not save display name"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled =
                                !busy &&
                                    displayName.trim().isNotEmpty()
                        ) {
                            Text("Save")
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
                        enabled = !busy
                    ) {
                        Text(
                            text = "Delete online account",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Text("Sign in to access your lists online and share them with others")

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
                        enabled = !busy && !codeRequested,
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
                            enabled = !busy && email.isNotBlank()
                        ) {
                            Text("Send code")
                        }

                        TextButton(
                            onClick = {
                                email = email.trim()
                                emailVerification.awaitCode(email)
                                message = null
                            },
                            enabled = !busy && email.isNotBlank()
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
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Button(
                            onClick = {
                                busy = true
                                message = null

                                coroutineScope.launch {
                                    try {
                                        repository.verifyEmailOtp(
                                            email = requireNotNull(emailVerification.pendingEmail),
                                            code = code
                                        )

                                        emailVerification.clear()
                                        code = ""
                                        onSignedIn()
                                        message = null
                                    } catch (error: kotlinx.coroutines.CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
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
                            enabled = !busy
                        ) {
                            Text("Resend code")
                        }

                        TextButton(
                            onClick = {
                                code = ""
                                emailVerification.clear()
                                message = null
                            },
                            enabled = !busy
                        ) {
                            Text("Use a different email address")
                        }
                    }
                }

                message?.let {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(it)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy
            ) {
                Text("Close")
            }
        }
    )

    if (editingDisplayName && profile != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) editingDisplayName = false },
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
                            if (value.text.length <= 50) {
                                displayNameEdit = value
                                message = null
                            }
                        },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().focusRequester(displayNameFocusRequester)
                    )
                    message?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && displayNameEdit.text.trim().isNotEmpty(),
                    onClick = {
                        busy = true
                        message = null
                        coroutineScope.launch {
                            try {
                                profile = profileRepository.saveMyDisplayName(displayNameEdit.text)
                                displayName = profile?.displayName ?: displayName
                                editingDisplayName = false
                            } catch (error: kotlinx.coroutines.CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                message = "Could not save display name"
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { editingDisplayName = false; message = null }
                ) { Text("Cancel") }
            }
        )
    }
}
