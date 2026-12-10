package net.golistgo.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import net.golistgo.app.ui.theme.GoListGoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal class SharingNotificationRoute(
    val eventType: String,
    val recipientUserId: String,
    val listId: String,
    val invitationId: String?
)

class MainActivity : ComponentActivity() {
    private lateinit var invitationNavigation:
        InvitationNavigationController

    private var foregroundResumeSignal by mutableStateOf(0)

    private var sharingNotificationRoute by
        mutableStateOf<SharingNotificationRoute?>(
            null,
            androidx.compose.runtime.neverEqualPolicy()
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        SharingNotificationManager(
            applicationContext
        ).createChannel()

        val restoredNavigation =
            savedInstanceState?.getBundle("invitation_navigation")

        invitationNavigation = InvitationNavigationController(
            restoreInvitationNavigation(restoredNavigation)
        )

        if (restoredNavigation != null) {
            sharingNotificationRoute =
                restoreNotificationRoute(
                    savedInstanceState.getBundle("notification_route")
                )
        } else {
            handleInvitationLinkIntent(intent)
            handleSharingNotificationIntent(intent)
        }

        setContent {
            GoListGoTheme {
                GoListGoApp(
                    invitationNavigation = invitationNavigation,
                    foregroundResumeSignal = foregroundResumeSignal,
                    sharingNotificationRoute = sharingNotificationRoute,
                    onConsumeNotificationRoute = {
                        sharingNotificationRoute = null
                    }
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBundle(
            "invitation_navigation",
            saveInvitationNavigation(invitationNavigation.state)
        )

        outState.putBundle(
            "notification_route",
            saveNotificationRoute(sharingNotificationRoute)
        )

        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        foregroundResumeSignal += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleInvitationLinkIntent(intent)
        handleSharingNotificationIntent(intent)
    }

    private fun handleSharingNotificationIntent(
        intent: Intent
    ) {
        val eventType =
            intent.getStringExtra(
                SharingNotificationManager.EXTRA_EVENT_TYPE
            )
                ?.trim()
                .orEmpty()

        if (
            eventType !=
                SharingNotificationManager.EVENT_LIST_INVITATION &&
            eventType !=
                SharingNotificationManager.EVENT_INVITATION_ACCEPTED &&
            eventType !=
                SharingNotificationManager.EVENT_INVITATION_DECLINED &&
            eventType !=
                SharingNotificationManager.EVENT_LIST_UPDATED
        ) {
            return
        }

        val recipientUserId =
            intent.getStringExtra(
                SharingNotificationManager.EXTRA_RECIPIENT_USER_ID
            )
                ?.trim()
                .orEmpty()

        val listId =
            intent.getStringExtra(
                SharingNotificationManager.EXTRA_LIST_ID
            )
                ?.trim()
                .orEmpty()

        if (
            recipientUserId.isEmpty() ||
            listId.isEmpty()
        ) {
            Log.w(
                "GoListGoPush",
                "Ignoring incomplete notification route"
            )
            return
        }

        val invitationId =
            intent.getStringExtra(
                SharingNotificationManager.EXTRA_INVITATION_ID
            )
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        if (
            eventType ==
                SharingNotificationManager.EVENT_LIST_INVITATION &&
            invitationId == null
        ) {
            Log.w(
                "GoListGoPush",
                "Ignoring invitation route without invitation ID"
            )
            return
        }

        sharingNotificationRoute =
            SharingNotificationRoute(
                eventType = eventType,
                recipientUserId = recipientUserId,
                listId = listId,
                invitationId = invitationId
            )

    }

    private fun handleInvitationLinkIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return

        val link = readInvitationLink(intent.dataString)
            ?: return

        sharingNotificationRoute = null
        invitationNavigation.receiveEmailLink(link)
    }
}

@Composable
private fun GoListGoApp(
    invitationNavigation: InvitationNavigationController,
    foregroundResumeSignal: Int,
    sharingNotificationRoute: SharingNotificationRoute?,
    onConsumeNotificationRoute: () -> Unit
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val sharingNotificationManager = remember {
        SharingNotificationManager(applicationContext)
    }
    val store = remember { GoListGoStore(applicationContext) }
    val emailVerification = remember(store) {
        EmailVerificationController(
            store.loadPendingVerificationEmail(),
            store::savePendingVerificationEmail
        )
    }
    val clientInstanceId = remember {
        store.loadOrCreateClientInstanceId()
    }
    val authRepository = remember { AuthRepository() }
    val pushDeviceRepository = remember { PushDeviceRepository() }
    val pushOutboxRepository = remember { PushOutboxRepository() }
    val profileRepository = remember { ProfileRepository() }

    val profileController = remember(
        profileRepository,
        authRepository
    ) {
        ProfileController(
            loadProfile = { accountId ->
                profileRepository.loadMyProfile(accountId)
            },
            saveDisplayName = { accountId, name ->
                profileRepository.saveMyDisplayName(name, accountId)
            },
            currentAccountId = authRepository::currentUserId
        )
    }
    val sharingRepository = remember {
        SharingRepository(profileRepository)
    }
    val listSyncRepository = remember { ListSyncRepository() }
    val database = remember(applicationContext) {
        DatabaseProvider.get(applicationContext)
    }

    val dao = remember(database) { database.dao() }

    val itemPersistence = remember(
        dao,
        authRepository,
        store
    ) {
        ItemPersistence(
            dao,
            authRepository,
            store
        )
    }

    val reorderCoordinator = remember(
        dao,
        listSyncRepository,
        authRepository,
        clientInstanceId
    ) {
        ReorderCoordinator(
            dao,
            listSyncRepository,
            authRepository,
            clientInstanceId
        )
    }

    val itemOperationSender = remember(
        dao,
        listSyncRepository,
        authRepository,
        store,
        clientInstanceId
    ) {
        ItemOperationSender(
            dao,
            listSyncRepository,
            authRepository,
            store,
            clientInstanceId
        )
    }

    val onlineSyncCoordinator = remember(
        dao,
        itemOperationSender,
        reorderCoordinator,
        listSyncRepository,
        authRepository,
        store
    ) {
        OnlineSyncCoordinator(
            dao,
            itemOperationSender,
            reorderCoordinator,
            listSyncRepository,
            authRepository,
            store
        )
    }

    val listWorkspace = remember(
        dao,
        listSyncRepository,
        authRepository,
        store
    ) {
        ListWorkspace(
            dao,
            listSyncRepository,
            authRepository,
            store
        )
    }

    val lists = listWorkspace.lists
    val itemsByList = listWorkspace.itemsByList

    val pagerState = rememberPagerState(
        pageCount = { lists.size }
    )
    val activeListRestored = listWorkspace.activeListRestored
    val onlineDiscoveryGeneration =
        listWorkspace.onlineDiscoveryGeneration
    val authState by authRepository.authState.collectAsState(
        initial = AuthState()
    )
    LaunchedEffect(authState.initialized, authState.userId) {
        if (authState.initialized) {
            val accountId = authState.userId

            profileController.updateAccount(accountId)

            if (accountId != null) {
                profileController.refresh(accountId)
            }
        }
    }

    val invitationRepository = remember { InvitationRepository() }
    val invitationController = remember(authState.userId) {
        InvitationController(
            authState.userId,
            invitationRepository,
            authRepository::currentUserId
        )
    }

    DisposableEffect(invitationController) {
        onDispose {
            invitationController.invalidate()
        }
    }

    val invitationNavigationState = invitationNavigation.state
    val invitationWorkspace = invitationNavigationState.workspace
    val emailInvitationLink = invitationNavigationState.emailLink

    LaunchedEffect(authState.initialized, authState.userId) {
        if (authState.initialized) {
            invitationNavigation.updateAccount(authState.userId)
        }
    }

    var showNotificationPermissionExplanation by remember {
        mutableStateOf(false)
    }

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) {
            showNotificationPermissionExplanation = false
        }

    fun offerNotificationPermission() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            showNotificationPermissionExplanation = true
        }
    }

    suspend fun rebuildVisibleLists(
        accountId: String?,
        preservedListId: String? = null
    ) {
        listWorkspace.rebuildVisibleLists(
            accountId = accountId,
            preservedListId = preservedListId,
            currentPage = { pagerState.currentPage },
            onSelectPage = { pagerState.requestScrollToPage(it) }
        )
    }

    suspend fun refreshVisibleListSet(
        preservedListId: String?
    ) {
        val accountId = authRepository.currentUserId()

        onlineSyncCoordinator.request(accountId)

        listWorkspace.refreshVisibleListSet(
            preservedListId = preservedListId,
            currentPage = { pagerState.currentPage },
            onSelectPage = { pagerState.requestScrollToPage(it) }
        )
    }

    suspend fun reconcileAccountAccess(
        accountId: String
    ) {
        onlineSyncCoordinator.request(accountId)

        listWorkspace.reconcileAccountAccess(
            accountId = accountId,
            currentPage = { pagerState.currentPage },
            onSelectPage = { pagerState.requestScrollToPage(it) }
        )
    }

    LaunchedEffect(
        invitationController,
        authState.initialized,
        foregroundResumeSignal,
        onlineDiscoveryGeneration,
        invitationWorkspace == InvitationWorkspace.PENDING
    ) {
        if (authState.initialized && authState.isSignedIn) {
            invitationController.refreshInvitations()
        }
    }

    LaunchedEffect(
        invitationController,
        invitationWorkspace,
        foregroundResumeSignal,
        onlineDiscoveryGeneration
    ) {
        if (invitationWorkspace == InvitationWorkspace.BLOCKED) {
            invitationController.refreshBlockedSenders()
        }
    }

    val accountCoordinator = remember(
        dao,
        authRepository,
        pushDeviceRepository,
        store,
        clientInstanceId
    ) {
        AccountCoordinator(
            dao,
            authRepository,
            pushDeviceRepository,
            store,
            clientInstanceId
        )
    }

    LaunchedEffect(database) {
        LegacyDataImporter(
            store = store,
            dao = dao
        ).importIfNeeded()

        authRepository.awaitSessionInitialization()

        accountCoordinator.recoverDeletedAccounts()

        listWorkspace.restore(
            authRepository.currentUserId()
        ) { index ->
            pagerState.requestScrollToPage(index)
        }
    }

    LaunchedEffect(
        accountCoordinator,
        activeListRestored,
        authState.initialized,
        authState.userId
    ) {
        if (!activeListRestored || !authState.initialized) {
            return@LaunchedEffect
        }

        accountCoordinator.initialiseAccount(
            accountId = authState.userId,
            restoreSignedOutWorkspace = {
                listWorkspace.restoreSignedOutWorkspace {
                    pagerState.requestScrollToPage(it)
                }
            },
            prepareAccountTransition = {
                listWorkspace.prepareAccountTransition(it)
            },
            rebuildVisibleLists = { rebuildVisibleLists(it) },
            reconcileAccountAccess = { reconcileAccountAccess(it) },
            offerNotificationPermission = {
                offerNotificationPermission()
            }
        )
    }

    var showListSelector by remember { mutableStateOf(true) }

    LaunchedEffect(
        sharingNotificationRoute,
        activeListRestored,
        authState.initialized,
        invitationController
    ) {
        if (!activeListRestored || !authState.initialized) {
            return@LaunchedEffect
        }

        val route = sharingNotificationRoute
            ?: return@LaunchedEffect

        val accountId = authRepository.currentUserId()

        invitationNavigation.updateAccount(accountId)

        // List update navigation requires asynchronous
        // access verification before the route is consumed.
        if (route.eventType !=
            SharingNotificationManager.EVENT_LIST_UPDATED
        ) {
            onConsumeNotificationRoute()
        }

        if (accountId == null ||
            accountId != route.recipientUserId
        ) {
            Log.i(
                "GoListGoPush",
                "Ignoring notification route for inactive account"
            )
            onConsumeNotificationRoute()
            return@LaunchedEffect
        }

        when (route.eventType) {
            SharingNotificationManager.EVENT_LIST_INVITATION -> {
                val invitationId = route.invitationId
                    ?: return@LaunchedEffect

                invitationNavigation.receiveNotification(
                    accountId,
                    invitationId
                )
            }

            SharingNotificationManager.EVENT_LIST_UPDATED -> {
                try {
                    ApplicationItemTransactions.executor
                        .barrier()
                        .await()

                    check(
                        authRepository.currentUserId() == accountId
                    )

                    refreshVisibleListSet(route.listId)

                    check(
                        authRepository.currentUserId() == accountId
                    )

                    check(
                        dao.loadListAccountState(
                            route.listId,
                            accountId
                        ) != null
                    ) {
                        "List access unavailable"
                    }

                    // General discovery tolerates individual
                    // content refresh failures. Notification
                    // navigation requires explicit verification.
                    val snapshot =
                        listSyncRepository.refreshList(
                            listId = route.listId,
                            dao = dao,
                            accountId = accountId
                        )

                    check(
                        authRepository.currentUserId() == accountId
                    )

                    ApplicationItemTransactions.executor
                        .barrier()
                        .await()

                    rebuildVisibleLists(accountId)

                    check(
                        authRepository.currentUserId() == accountId
                    )

                    check(snapshot.state == "active") {
                        "List access unavailable"
                    }

                    val targetIndex = lists.indexOfFirst {
                        it.id == route.listId &&
                            it.onlineState != "LOCAL"
                    }

                    if (
                        targetIndex >= 0 &&
                        dao.loadListAccountState(
                            route.listId,
                            accountId
                        ) != null &&
                        authRepository.currentUserId() == accountId
                    ) {
                        val verifiedIndex = lists.indexOfFirst {
                            it.id == route.listId &&
                                it.onlineState != "LOCAL" &&
                                listWorkspace.contentsAvailable(it)
                        }

                        if (verifiedIndex >= 0) {
                            invitationNavigation.closeWorkspace()
                            showListSelector = false

                            pagerState.requestScrollToPage(
                                verifiedIndex
                            )
                        } else {
                            error("List contents unavailable")
                        }
                    } else {
                        error("List access unavailable")
                    }

                } catch (exception: CancellationException) {
                    throw exception

                } catch (exception: Exception) {
                    if (
                        authRepository.currentUserId() == accountId
                    ) {
                        Toast.makeText(
                            context,
                            "Could not open the shared list",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                onConsumeNotificationRoute()
            }

            SharingNotificationManager.EVENT_INVITATION_ACCEPTED,
            SharingNotificationManager.EVENT_INVITATION_DECLINED -> {
                val targetIndex = lists.indexOfFirst {
                    it.id == route.listId
                }

                if (targetIndex >= 0) {
                    pagerState.requestScrollToPage(targetIndex)
                } else {
                    Log.i(
                        "GoListGoPush",
                        "Tapped notification list is not visible"
                    )
                }
            }
        }
    }

    LaunchedEffect(
        pagerState.currentPage,
        activeListRestored,
        lists.size
    ) {
        if (activeListRestored && lists.isNotEmpty()) {
            val currentIndex =
                pagerState.currentPage.coerceIn(
                    0,
                    lists.lastIndex
                )

            store.saveLastActiveListId(
                lists[currentIndex].id
            )
        }
    }

    LaunchedEffect(activeListRestored, authState.userId, foregroundResumeSignal) {
        if (!activeListRestored || foregroundResumeSignal <= 1) return@LaunchedEffect
        val accountId = authState.userId ?: return@LaunchedEffect
        reconcileAccountAccess(accountId)
    }

    val realtimeCoordinator = remember(
        dao,
        authRepository,
        listSyncRepository,
        listWorkspace,
        clientInstanceId
    ) {
        RealtimeCoordinator(
            dao,
            authRepository,
            listSyncRepository,
            listWorkspace,
            clientInstanceId
        )
    }

    LaunchedEffect(
        realtimeCoordinator,
        activeListRestored,
        authState.userId
    ) {
        if (!activeListRestored) return@LaunchedEffect

        val accountId = authState.userId
            ?: return@LaunchedEffect

        realtimeCoordinator.observeAccount(accountId) {
            reconcileAccountAccess(it)
        }
    }

    val currentRealtimeListId =
        if (activeListRestored && lists.isNotEmpty()) {
            val currentIndex =
                pagerState.currentPage.coerceIn(
                    0,
                    lists.lastIndex
                )

            lists[currentIndex]
                .takeIf { it.onlineState != "LOCAL" }
                ?.id
        } else {
            null
        }

    LaunchedEffect(
        realtimeCoordinator,
        currentRealtimeListId,
        authState.userId
    ) {
        val listId = currentRealtimeListId
            ?: return@LaunchedEffect

        val accountId = authState.userId
            ?: return@LaunchedEffect

        realtimeCoordinator.observeList(
            listId = listId,
            accountId = accountId,
            rebuildVisibleLists = { rebuildVisibleLists(it) },
            reconcileAccountAccess = { reconcileAccountAccess(it) }
        )
    }

    val coroutineScope = rememberCoroutineScope()
    var fontScale by remember { mutableFloatStateOf(store.loadFontScale()) }
    var showMenu by remember { mutableStateOf(false) }
    var openListMenuId by remember { mutableStateOf<String?>(null) }
    var showListSharing by remember { mutableStateOf(false) }
    var showSignOutConfirmation by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }
    var deletingOnlineAccount by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }

    var refreshingListId by remember { mutableStateOf<String?>(null) }
    var refreshingListSet by remember { mutableStateOf(false) }
    var showNewListDialog by remember { mutableStateOf(false) }
    var newListName by remember {
        mutableStateOf(
            TextFieldValue(
                text = "To-do list",
                selection = TextRange(0, "To-do list".length)
            )
        )
    }
    var newListKind by remember { mutableStateOf(ListKind.TODO) }
    var renameListId by remember { mutableStateOf<String?>(null) }
    var renameListName by remember {
        mutableStateOf(TextFieldValue(""))
    }
    var editingOpenListNameId by remember {
        mutableStateOf<String?>(null)
    }
    var openListNameEdit by remember {
        mutableStateOf(TextFieldValue(""))
    }
    val openListNameFocusRequester = remember {
        FocusRequester()
    }
    var deleteListId by remember { mutableStateOf<String?>(null) }
    val sharingController = remember { SharingController() }

    val sharingListVisible = lists.any {
        it.id == sharingController.listId
    }

    LaunchedEffect(
        activeListRestored,
        sharingController.workspaceIdentity,
        sharingListVisible
    ) {
        if (activeListRestored &&
            sharingController.listId != null &&
            !sharingListVisible
        ) {
            sharingController.invalidate()
        }
    }

    LaunchedEffect(authState.initialized, authState.userId) {
        if (authState.initialized) {
            sharingController.updateAccount(authState.userId)
        }
    }

    LaunchedEffect(
        emailInvitationLink,
        authState.initialized,
        authState.userId,
        activeListRestored,
        signingOut,
        deletingOnlineAccount,
        sharingController.listId,
        sharingController.busy
    ) {
        if (emailInvitationLink != null &&
            authState.initialized &&
            activeListRestored &&
            !authState.isSignedIn &&
            !signingOut &&
            !deletingOnlineAccount &&
            !sharingController.busy &&
            sharingController.listId == null
        ) {
            showListSharing = true
        }
    }

    val uriHandler = LocalUriHandler.current
    val snackbarHostState = remember { SnackbarHostState() }

    suspend fun renameList(
        list: ListEntity,
        requestedName: String
    ): Boolean {
        val name = requestedName.trim()

        if (
            name.isEmpty() ||
            name.length > 100
        ) {
            return false
        }

        if (name == list.name) {
            return true
        }

        return try {
            val updatedAt =
                if (list.onlineState != "LOCAL") {
                    listSyncRepository.renameOnlineList(
                        listId = list.id,
                        name = name,
                        originClientId = clientInstanceId
                    )
                } else {
                    System.currentTimeMillis()
                }

            val updatedList =
                list.copy(
                    name = name,
                    updatedAt = updatedAt
                )

            dao.updateList(updatedList)

            listWorkspace.updateList(updatedList)

            true
        } catch (exception: Exception) {
            Log.e(
                "GoListGoSync",
                "Could not rename list id=${list.id}",
                exception
            )

            snackbarHostState.showSnackbar(
                message = "Could not rename list"
            )

            false
        }
    }

    var notifyingListId by remember(authState.userId) {
        mutableStateOf<String?>(null)
    }

    val notificationRequestIds = remember(authState.userId) {
        mutableMapOf<String, String>()
    }

    fun notifyListMembers(listId: String) {
        val accountId =
            authRepository.currentUserId() ?: return

        if (
            notifyingListId != null ||
            lists.none {
                it.id == listId &&
                    it.onlineState != "LOCAL"
            }
        ) return

        if (!profileController.isReady(accountId)) {
            showListSharing = true
            return
        }

        val requestId = notificationRequestIds.getOrPut(
            listId
        ) {
            java.util.UUID.randomUUID().toString()
        }

        notifyingListId = listId

        coroutineScope.launch {
            try {
                val synchronised =
                    onlineSyncCoordinator.awaitListSynchronisation(
                        accountId,
                        listId
                    )

                if (
                    authRepository.currentUserId() != accountId
                ) return@launch

                if (!synchronised) {
                    Toast.makeText(
                        context,
                        "Synchronise your list before notifying members",
                        Toast.LENGTH_LONG
                    ).show()

                    return@launch
                }

                val result =
                    sharingRepository.notifyListMembers(
                        accountId = accountId,
                        listId = listId,
                        requestId = requestId
                    )

                if (
                    authRepository.currentUserId() != accountId
                ) return@launch

                val message = when (result.status) {
                    "queued", "already_queued" -> {
                        val count = result.recipientCount

                        if (count == 1) {
                            "Notification queued for 1 member"
                        } else {
                            "Notification queued for $count members"
                        }
                    }

                    "no_recipients" ->
                        "There are no other members to notify"

                    else ->
                        error("Unrecognised notification outcome")
                }

                notificationRequestIds.remove(listId)

                Toast.makeText(
                    context,
                    message,
                    Toast.LENGTH_LONG
                ).show()

                // The server has already queued the notification.
                // Worker invocation is supplementary to scheduling.
                if (result.recipientCount > 0) {
                    try {
                        pushOutboxRepository.processPending()

                    } catch (exception: CancellationException) {
                        throw exception

                    } catch (exception: Exception) {
                        Log.w(
                            "GoListGoPush",
                            "Immediate notification delivery unavailable"
                        )
                    }
                }

            } catch (exception: CancellationException) {
                throw exception

            } catch (exception: Exception) {
                if (
                    authRepository.currentUserId() == accountId
                ) {
                    Toast.makeText(
                        context,
                        "Could not confirm notification request. Retry to check",
                        Toast.LENGTH_LONG
                    ).show()
                }

            } finally {
                if (
                    authRepository.currentUserId() == accountId
                ) {
                    notifyingListId = null
                }
            }
        }
    }

    fun openSharedListInfo(listId: String) {
        val list = lists.firstOrNull { it.id == listId } ?: return
        sharingController.open(
            listId,
            list.onlineState == "LOCAL",
            authRepository.currentUserId()
        )
    }

    LaunchedEffect(
        sharingController.workspaceIdentity,
        sharingController.phase,
        authState.userId,
        sharingController.sharingReloadGeneration,
        onlineDiscoveryGeneration,
        foregroundResumeSignal,
        sharingController.busy
    ) {
        val listId = sharingController.listId
            ?: return@LaunchedEffect
        val accountId = authState.userId
            ?: return@LaunchedEffect

        if (authRepository.currentUserId() != accountId ||
            lists.none {
                it.id == listId && it.onlineState != "LOCAL"
            }
        ) return@LaunchedEffect

        val operation =
            sharingController.beginLoad(accountId)
                ?: return@LaunchedEffect

        fun accessCurrent(): Boolean =
            authRepository.currentUserId() == accountId &&
                lists.any {
                    it.id == listId &&
                        it.onlineState != "LOCAL"
                }

        try {
            val refreshed =
                sharingRepository.loadSharedListInfo(listId)

            if (accessCurrent()) {
                sharingController.loaded(operation, refreshed)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(
                "GoListGoSharing",
                "Could not load sharing details",
                exception
            )

            if (accessCurrent()) {
                sharingController.loadFailed(
                    operation,
                    "Could not load sharing details"
                )
            }
        } finally {
            sharingController.finishLoad(operation)
        }
    }

    fun reloadSharingInfo(listId: String) {
        sharingController.requestReload(listId)
    }

    fun manageSharingAccess(
        listId: String,
        failure: String,
        clearEmail: Boolean = false,
        operation: suspend () -> FeedbackMessage
    ) {
        val accountId = authState.userId ?: return

        fun ownerCurrent(): Boolean =
            authRepository.currentUserId() == accountId &&
                sharingController.listId == listId &&
                lists.any {
                    it.id == listId &&
                        it.onlineState == "ONLINE_OWNER"
                }

        if (!ownerCurrent()) return

        if (!profileController.isReady(accountId)) {
            showListSharing = true
            return
        }

        val token =
            sharingController.beginMutation(accountId)
                ?: return

        coroutineScope.launch {
            try {
                if (!ownerCurrent() ||
                    !sharingController.isMutationCurrent(token)
                ) return@launch

                val result = operation()

                if (ownerCurrent()) {
                    sharingController.mutationFeedback(
                        token,
                        result,
                        clearEmail
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoSharing",
                    "Could not update list access",
                    exception
                )

                if (ownerCurrent()) {
                    sharingController.mutationFeedback(
                        token,
                        FeedbackMessage(
                            failure,
                            FeedbackSeverity.ERROR
                        )
                    )
                }
            } finally {
                sharingController.finishMutation(token)
            }
        }
    }

    fun startOnlineConversion(accountId: String) {
        if (!profileController.isReady(accountId)) return

        val listId = sharingController.listId ?: return
        if (authRepository.currentUserId() != accountId) return

        val operation =
            sharingController.beginUpload(accountId) ?: return

        fun current(): Boolean =
            authRepository.currentUserId() == accountId &&
                sharingController.isConversionCurrent(operation)

        coroutineScope.launch {
            try {
                check(current())
                val list = checkNotNull(dao.loadList(listId))
                val listItems = dao.loadItems(listId)
                check(list.onlineState == "LOCAL")
                // Do not upload stale data if an immediately preceding UI edit
                // has not yet been persisted by its existing coroutine.
                check(lists.firstOrNull { it.id == listId } == list)
                check(itemsByList[listId]?.toList()?.toSet() == listItems.toSet())
                check(current())

                val snapshot = listSyncRepository.makeListOnline(
                    list, listItems, clientInstanceId, accountId
                )
                val verified = verifyOnlineConversion(list, listItems, accountId, snapshot)
                check(current())

                val online = dao.completeOnlineConversion(
                    list, listItems, accountId, verified
                )

                check(current())
                listWorkspace.publishConvertedList(
                    accountId,
                    online,
                    verified
                )
                sharingController.converted(operation)
                Toast.makeText(context, "List available online", Toast.LENGTH_SHORT).show()
            } catch (exception: CancellationException) {
                sharingController.failConversion(
                    operation,
                    "Conversion interrupted. Retry to verify your online list"
                )
                throw exception
            } catch (exception: Exception) {
                Log.e("GoListGoSharing", "Online conversion failed", exception)
                sharingController.failConversion(
                    operation,
                    if (exception is OnlineConversionConflict) exception.message.orEmpty()
                    else "Could not make list available online. Retry to verify the online copy"
                )
            }
        }
    }

    fun confirmOnlineAvailability() {
        if (!authState.initialized) return

        if (!sharingController.awaitAuthentication()) return

        val accountId = authRepository.currentUserId()

        if (accountId != null &&
            profileController.isReady(accountId)
        ) {
            startOnlineConversion(accountId)
        } else {
            showListSharing = true
        }
    }

    BackHandler(enabled = sharingController.listId != null && !showListSharing) {
        sharingController.close()
    }

    BackHandler(enabled = !showListSelector && sharingController.listId == null) {
        if (editingOpenListNameId != null) {
            editingOpenListNameId = null
        } else {
            showListSelector = true
        }
    }

    fun <T> submitItemTransaction(
        accountId: String?,
        list: ListEntity,
        onCommitted: suspend (T) -> Unit = {},
        action: suspend () -> T
    ) {
        val transaction =
            ApplicationItemTransactions.executor.submit {
                action()
            }

        coroutineScope.launch {
            try {
                val result = transaction.await()

                if (list.onlineState != "LOCAL") {
                    onlineSyncCoordinator.request(accountId)
                }

                if (
                    list.onlineState == "LOCAL" ||
                    authRepository.currentUserId() == accountId
                ) {
                    onCommitted(result)
                }
            } catch (
                exception: kotlinx.coroutines.CancellationException
            ) {
                throw exception
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoSync",
                    "Item persistence failed list=${list.id}",
                    exception
                )

                if (
                    list.onlineState == "LOCAL" ||
                    authRepository.currentUserId() == accountId
                ) {
                    rebuildVisibleLists(
                        authRepository.currentUserId(),
                        list.id
                    )

                    Toast.makeText(
                        context,
                        "Could not save item change",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(
        activeListRestored,
        authState.initialized,
        authState.userId,
        listWorkspace
    ) {
        if (
            !activeListRestored ||
            !authState.initialized
        ) {
            return@LaunchedEffect
        }

        val accountId = authState.userId

        ApplicationItemTransactions.executor.state.collect {
            transactionState ->

            if (
                transactionState.idle &&
                authRepository.currentUserId() == accountId
            ) {
                onlineSyncCoordinator.request(accountId)

                try {
                    rebuildVisibleLists(
                        accountId,
                        store.loadLastActiveListId()
                    )
                } catch (
                    exception: kotlinx.coroutines.CancellationException
                ) {
                    throw exception
                } catch (exception: Exception) {
                    Log.w(
                        "GoListGoSync",
                        "Post-transaction workspace refresh failed",
                        exception
                    )
                }
            }
        }
    }

    LaunchedEffect(
        onlineSyncCoordinator,
        activeListRestored,
        authState.initialized,
        authState.userId
    ) {
        if (
            !activeListRestored ||
            !authState.initialized
        ) {
            return@LaunchedEffect
        }

        val accountId =
            authState.userId ?: return@LaunchedEffect

        onlineSyncCoordinator.run(
            accountId = accountId,
            onReorderRejected = {
                if (
                    authRepository.currentUserId() ==
                    accountId
                ) {
                    Toast.makeText(
                        context,
                        "List order changed elsewhere. Please try again",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onUndoRejected = {
                if (
                    authRepository.currentUserId() ==
                        accountId
                ) {
                    Toast.makeText(
                        context,
                        "Some items could not be restored because they have changed",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        ) {
            rebuildVisibleLists(
                accountId,
                store.loadLastActiveListId()
            )
        }
    }

    LaunchedEffect(
        onlineDiscoveryGeneration,
        authState.userId
    ) {
        if (onlineDiscoveryGeneration > 0) {
            onlineSyncCoordinator.request(authState.userId)
        }
    }

    LaunchedEffect(fontScale) {
        delay(250)
        store.saveFontScale(fontScale)
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(
                start = 16.dp,
                top = 10.dp,
                end = 8.dp,
                bottom = 8.dp
            )
        ) {
            Image(
                painter = painterResource(R.drawable.golistgo_logo),
                contentDescription = null,
                modifier = Modifier.width(38.dp)
            )

            Text(
                text = "GoListGo",
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.weight(1f))

            androidx.compose.material3.IconButton(
                onClick = {
                    val defaultName = "To-do list"

                    newListName = TextFieldValue(
                        text = defaultName,
                        selection = TextRange(
                            0,
                            defaultName.length
                        )
                    )
                    newListKind = ListKind.TODO
                    showNewListDialog = true
                }
            ) {
                Text(
                    text = "+",
                    fontSize = 28.sp
                )
            }

            Box {
                androidx.compose.material3.IconButton(
                    onClick = { showMenu = true }
                ) {
                    Text(
                        text = "☰",
                        fontSize = 24.sp
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    modifier = Modifier.width(210.dp)
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "My lists",
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            showMenu = false
                            showListSelector = true
                        },
                        modifier = Modifier.height(52.dp)
                    )

                    HorizontalDivider()

                    DropdownMenuItem(
                        text = {
                            Text(
                                text =
                                    if (!authState.isSignedIn) {
                                        "Sign in"
                                    } else {
                                        "Account"
                                    },
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            showMenu = false
                            showListSharing = true
                        },
                        modifier = Modifier.height(52.dp)
                    )

                    if (authState.isSignedIn) {
                        DropdownMenuItem(
                            text = {
                                val count =
                                    invitationController.invitations.size

                                Text(
                                    if (count == 0)
                                        "Invitations"
                                    else
                                        "Invitations ($count)",
                                    fontSize = 16.sp
                                )
                            },
                            onClick = {
                                showMenu = false
                                invitationNavigation.openWorkspace(InvitationWorkspace.PENDING)
                            },
                            modifier = Modifier.height(52.dp)
                        )

                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Blocked senders",
                                    fontSize = 16.sp
                                )
                            },
                            onClick = {
                                showMenu = false
                                invitationNavigation.openWorkspace(InvitationWorkspace.BLOCKED)
                            },
                            modifier = Modifier.height(52.dp)
                        )

                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Sign out",
                                        fontSize = 16.sp
                                    )

                                    Text(
                                        text =
                                            authState.email
                                                ?: "Signed-in account",
                                        fontSize = 12.sp,
                                        color =
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                showMenu = false
                                showSignOutConfirmation = true
                            },
                            modifier = Modifier.height(52.dp)
                        )
                    }

                    HorizontalDivider()

                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "About",
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            showMenu = false
                            showAbout = true
                        },
                        modifier = Modifier.height(52.dp)
                    )
                }
            }
        }

        if (showSignOutConfirmation) {
            AlertDialog(
                onDismissRequest = {
                    if (!signingOut) {
                        showSignOutConfirmation = false
                    }
                },
                title = {
                    Text("Sign out?")
                },
                text = {
                    Text(
                        "Shared lists will be unavailable on this device " +
                            "until you sign in again. Local lists will " +
                            "remain available."
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            signingOut = true

                            coroutineScope.launch {
                                try {
                                    val accountId =
                                        authRepository.currentUserId()
                                            ?: error("No signed-in account")

                                    accountCoordinator.signOut(accountId)

                                    listWorkspace.prepareAccountTransition(null)

                                    showSignOutConfirmation = false
                                } catch (exception: CancellationException) {
                                    throw exception
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoAuth",
                                        "Sign out failed",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not sign out",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    signingOut = false
                                }
                            }
                        },
                        enabled = !signingOut
                    ) {
                        Text(
                            if (signingOut) {
                                "Signing out"
                            } else {
                                "Sign out"
                            }
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showSignOutConfirmation = false
                        },
                        enabled = !signingOut
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showListSharing) {
            AuthDialog(
                invitationSignIn = emailInvitationLink != null,
                continueAfterProfile =
                    sharingController.phase == SharingPhase.AUTHENTICATING ||
                        invitationWorkspace != null ||
                        sharingController.phase == SharingPhase.MANAGING,
                emailVerification = emailVerification,
                repository = authRepository,
                authState = authState,
                profileController = profileController,
                onOpenNotificationSettings = {
                    val intent =
                        Intent(
                            Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        ).apply {
                            putExtra(
                                Settings.EXTRA_APP_PACKAGE,
                                context.packageName
                            )
                        }

                    context.startActivity(intent)
                },
                onDeleteOnlineAccount = {
                    showListSharing = false
                    showDeleteAccount = true
                },
                onProfileReady = profileReady@{
                    val accountId =
                        authRepository.currentUserId()
                            ?: return@profileReady

                    if (!profileController.isReady(accountId)) {
                        return@profileReady
                    }

                    sharingController.updateAccount(accountId)

                    val pendingSharingWorkspace =
                        sharingController.workspaceIdentity.takeIf {
                            sharingController.phase ==
                                SharingPhase.AUTHENTICATING
                        }

                    if (pendingSharingWorkspace != null ||
                        emailInvitationLink != null ||
                        invitationWorkspace != null ||
                        sharingController.phase ==
                            SharingPhase.MANAGING
                    ) {
                        showListSharing = false
                    }

                    if (sharingController.isWorkspace(
                            pendingSharingWorkspace,
                            accountId
                        ) &&
                        sharingController.phase ==
                            SharingPhase.AUTHENTICATING &&
                        authRepository.currentUserId() == accountId &&
                        profileController.isReady(accountId)
                    ) {
                        startOnlineConversion(accountId)
                    }
                },
                onDismiss = {
                    showListSharing = false

                    if (!authState.isSignedIn &&
                        emailInvitationLink != null
                    ) {
                        invitationNavigation.closeWorkspace()
                    }

                    if (sharingController.phase == SharingPhase.AUTHENTICATING) sharingController.close()
                }
            )
        }

        if (showNotificationPermissionExplanation) {
            AlertDialog(
                onDismissRequest = {
                    showNotificationPermissionExplanation = false
                },
                title = {
                    Text("Sharing notifications")
                },
                text = {
                    Text(
                        "GoListGo uses notifications for list invitations " +
                            "and important sharing updates. Enable notifications " +
                            "so you do not miss activity on shared lists"
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (
                                store.hasRequestedNotificationPermission()
                            ) {
                                val intent =
                                    Intent(
                                        Settings.ACTION_APP_NOTIFICATION_SETTINGS
                                    ).apply {
                                        putExtra(
                                            Settings.EXTRA_APP_PACKAGE,
                                            context.packageName
                                        )
                                    }

                                context.startActivity(intent)
                                showNotificationPermissionExplanation = false
                            } else {
                                store.markNotificationPermissionRequested()

                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            }
                        }
                    ) {
                        Text(
                            if (
                                store.hasRequestedNotificationPermission()
                            ) {
                                "Open notification settings"
                            } else {
                                "Enable notifications"
                            }
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showNotificationPermissionExplanation = false
                        }
                    ) {
                        Text("Not now")
                    }
                }
            )
        }

        if (showDeleteAccount) {
            AlertDialog(
                onDismissRequest = {
                    if (!deletingOnlineAccount) {
                        showDeleteAccount = false
                    }
                },
                title = {
                    Text("Delete account")
                },
                text = {
                    Column {
                        Text(
                            "This permanently removes your GoListGo online account."
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            "Shared lists you own will be destroyed and other " +
                                "members will lose access to those lists."
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            "Lists stored on this device will remain available."
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            deletingOnlineAccount = true

                            coroutineScope.launch {
                                try {
                                    val accountId =
                                        authRepository.currentUserId()
                                            ?: error("No signed-in account")

                                    val outcome =
                                        accountCoordinator.deleteAccount(
                                            accountId
                                        )

                                    when (outcome.result) {
                                        AccountDeletionResult.DELETED -> {
                                            val currentAccountId =
                                                authRepository.currentUserId()

                                            if (currentAccountId == null) {
                                                listWorkspace.prepareAccountTransition(null)
                                            } else if (currentAccountId == accountId) {
                                                invitationController.invalidate()
                                                invitationNavigation.closeWorkspace()
                                                sharingController.invalidate()
                                                profileController.invalidate()

                                                listWorkspace.withdrawOnlineVisibility()
                                            }

                                            showDeleteAccount = false

                                            val message = when {
                                                !outcome.sessionCleanupComplete ->
                                                    "Account deleted. Please sign out to complete session cleanup"

                                                !outcome.localCleanupComplete &&
                                                    !outcome.recoveryPersisted ->
                                                    "Account deleted, but local cleanup and recovery storage failed"

                                                !outcome.localCleanupComplete ->
                                                    "Account deleted. Local cleanup will be retried"

                                                else ->
                                                    "Online account deleted"
                                            }

                                            Toast.makeText(
                                                context,
                                                message,
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }

                                        AccountDeletionResult.ACCOUNT_REMOVAL_INCOMPLETE -> {
                                            if (authRepository.currentUserId() == accountId) {
                                                reconcileAccountAccess(accountId)
                                            }

                                            Toast.makeText(
                                                context,
                                                "Online data was deleted, but account removal could not be confirmed. You can retry",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }

                                        AccountDeletionResult.UNCONFIRMED -> {
                                            Toast.makeText(
                                                context,
                                                "Could not confirm account deletion. Some online data may have been removed",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                } catch (exception: CancellationException) {
                                    throw exception
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoAuth",
                                        "Account deletion workflow interrupted: " +
                                            exception::class.simpleName
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not complete account deletion workflow",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    deletingOnlineAccount = false
                                }
                            }
                        },
                        enabled = !deletingOnlineAccount
                    ) {
                        Text(
                            if (deletingOnlineAccount) {
                                "Deleting..."
                            } else {
                                "Delete account"
                            }
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showDeleteAccount = false
                        },
                        enabled = !deletingOnlineAccount
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showAbout) {
            AlertDialog(
                onDismissRequest = { showAbout = false },
                title = {
                    Text(
                        text = "GoListGo",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    Column {
                        Row {
                            Text(
                                text = "Version",
                                modifier = Modifier.width(64.dp)
                            )
                            Text(BuildConfig.VERSION_NAME)
                        }

                        Row {
                            Text(
                                text = "Built",
                                modifier = Modifier.width(64.dp)
                            )
                            Text(BuildConfig.BUILD_DATE)
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Text(
                            text = "Simple To-do, Shopping and Discussion lists",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("Keep lists on this device or share them privately online")
                        Text("No ads. No fees.")

                        Spacer(modifier = Modifier.height(20.dp))

                        Text("Produced by JobSheet")
                        Text(
                            text = "golistgo.net",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .clickable {
                                    uriHandler.openUri("https://golistgo.net")
                                }
                        )

                        Text(
                            text = "Source code",
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            text = "GitHub repository",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .clickable {
                                    uriHandler.openUri("https://github.com/jobsheet-aus/JSimpleList")
                                }
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Text("Copyright © 2026")
                        Text("21 Twelve Consulting Pty Ltd")

                        Text(
                            text = "Licensed under the MIT Licence",
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { showAbout = false }
                    ) {
                        Text("Close")
                    }
                }
            )
        }

        val newListFocusRequester = remember { FocusRequester() }

        LaunchedEffect(showNewListDialog) {
            if (showNewListDialog) {
                newListFocusRequester.requestFocus()
            }
        }

        if (showNewListDialog) {
            AlertDialog(
                onDismissRequest = {
                    showNewListDialog = false
                },
                title = {
                    Text("New list")
                },
                text = {
                    Column {
                        Text(
                            text = "Type",
                            fontWeight = FontWeight.Medium
                        )

                        ListKind.entries.forEach { kind ->
                            val selectKind = {
                                val existingDefault =
                                    when (newListKind) {
                                        ListKind.TODO -> "To-do list"
                                        ListKind.SHOPPING -> "Shopping list"
                                        ListKind.DISCUSSION -> "Discussion points"
                                    }

                                val newDefault =
                                    when (kind) {
                                        ListKind.TODO -> "To-do list"
                                        ListKind.SHOPPING -> "Shopping list"
                                        ListKind.DISCUSSION -> "Discussion points"
                                    }

                                val replaceName =
                                    newListName.text.isBlank() ||
                                        newListName.text == existingDefault

                                newListKind = kind

                                if (replaceName) {
                                    newListName = TextFieldValue(
                                        text = newDefault,
                                        selection = TextRange(
                                            0,
                                            newDefault.length
                                        )
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectKind()
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = newListKind == kind,
                                    onClick = {
                                        selectKind()
                                    }
                                )

                                Text(
                                    text = listKindLabel(kind)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        OutlinedTextField(
                            value = newListName,
                            onValueChange = { newListName = it },
                            label = {
                                Text("Name")
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(newListFocusRequester)
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = newListName.text.trim().isNotEmpty(),
                        onClick = {
                            val name = newListName.text.trim()
                            val now = System.currentTimeMillis()
                            val list = ListEntity(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                kind = newListKind.name,
                                position =
                                    (lists.maxOfOrNull { it.position } ?: 0) + 10,
                                createdAt = now,
                                updatedAt = now
                            )

                            coroutineScope.launch {
                                dao.insertList(list)

                                val targetIndex =
                                    listWorkspace.addList(list)

                                showNewListDialog = false

                                pagerState.requestScrollToPage(
                                    targetIndex
                                )
                            }
                        }
                    ) {
                        Text("Create")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showNewListDialog = false
                        }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        val renameList =
            renameListId?.let { listId ->
                lists.firstOrNull { it.id == listId }
            }

        val renameFocusRequester = remember { FocusRequester() }

        LaunchedEffect(renameListId) {
            if (renameListId != null) {
                renameFocusRequester.requestFocus()
            }
        }

        LaunchedEffect(editingOpenListNameId) {
            if (editingOpenListNameId != null) {
                openListNameFocusRequester.requestFocus()
            }
        }

        if (renameList != null) {
            AlertDialog(
                onDismissRequest = {
                    renameListId = null
                },
                title = {
                    Text("Rename list")
                },
                text = {
                    OutlinedTextField(
                        value = renameListName,
                        onValueChange = { renameListName = it },
                        label = {
                            Text("Name")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(renameFocusRequester)
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = renameListName.text.trim().isNotEmpty(),
                        onClick = {
                            coroutineScope.launch {
                                if (
                                    renameList(
                                        list = renameList,
                                        requestedName =
                                            renameListName.text
                                    )
                                ) {
                                    renameListId = null
                                }
                            }
                        }
                    ) {
                        Text("Rename")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            renameListId = null
                        }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        val deleteList =
            deleteListId?.let { listId ->
                lists.firstOrNull { it.id == listId }
            }

        if (deleteList != null) {
            val isLeavingList =
                deleteList.onlineState == "ONLINE_MEMBER"

            AlertDialog(
                onDismissRequest = {
                    deleteListId = null
                },
                title = {
                    Text(
                        if (isLeavingList) {
                            "Leave list"
                        } else {
                            "Delete list"
                        }
                    )
                },
                text = {
                    Text(
                        if (isLeavingList) {
                            "Leave \"${deleteList.name}\"?"
                        } else {
                            "Delete \"${deleteList.name}\" and all its items?"
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            coroutineScope.launch {
                                try {
                                    when (deleteList.onlineState) {
                                        "LOCAL" -> Unit

                                        "ONLINE_OWNER" -> {
                                            listSyncRepository
                                                .deleteOnlineList(
                                                    listId =
                                                        deleteList.id,
                                                    originClientId =
                                                        clientInstanceId
                                                )
                                        }

                                        "ONLINE_MEMBER" -> {
                                            listSyncRepository
                                                .leaveOnlineList(
                                                    listId =
                                                        deleteList.id
                                                )
                                        }

                                        else -> {
                                            error(
                                                "Unknown list state: " +
                                                    deleteList.onlineState
                                            )
                                        }
                                    }

                                    dao.deleteList(deleteList.id)

                                    val selectedListId =
                                        lists.getOrNull(
                                            pagerState.currentPage
                                        )?.id
                                    val targetIndex =
                                        listWorkspace.removeList(
                                            deleteList.id,
                                            selectedListId
                                        )

                                    deleteListId = null

                                    if (targetIndex != null) {
                                        pagerState.scrollToPage(
                                            targetIndex
                                        )
                                    }

                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoSync",
                                        "List removal failed for " +
                                            "id=${deleteList.id} " +
                                            "state=${deleteList.onlineState}",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        if (isLeavingList) {
                                                "Could not leave list"
                                            } else {
                                                "Could not delete list"
                                            },
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    ) {
                        Text(
                            if (isLeavingList) {
                                "Leave list"
                            } else {
                                "Delete"
                            }
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            deleteListId = null
                        }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (activeListRestored && lists.isNotEmpty()) {
            val currentIndex =
                pagerState.currentPage.coerceIn(0, lists.lastIndex)
            val currentList = lists[currentIndex]
            val currentItems = itemsByList[currentList.id]
            val currentKind = ListKind.valueOf(currentList.kind)
            val currentItemCount =
                currentItems?.size ?: 0
            val hasCompletedItems =
                currentItems?.any { it.completed } == true

            val uncheckAllItems = {
                val operationAccountId =
                    authRepository.currentUserId()

                val affectedIds =
                    currentItems
                        ?.filter { it.completed }
                        ?.map { it.id }
                        ?: emptyList()

                if (affectedIds.isNotEmpty()) {
                    val operationTime =
                        System.currentTimeMillis()

                    submitItemTransaction(
                        accountId = operationAccountId,
                        list = currentList,
                        onCommitted = { changed ->
                        val accountAvailable =
                            currentList.onlineState == "LOCAL" ||
                                authRepository.currentUserId() ==
                                    operationAccountId

                        if (
                            changed.isNotEmpty() &&
                            accountAvailable
                        ) {
                            rebuildVisibleLists(
                                authRepository.currentUserId(),
                                currentList.id
                            )

                            val completionReceipts =
                                changed.toList()

                            coroutineScope.launch {
                                val result =
                                    snackbarHostState.showSnackbar(
                                        message = "All items unchecked",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Long
                                    )

                                if (
                                    result ==
                                        SnackbarResult.ActionPerformed &&
                                    (
                                        currentList.onlineState ==
                                            "LOCAL" ||
                                        authRepository.currentUserId() ==
                                            operationAccountId
                                    )
                                ) {
                                    submitItemTransaction(
                                        accountId = operationAccountId,
                                        list = currentList,
                                        onCommitted = { restored ->
                                        if (
                                            currentList.onlineState ==
                                                "LOCAL" ||
                                            authRepository.currentUserId() ==
                                                operationAccountId
                                        ) {
                                            rebuildVisibleLists(
                                                authRepository.currentUserId(),
                                                currentList.id
                                            )

                                            val message =
                                                when {
                                                    restored == 0 ->
                                                        "Items have changed since the original operation"

                                                    currentList.onlineState !=
                                                        "LOCAL" ->
                                                        "Undo queued for synchronisation"

                                                    restored ==
                                                        completionReceipts.size ->
                                                        "Completion change undone"

                                                    else ->
                                                        "$restored of ${completionReceipts.size} items restored"
                                                }

                                            Toast.makeText(
                                                context,
                                                message,
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                        }
                                    ) {
                                        val undoTime =
                                            System.currentTimeMillis()

                                        itemPersistence.undoBulkCompletion(
                                            list = currentList,
                                            receipts = completionReceipts,
                                            updatedAt = undoTime,
                                            accountId = operationAccountId
                                        )
                                    }
                                }
                            }
                        }
                        }
                    ) {
                        itemPersistence.setBulkCompletion(
                            list = currentList,
                            itemIds = affectedIds,
                            completed = false,
                            updatedAt = operationTime,
                            accountId = operationAccountId
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (showListSelector) {
                            16.dp
                        } else {
                            4.dp
                        },
                        top = 4.dp,
                        end = 8.dp,
                        bottom = 6.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {


                if (showListSelector) {
                    Text(
                        text = "My lists",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Icon(
                        painter = painterResource(
                            when (currentKind) {
                                ListKind.TODO ->
                                    R.drawable.ic_list_todo

                                ListKind.SHOPPING ->
                                    R.drawable.ic_list_shopping

                                ListKind.DISCUSSION ->
                                    R.drawable.ic_list_discussion
                            }
                        ),
                        contentDescription =
                            when (currentKind) {
                                ListKind.TODO -> "To-do list"
                                ListKind.SHOPPING -> "Shopping list"
                                ListKind.DISCUSSION -> "Discussion list"
                            },
                        tint =
                            when (currentKind) {
                                ListKind.TODO ->
                                    Color(0xFF7E57C2)

                                ListKind.SHOPPING ->
                                    Color(0xFF43A047)

                                ListKind.DISCUSSION ->
                                    Color(0xFFFB8C00)
                            },
                        modifier = Modifier
                            .width(32.dp)
                            .height(32.dp)
                    )

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        if (
                            editingOpenListNameId == currentList.id
                        ) {
                            OutlinedTextField(
                                value = openListNameEdit,
                                onValueChange = {
                                    openListNameEdit = it
                                },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        imeAction = ImeAction.Done
                                    ),
                                keyboardActions =
                                    KeyboardActions(
                                        onDone = {
                                            coroutineScope.launch {
                                                if (
                                                    renameList(
                                                        list = currentList,
                                                        requestedName =
                                                            openListNameEdit.text
                                                    )
                                                ) {
                                                    editingOpenListNameId =
                                                        null
                                                }
                                            }
                                        }
                                    ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(
                                        openListNameFocusRequester
                                    )
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        editingOpenListNameId = null
                                        openListNameEdit =
                                            TextFieldValue(
                                                text = currentList.name,
                                                selection =
                                                    TextRange(
                                                        0,
                                                        currentList.name.length
                                                    )
                                            )
                                    }
                                ) {
                                    Text("Cancel")
                                }

                                TextButton(
                                    enabled =
                                        openListNameEdit.text
                                            .trim()
                                            .isNotEmpty(),
                                    onClick = {
                                        coroutineScope.launch {
                                            if (
                                                renameList(
                                                    list = currentList,
                                                    requestedName =
                                                        openListNameEdit.text
                                                )
                                            ) {
                                                editingOpenListNameId =
                                                    null
                                            }
                                        }
                                    }
                                ) {
                                    Text("Save")
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = currentList.name,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow =
                                        androidx.compose.ui.text.style
                                            .TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(
                                        1f,
                                        fill = false
                                    )
                                )

                            }

                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                if (
                                    currentList.onlineState != "LOCAL"
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            R.drawable.ic_online_list
                                        ),
                                        contentDescription =
                                            "Shared list information",
                                        tint =
                                            MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .width(18.dp)
                                            .height(18.dp)
                                            .clickable {
                                                openSharedListInfo(
                                                    currentList.id
                                                )
                                            }
                                    )

                                    Spacer(
                                        modifier = Modifier.width(6.dp)
                                    )
                                }

                                Text(
                                    text =
                                        "${listKindLabel(currentKind)} · " +
                                            "$currentItemCount " +
                                            if (currentItemCount == 1) {
                                                "item"
                                            } else {
                                                "items"
                                            },
                                    fontSize = 12.sp,
                                    color =
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (
                    !showListSelector &&
                    editingOpenListNameId == null
                ) {
                    if (currentList.onlineState != "LOCAL") {
                        androidx.compose.material3.IconButton(
                            enabled = refreshingListId == null,
                            onClick = {
                                if (refreshingListId == null) {
                                    coroutineScope.launch {
                                        refreshingListId = currentList.id
                                        try {
                                            if (authRepository.currentUserId() != null) {
                                                refreshVisibleListSet(
                                                    preservedListId = currentList.id
                                                )
                                            }
                                        } catch (exception: Exception) {
                                            Log.e(
                                                "GoListGoSync",
                                                "Refresh button failed",
                                                exception
                                            )
                                            Toast.makeText(
                                                context,
                                                "Could not refresh",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } finally {
                                            refreshingListId = null
                                        }
                                    }
                                }
                            }
                        ) {
                            if (refreshingListId == currentList.id) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    modifier = Modifier.width(22.dp).height(22.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = "↻",
                                    fontSize = 30.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.offset(y = (-2).dp)
                                )
                            }
                        }
                    }

                    Box {
                        androidx.compose.material3.IconButton(
                            onClick = {
                                openListMenuId = currentList.id
                            }
                        ) {
                            Text(
                                text = "⋮",
                                fontSize = 24.sp
                            )
                        }

                        DropdownMenu(
                            expanded =
                                openListMenuId == currentList.id,
                            onDismissRequest = {
                                openListMenuId = null
                            },
                            modifier = Modifier.width(160.dp)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Rename", fontSize = 16.sp) },
                                onClick = {
                                    openListMenuId = null
                                    openListNameEdit = TextFieldValue(
                                        text = currentList.name,
                                        selection = TextRange(0, currentList.name.length)
                                    )
                                    editingOpenListNameId = currentList.id
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_edit),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                            )
                            DropdownMenuItem(
                                text = { Text("Share list", fontSize = 16.sp) },
                                onClick = {
                                    openListMenuId = null
                                    openSharedListInfo(currentList.id)
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_share),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                            )
                            if (currentList.onlineState != "LOCAL") {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (
                                                notifyingListId ==
                                                    currentList.id
                                            ) {
                                                "Notifying..."
                                            } else {
                                                "Notify members"
                                            },
                                            fontSize = 16.sp
                                        )
                                    },
                                    enabled = notifyingListId == null,
                                    onClick = {
                                        openListMenuId = null
                                        notifyListMembers(currentList.id)
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(
                                                R.drawable.ic_action_share
                                            ),
                                            contentDescription = null,
                                            modifier = Modifier
                                                .width(20.dp)
                                                .height(20.dp)
                                        )
                                    },
                                    modifier = Modifier.height(52.dp)
                                )
                            }

                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (currentList.onlineState == "ONLINE_MEMBER")
                                            "Leave"
                                        else
                                            "Delete",
                                        fontSize = 16.sp
                                    )
                                },
                                onClick = {
                                    openListMenuId = null
                                    deleteListId = currentList.id
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_delete),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            if (showListSelector) {
                PullToRefreshBox(
                    isRefreshing = refreshingListSet,
                    onRefresh = {
                        if (!refreshingListSet) {
                            coroutineScope.launch {
                                refreshingListSet = true

                                val preservedListId =
                                    if (lists.isNotEmpty()) {
                                        val currentIndex =
                                            pagerState.currentPage.coerceIn(
                                                0,
                                                lists.lastIndex
                                            )

                                        lists[currentIndex].id
                                    } else {
                                        null
                                    }

                                try {
                                    refreshVisibleListSet(
                                        preservedListId = preservedListId
                                    )
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoSync",
                                        "Manage lists refresh failed",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not refresh",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    refreshingListSet = false
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize()
                    ) {
                    items(
                        items = lists,
                        key = { list -> list.id }
                    ) { list ->
                        val listItems = itemsByList[list.id]
                        val kind = ListKind.valueOf(list.kind)
                        val itemCount =
                            listItems?.size ?: 0
                        val targetListId = list.id

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 16.dp,
                                    end = 8.dp,
                                    top = 6.dp,
                                    bottom = 6.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(
                                    when (kind) {
                                        ListKind.TODO ->
                                            R.drawable.ic_list_todo

                                        ListKind.SHOPPING ->
                                            R.drawable.ic_list_shopping

                                        ListKind.DISCUSSION ->
                                            R.drawable.ic_list_discussion
                                    }
                                ),
                                contentDescription =
                                    when (kind) {
                                        ListKind.TODO -> "To-do list"
                                        ListKind.SHOPPING -> "Shopping list"
                                        ListKind.DISCUSSION -> "Discussion list"
                                    },
                                tint =
                                    when (kind) {
                                        ListKind.TODO ->
                                            Color(0xFF7E57C2)

                                        ListKind.SHOPPING ->
                                            Color(0xFF43A047)

                                        ListKind.DISCUSSION ->
                                            Color(0xFFFB8C00)
                                    },
                                modifier = Modifier
                                    .width(28.dp)
                                    .height(28.dp)
                                    .clickable {
                                        val targetIndex =
                                            listWorkspace.indexByListId[targetListId]
                                        if (targetIndex != null) {
                                            editingOpenListNameId = null
                                            pagerState.requestScrollToPage(
                                                targetIndex
                                            )
                                            showListSelector = false
                                        }
                                    }
                            )

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val targetIndex =
                                            listWorkspace.indexByListId[targetListId]
                                        if (targetIndex != null) {
                                            editingOpenListNameId = null
                                            pagerState.requestScrollToPage(
                                                targetIndex
                                            )
                                            showListSelector = false
                                        }
                                    }
                                    .padding(vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = list.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Medium
                                    )

                                    if (list.onlineState != "LOCAL") {
                                        Spacer(
                                            modifier = Modifier.width(5.dp)
                                        )

                                        Icon(
                                            painter = painterResource(
                                                R.drawable.ic_online_list
                                            ),
                                            contentDescription = "Online list",
                                            tint =
                                                MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .width(15.dp)
                                                .height(15.dp)
                                        )
                                    }
                                }

                                Text(
                                    text =
                                        "${listKindLabel(kind)} · " +
                                            "$itemCount " +
                                            if (itemCount == 1) {
                                                "item"
                                            } else {
                                                "items"
                                            },
                                    fontSize = 12.sp,
                                    color =
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Box {
                                androidx.compose.material3.IconButton(
                                    onClick = {
                                        openListMenuId = list.id
                                    }
                                ) {
                                    Text(
                                        text = "⋮",
                                        fontSize = 24.sp
                                    )
                                }

                                DropdownMenu(
                                    expanded =
                                        openListMenuId == list.id,
                                    onDismissRequest = {
                                        openListMenuId = null
                                    },
                                    modifier = Modifier.width(160.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "Rename",
                                                fontSize = 16.sp
                                            )
                                        },
                                        onClick = {
                                            openListMenuId = null
                                            renameListName =
                                                TextFieldValue(
                                                    text = list.name,
                                                    selection = TextRange(
                                                        0,
                                                        list.name.length
                                                    )
                                                )
                                            renameListId = list.id
                                        },
                                        leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_edit),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                                    )

                                    DropdownMenuItem(
                                        text = { Text("Share list", fontSize = 16.sp) },
                                        onClick = {
                                            openListMenuId = null
                                            openSharedListInfo(list.id)
                                        },
                                        leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_share),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                                    )

                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text =
                                                    if (
                                                        list.onlineState ==
                                                        "ONLINE_MEMBER"
                                                    ) {
                                                        "Leave"
                                                    } else {
                                                        "Delete"
                                                    },
                                                fontSize = 16.sp
                                            )
                                        },
                                        onClick = {
                                            openListMenuId = null
                                            deleteListId = list.id
                                        },
                                        leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_action_delete),
                                        contentDescription = null,
                                        modifier = Modifier.width(20.dp).height(20.dp)
                                    )
                                },
                                modifier = Modifier.height(52.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider()
                    }
                }
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    key = { page -> lists[page].id },
                    modifier = Modifier.weight(1f)
                ) { page ->
                    val list = lists[page]
                    val items = itemsByList[list.id]
                    val kind = ListKind.valueOf(list.kind)

                    if (items != null) {
                        ListScreen(
                            contentsAvailable =
                                listWorkspace.contentsAvailable(list),
                            listId = list.id,
                            kind = kind,
                            onlineState = list.onlineState,
                            currentUserId = authRepository.currentUserId(),
                            profileRepository = profileRepository,
                            items = items,
                            hasCompletedItems = hasCompletedItems,
                            onUncheckAll = uncheckAllItems,
                            isRefreshing =
                                refreshingListId == list.id,
                            onRefresh = {
                                if (refreshingListId == null) {
                                    coroutineScope.launch {
                                        refreshingListId = list.id

                                        try {
                                            if (
                                                authRepository
                                                    .currentUserId() != null
                                            ) {
                                                refreshVisibleListSet(
                                                    preservedListId = list.id
                                                )
                                            }
                                        } catch (
                                            exception: Exception
                                        ) {
                                            Log.e(
                                                "GoListGoSync",
                                                "Pull refresh failed",
                                                exception
                                            )

                                            Toast.makeText(
                                                context,
                                                "Could not refresh",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } finally {
                                            refreshingListId = null
                                        }
                                    }
                                }
                            },
                            fontScale = fontScale,
                            onFontScaleChange = { fontScale = it },
                            onItemAdded = { item ->
                                val accountId =
                                    authRepository.currentUserId()

                                submitItemTransaction(accountId, list) {
                                    itemPersistence.add(
                                        list,
                                        item,
                                        accountId
                                    )
                                }
                            },
                            onItemUpdated = { item, changes ->
                                val accountId =
                                    authRepository.currentUserId()

                                submitItemTransaction(accountId, list) {
                                    itemPersistence.update(
                                        list = list,
                                        itemId = item.id,
                                        changes = changes,
                                        updatedAt = item.updatedAt,
                                        accountId = accountId
                                    )
                                }
                            },
                            onReorderCommitted = {
                                changedItems, movedItemId,
                                baseOrderIds, targetOrderIds ->

                                val accountId =
                                    authRepository.currentUserId()

                                val updatedAt =
                                    System.currentTimeMillis()

                                val positions =
                                    changedItems.map { item ->
                                        ItemPositionChange(
                                            itemId = item.id,
                                            completed = item.completed,
                                            position = item.position
                                        )
                                    }

                                val byId =
                                    items.associateBy { it.id }

                                val movedItem =
                                    byId[movedItemId]

                                val online =
                                    list.onlineState != "LOCAL"

                                val operation =
                                    if (
                                        online &&
                                        accountId != null &&
                                        movedItem != null
                                    ) {
                                        val targetGroup =
                                            targetOrderIds.filter { id ->
                                                byId[id]?.completed ==
                                                    movedItem.completed
                                            }

                                        val movedIndex =
                                            targetGroup.indexOf(movedItemId)

                                        check(movedIndex >= 0)

                                        PendingReorderEntity(
                                            operationId =
                                                UUID.randomUUID().toString(),
                                            listId = list.id,
                                            accountId = accountId,
                                            expectedRevision = null,
                                            movedItemId = movedItemId,
                                            movedCompleted =
                                                movedItem.completed,
                                            beforeItemId =
                                                targetGroup.getOrNull(
                                                    movedIndex - 1
                                                ),
                                            afterItemId =
                                                targetGroup.getOrNull(
                                                    movedIndex + 1
                                                ),
                                            baseOrderJson =
                                                encodeReorderIds(baseOrderIds),
                                            targetOrderJson =
                                                encodeReorderIds(targetOrderIds),
                                            createdAt = updatedAt
                                        )
                                    } else {
                                        null
                                    }

                                submitItemTransaction(accountId, list) {
                                    itemPersistence.reorder(
                                        list = list,
                                        positions = positions,
                                        updatedAt = updatedAt,
                                        accountId = accountId,
                                        operation = operation
                                    )
                                }
                            },
                            onItemDeleted = { item ->
                                val accountId =
                                    authRepository.currentUserId()

                                val updatedAt =
                                    System.currentTimeMillis()

                                submitItemTransaction(accountId, list) {
                                    itemPersistence.delete(
                                        list,
                                        item.id,
                                        updatedAt,
                                        accountId
                                    )
                                }
                            }
                        )
                    }
                }
            }
        } else if (activeListRestored) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "No lists",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )

                TextButton(
                    onClick = {
                        val defaultName = "To-do list"

                        newListName = TextFieldValue(
                            text = defaultName,
                            selection = TextRange(
                                0,
                                defaultName.length
                            )
                        )
                        newListKind = ListKind.TODO
                        showNewListDialog = true
                    }
                ) {
                    Text("+ New list")
                }
            }
        }
    }

        sharingController.listId?.takeIf {
            authState.initialized &&
                sharingController.accountId == authState.userId
        }?.let { listId ->
            val list = lists.firstOrNull { it.id == listId }
            if (list != null) {
                if (sharingController.phase != SharingPhase.MANAGING) {
                    if (!showListSharing) OnlineAvailabilityDialog(
                        list = list,
                        phase = sharingController.phase,
                        error = sharingController.error,
                        authReady = authState.initialized,
                        onConfirm = ::confirmOnlineAvailability,
                        onCancel = sharingController::close
                    )
                } else if (list.onlineState != "LOCAL") {
                    val info = sharingController.sharedListInfo
                    SharingScreen(
                        list = list,
                        authState = authState,
                        busy = sharingController.busy,
                        info = info,
                        sharedListInfoLoading = sharingController.sharedListInfoLoading,
                        sharedListInfoError = sharingController.sharedListInfoError,
                        invitationEmail = sharingController.invitationEmail,
                        onEmailChange = { sharingController.invitationEmail = it },
                        onClose = sharingController::close,
                        onReload = { reloadSharingInfo(list.id) },
                        feedback = sharingController.sharingFeedback,
                        onCancelInvitation = { invitationId ->
                            if (sharingController.sharedListInfo?.pendingInvitations?.any {
                                    it.id == invitationId
                                } == true
                            ) {
                                manageSharingAccess(
                                    list.id,
                                    "Could not cancel invitation"
                                ) {
                                    sharingRepository.cancelInvitation(
                                        list.id,
                                        invitationId
                                    )
                                    FeedbackMessage(
                                        "Invitation cancelled",
                                        FeedbackSeverity.SUCCESS
                                    )
                                }
                            }
                        },
                        onRemoveMember = { userId ->
                            if (sharingController.sharedListInfo?.members?.any {
                                    it.userId == userId &&
                                        it.role == "member"
                                } == true &&
                                userId != authState.userId
                            ) {
                                manageSharingAccess(
                                    list.id,
                                    "Could not remove member"
                                ) {
                                    sharingRepository.removeMember(
                                        list.id,
                                        userId
                                    )
                                    FeedbackMessage(
                                        "Member removed",
                                        FeedbackSeverity.SUCCESS
                                    )
                                }
                            }
                        },
                        onResendInvitation = { invitationId ->
                            val invitation = sharingController.sharedListInfo
                                ?.pendingInvitations
                                ?.firstOrNull {
                                    it.id == invitationId && !it.isExpired()
                                }

                            if (invitation != null) {
                                manageSharingAccess(
                                    list.id,
                                    "Could not confirm invitation outcome"
                                ) {
                                    invitationRepository.sendInvitation(
                                        listId = list.id,
                                        email = invitation.invitedEmail,
                                        resendInvitationId = invitation.id
                                    ).toFeedback()
                                }
                            }
                        },
                        onSendInvitation = sendInvitation@{
                            val targetEmail = sharingController
                                .invitationEmail.trim()

                            if (targetEmail.isBlank() ||
                                targetEmail.length > 254 ||
                                sharingController.sharedListInfo?.pendingInvitations?.any {
                                    !it.isExpired() &&
                                        it.invitedEmail.equals(targetEmail, true)
                                } == true ||
                                sharingController.sharedListInfo?.members?.any {
                                    it.email?.equals(targetEmail, true) == true
                                } == true ||
                                authState.email?.equals(targetEmail, true) == true
                            ) return@sendInvitation

                            manageSharingAccess(
                                list.id,
                                "Could not confirm invitation outcome",
                                clearEmail = true
                            ) {
                                invitationRepository.sendInvitation(
                                    listId = list.id,
                                    email = targetEmail
                                ).toFeedback()
                            }
                        }
                    )
                }
            }
        }

        if (authState.initialized &&
            authState.isSignedIn &&
            invitationNavigationState.accountId == authState.userId &&
            !showListSharing &&
            !showSignOutConfirmation &&
            !showDeleteAccount &&
            sharingController.listId == null
        ) {
            when (invitationWorkspace) {
                InvitationWorkspace.PENDING -> {
                    PendingInvitationsScreen(
                        controller = invitationController,
                        targetedInvitationId =
                            invitationNavigationState.targetId,
                        invitationLinkPresent =
                            invitationNavigationState.hasTarget,
                        onDismissTarget = {
                            invitationNavigation.dismissTarget(
                                invitationNavigationState.generation
                            )
                        },
                        onSwitchAccount = {
                            showSignOutConfirmation = true
                        },
                        onRefresh = {
                            coroutineScope.launch {
                                invitationController.refreshInvitations()
                            }
                        },
                        onDone = {
                            invitationNavigation.closeWorkspace()
                        },
                        onBlockedSenders = {
                            invitationNavigation.openWorkspace(InvitationWorkspace.BLOCKED)
                        },
                        onAction = action@{ invitation, action ->
                            val accountId = authState.userId

                            if (!profileController.isReady(accountId)) {
                                showListSharing = true
                                return@action
                            }
                            val actionNavigation =
                                invitationNavigation.state

                            val actionTargetId =
                                actionNavigation.targetId

                            coroutineScope.launch {
                                val linkedInvitation =
                                    invitationController.invitations
                                        .firstOrNull {
                                            it.id.equals(
                                                actionTargetId,
                                                ignoreCase = true
                                            )
                                        }

                                val succeeded = invitationController.act(
                                    invitationId = invitation.id,
                                    action = action,
                                    reconcileLists = { acceptedListId ->
                                        check(
                                            authRepository.currentUserId() ==
                                                accountId
                                        )

                                        refreshVisibleListSet(
                                            acceptedListId
                                        )

                                        check(
                                            authRepository.currentUserId() ==
                                                accountId
                                        )

                                        if (acceptedListId != null) {
                                            val acceptedIndex =
                                                lists.indexOfFirst {
                                                    it.id == acceptedListId
                                                }

                                            if (acceptedIndex >= 0) {
                                                pagerState.scrollToPage(
                                                    acceptedIndex
                                                )
                                            }
                                        }
                                    },
                                    processNotifications = {
                                        pushOutboxRepository.processPending()
                                    }
                                )

                                if (succeeded &&
                                    (
                                        invitation.id.equals(
                                            actionTargetId,
                                            ignoreCase = true
                                        ) ||
                                        (
                                            action ==
                                                InvitationAction.BLOCK &&
                                            linkedInvitation?.invitedBy ==
                                                invitation.invitedBy
                                        )
                                    )
                                ) {
                                    invitationNavigation.completeTarget(
                                        actionNavigation.generation,
                                        accountId
                                    )
                                }
                            }
                        }
                    )
                }

                InvitationWorkspace.BLOCKED -> {
                    BlockedSendersScreen(
                        controller = invitationController,
                        onRefresh = {
                            coroutineScope.launch {
                                invitationController
                                    .refreshBlockedSenders()
                            }
                        },
                        onDone = {
                            invitationNavigation.openWorkspace(InvitationWorkspace.PENDING)
                        },
                        onUnblock = unblock@{ senderId ->
                            if (!profileController.isReady(authState.userId)) {
                                showListSharing = true
                                return@unblock
                            }

                            coroutineScope.launch {
                                invitationController.unblock(senderId)
                            }
                        }
                    )
                }

                null -> Unit
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(16.dp)
        )
    }
}

private fun listKindLabel(kind: ListKind): String =
    when (kind) {
        ListKind.TODO -> "To-do"
        ListKind.SHOPPING -> "Shopping"
        ListKind.DISCUSSION -> "Discussion points"
    }
