package net.golistgo.app

import android.app.Activity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun SharingScreen(
    list: ListEntity,
    authState: AuthState,
    busy: Boolean,
    info: SharedListInfo?,
    sharedListInfoLoading: Boolean,
    sharedListInfoError: String?,
    invitationEmail: String,
    onEmailChange: (String) -> Unit,
    onClose: () -> Unit,
    onReload: () -> Unit,
    onSendInvitation: () -> Unit,
    onResendInvitation: (String) -> Unit,
    feedback: FeedbackMessage?,
    onCancelInvitation: (String) -> Unit,
    onRemoveMember: (String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isOwner = list.onlineState == "ONLINE_OWNER"
    var currentTime by remember { mutableStateOf(Instant.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = Instant.now()
            delay(60_000)
        }
    }
    var pendingCancellation by remember(list.id, authState.userId) { mutableStateOf<SentInvitationSummary?>(null) }
    var pendingRemoval by remember(list.id, authState.userId) { mutableStateOf<SharedListMember?>(null) }
    val canManage = isOwner && authState.isSignedIn && !busy &&
        !sharedListInfoLoading && sharedListInfoError == null && info != null
    pendingCancellation?.let { invitation ->
        AlertDialog(
            onDismissRequest = { pendingCancellation = null },
            title = { Text("Cancel invitation") },
            text = { Text("Cancel the invitation to ${invitation.invitedEmail}? They will no longer be able to accept it.") },
            confirmButton = { TextButton(enabled = canManage, onClick = {
                pendingCancellation = null
                onCancelInvitation(invitation.id)
            }) { Text("Cancel invitation") } },
            dismissButton = { TextButton(onClick = { pendingCancellation = null }) { Text("Keep invitation") } }
        )
    }
    pendingRemoval?.let { member ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Remove member") },
            text = { Text("Remove ${member.displayName}'s access to this list?") },
            confirmButton = { TextButton(enabled = canManage, onClick = {
                pendingRemoval = null
                onRemoveMember(member.userId)
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Keep member") } }
        )
    }
    val email = invitationEmail.trim().lowercase()
    val duplicateMember = info?.members?.any {
        it.email?.trim()?.equals(email, ignoreCase = true) == true
    } == true
    val duplicatePending = info?.pendingInvitations?.any {
        !it.isExpired(currentTime) &&
            it.invitedEmail.trim().equals(email, ignoreCase = true)
    } == true
    val duplicateSelf = authState.email?.trim()
        ?.equals(email, ignoreCase = true) == true
    val duplicateError = when {
        email.isEmpty() -> null
        duplicateSelf -> "You cannot invite yourself"
        duplicateMember -> "This user already has access"
        duplicatePending -> "An invitation is already pending"
        else -> null
    }

    val shareActivity = context as? Activity
    DisposableEffect(shareActivity) {
        shareActivity?.let { activity ->
            WindowInsetsControllerCompat(
                activity.window, activity.window.decorView
            ).isAppearanceLightStatusBars = true
        }
        onDispose {
            shareActivity?.let { activity ->
                WindowInsetsControllerCompat(
                    activity.window, activity.window.decorView
                ).isAppearanceLightStatusBars = false
            }
        }
    }
    val invitationActionRequester = remember { BringIntoViewRequester() }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.IconButton(
                    enabled = !busy,
                    onClick = {
                        onClose()
                    }
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_share_back),
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        list.name,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    Text(
                        "Share this list",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_share_cloud),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("Available online", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                feedback?.let {
                    Feedback(it)
                    Spacer(Modifier.height(16.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "People with access",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        enabled = !busy && !sharedListInfoLoading,
                        onClick = onReload
                    ) {
                        Text(
                            if (sharedListInfoLoading)
                                "Refreshing"
                            else
                                "Refresh"
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                when {
                    !authState.isSignedIn -> Text("Sign in to view sharing details")
                    sharedListInfoLoading && info == null -> Text("Loading members")
                    sharedListInfoError != null && info == null -> {
                        Feedback(
                            FeedbackMessage(
                                sharedListInfoError,
                                FeedbackSeverity.ERROR
                            )
                        )
                        TextButton(onClick = onReload) {
                            Text("Retry")
                        }
                    }
                    info != null -> {
                        sharedListInfoError?.let {
                            Feedback(
                                FeedbackMessage(
                                    it,
                                    FeedbackSeverity.ERROR
                                )
                            )
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                        ) {
                            info.members.forEach { member ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                member.displayName,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                if (member.role == "owner") "Owner" else "Member",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        member.email?.let { memberEmail ->
                                            Text(
                                                memberEmail,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (isOwner && member.role == "member" && member.userId != authState.userId) {
                                        TextButton(enabled = canManage, onClick = { pendingRemoval = member }) {
                                            Text("Remove")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (isOwner && info != null) {
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "Pending invitations",
                        fontWeight = FontWeight.SemiBold
                    )

                    if (info.pendingInvitations.isEmpty()) {
                        Text(
                            "No pending invitations",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    }

                    info.pendingInvitations.forEach { pending ->
                        val expired = pending.isExpired(currentTime)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme
                                        .outlineVariant.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .padding(12.dp)
                        ) {
                            Text(
                                pending.invitedEmail,
                                fontWeight = FontWeight.Medium
                            )

                            Text(
                                when {
                                    expired -> "Expired"
                                    pending.emailStatus ==
                                        InvitationEmailStatus.ACCEPTED ->
                                        "Awaiting acceptance"
                                    else -> "Email submission unconfirmed"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )

                            Text(
                                "Expires " + formatInvitationDate(pending.expiresAt),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                if (!expired) {
                                    TextButton(
                                        enabled = canManage,
                                        onClick = {
                                            onResendInvitation(pending.id)
                                        }
                                    ) {
                                        Text("Resend")
                                    }
                                }

                                TextButton(
                                    enabled = canManage,
                                    onClick = {
                                        pendingCancellation = pending
                                    }
                                ) {
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                }
                if (isOwner && authState.isSignedIn) {
                    Spacer(Modifier.height(24.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(20.dp))
                    Text("Invite someone", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = invitationEmail,
                        onValueChange = {
                            if (it.length <= 254) onEmailChange(it)
                        },
                        label = { Text("Email address") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            imeAction = ImeAction.Done
                        ),
                        isError = duplicateError != null,
                        supportingText = {
                            if (duplicateError != null) Text(duplicateError)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focus ->
                                if (focus.isFocused) {
                                    coroutineScope.launch {
                                        delay(350)
                                        invitationActionRequester.bringIntoView()
                                    }
                                }
                            }
                    )
                    Spacer(Modifier.height(8.dp))
                    if (authState.isSignedIn && isOwner) {
                        Button(
                            modifier = Modifier
                                .align(Alignment.End)
                                .bringIntoViewRequester(invitationActionRequester),
                            enabled = !busy && email.isNotBlank() &&
                                email.contains('@') &&
                                email.substringAfter('@').contains('.') &&
                                duplicateError == null &&
                                !sharedListInfoLoading &&
                                sharedListInfoError == null && info != null,
                            onClick = {
                                onSendInvitation()
                            }
                        ) { Text("Send invitation") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OnlineAvailabilityDialog(
    list: ListEntity,
    phase: SharingPhase,
    error: String?,
    authReady: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val waiting = phase == SharingPhase.UPLOADING || phase == SharingPhase.AUTHENTICATING
    AlertDialog(
        onDismissRequest = { if (!waiting) onCancel() },
        title = { Text("Share list") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(list.name, fontWeight = FontWeight.Medium)
                when (phase) {
                    SharingPhase.UPLOADING -> {
                        Text("Making list available online")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    SharingPhase.AUTHENTICATING -> {
                        Text("Preparing your online account")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    SharingPhase.FAILED -> Text(error ?: "Could not make list available online")
                    else -> Text("Make this list available online so you can access it from your other devices and optionally share it with other people.")
                }
            }
        },
        confirmButton = {
            if (!waiting) TextButton(onClick = onConfirm, enabled = authReady) {
                Text(if (phase == SharingPhase.FAILED) "Retry" else "Make available online")
            }
        },
        dismissButton = {
            if (!waiting) TextButton(onClick = onCancel) { Text("Cancel") }
        }
    )
}


internal fun formatInvitationDate(value: String): String =
    Instant.parse(value)
        .atZone(ZoneId.systemDefault())
        .format(
            DateTimeFormatter.ofPattern(
                "d MMM yyyy",
                Locale.forLanguageTag("en-AU")
            )
        )
