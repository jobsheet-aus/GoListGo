package net.golistgo.app

import android.Manifest
import android.app.Activity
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
import androidx.room3.Room
import androidx.room3.migration.Migration
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.animation.core.animateDpAsState
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import net.golistgo.app.ui.theme.GoListGoTheme
import io.github.jan.supabase.auth.handleDeeplinks
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

@Serializable
private data class RealtimeListChangedPayload(
    @SerialName("list_id")
    val listId: String,

    @SerialName("origin_client_id")
    val originClientId: String? = null
)

private data class SharingNotificationRoute(
    val eventType: String,
    val recipientUserId: String,
    val listId: String,
    val invitationId: String?
)

class MainActivity : ComponentActivity() {
    private var authRefreshSignal by mutableStateOf(0)
    private var foregroundResumeSignal by mutableStateOf(0)

    private var sharingNotificationRoute by
        mutableStateOf<SharingNotificationRoute?>(null)

    private var sharingNotificationRouteSignal by
        mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        SharingNotificationManager(
            applicationContext
        ).createChannel()

        handleAuthIntent(intent)
        handleSharingNotificationIntent(intent)

        setContent {
            GoListGoTheme {
                GoListGoApp(
                    authRefreshSignal = authRefreshSignal,
                    foregroundResumeSignal = foregroundResumeSignal,
                    sharingNotificationRoute =
                        sharingNotificationRoute,
                    sharingNotificationRouteSignal =
                        sharingNotificationRouteSignal
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foregroundResumeSignal += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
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
                SharingNotificationManager.EVENT_INVITATION_DECLINED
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

        sharingNotificationRouteSignal += 1
    }

    private fun handleAuthIntent(intent: Intent) {
        val uri = intent.data

        if (
            uri?.scheme != "https" ||
            uri.host != "jslist.jobsheet.com.au" ||
            uri.path != "/auth/invite"
        ) {
            return
        }

        GoListGoSupabase.client.handleDeeplinks(intent) {
            authRefreshSignal += 1
        }
    }
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE lists ADD COLUMN onlineState TEXT NOT NULL DEFAULT 'LOCAL'"
        )
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN deletedAt INTEGER"
        )
    }
}

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE lists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0"
        )
        connection.execSQL(
            "UPDATE lists SET updatedAt = createdAt WHERE updatedAt = 0"
        )
    }
}

private val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS list_accounts (
                listId TEXT NOT NULL,
                accountId TEXT NOT NULL,
                onlineState TEXT NOT NULL,
                PRIMARY KEY (listId, accountId),
                FOREIGN KEY (listId)
                    REFERENCES lists(id)
                    ON DELETE CASCADE
            )
            """.trimIndent()
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_list_accounts_listId " +
                "ON list_accounts(listId)"
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_list_accounts_accountId " +
                "ON list_accounts(accountId)"
        )
    }
}

private val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN createdByUserId TEXT"
        )
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN updatedByUserId TEXT"
        )
    }
}

private val MIGRATION_6_7 = object : Migration(6, 7) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_reorders (
                operationId TEXT NOT NULL PRIMARY KEY,
                listId TEXT NOT NULL,
                accountId TEXT NOT NULL,
                expectedRevision INTEGER,
                movedItemId TEXT NOT NULL,
                beforeItemId TEXT,
                afterItemId TEXT,
                baseOrderJson TEXT NOT NULL,
                targetOrderJson TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                state TEXT NOT NULL,
                attemptCount INTEGER NOT NULL,
                lastAttemptAt INTEGER,
                FOREIGN KEY (listId)
                    REFERENCES lists(id)
                    ON DELETE CASCADE
            )
            """.trimIndent()
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_pending_reorders_listId " +
                "ON pending_reorders(listId)"
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_pending_reorders_accountId_listId_createdAt " +
                "ON pending_reorders(accountId, listId, createdAt)"
        )
    }
}

private val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE pending_reorders " +
                "ADD COLUMN movedCompleted INTEGER"
        )
    }
}

@Composable
private fun GoListGoApp(
    authRefreshSignal: Int,
    foregroundResumeSignal: Int,
    sharingNotificationRoute: SharingNotificationRoute?,
    sharingNotificationRouteSignal: Int
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val sharingNotificationManager = remember {
        SharingNotificationManager(applicationContext)
    }
    val store = remember { GoListGoStore(applicationContext) }
    val clientInstanceId = remember {
        store.loadOrCreateClientInstanceId()
    }
    val authRepository = remember { AuthRepository() }
    val pushDeviceRepository = remember { PushDeviceRepository() }
    val pushOutboxRepository = remember { PushOutboxRepository() }
    val profileRepository = remember { ProfileRepository() }
    val sharingRepository = remember {
        SharingRepository(profileRepository)
    }
    val listSyncRepository = remember { ListSyncRepository() }
    val database = remember {
        Room.databaseBuilder<GoListGoDatabase>(
            context = applicationContext,
            name = "jsimplelist.db"
        )
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8
            )
            .build()
    }

    val dao = remember(database) { database.dao() }
    val lists = remember { mutableStateListOf<ListEntity>() }
    val itemsByList = remember {
        mutableStateMapOf<String, SnapshotStateList<ItemEntity>>()
    }
    val indexByListId by remember {
        derivedStateOf {
            lists.withIndex().associate { (index, list) ->
                list.id to index
            }
        }
    }
    val pagerState = rememberPagerState(
        pageCount = { lists.size }
    )
    var activeListRestored by remember { mutableStateOf(false) }
    var onlineDiscoveryGeneration by remember { mutableStateOf(0) }
    val authState by authRepository.authState.collectAsState(
        initial = AuthState()
    )
    val invitationRepository = remember { InvitationRepository() }
    val pendingInvitations = remember {
        mutableStateListOf<PendingInvitation>()
    }
    var acceptingInvitationId by remember {
        mutableStateOf<String?>(null)
    }

    var decliningInvitationId by remember {
        mutableStateOf<String?>(null)
    }
    var targetedInvitationId by remember {
        mutableStateOf<String?>(null)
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

    val invitationRefreshMutex = remember { Mutex() }

    suspend fun refreshInvitationsForAccount(
        expectedAccountId: String
    ): List<PendingInvitation>? = invitationRefreshMutex.withLock {
        if (authRepository.currentUserId() != expectedAccountId) {
            return@withLock null
        }

        // Do not replace the invitation list while an accept/decline
        // operation is in progress. The network response may be stale.
        if (acceptingInvitationId != null || decliningInvitationId != null) {
            return@withLock null
        }

        val refreshed = invitationRepository.loadPendingInvitations()

        if (
            authRepository.currentUserId() != expectedAccountId ||
            acceptingInvitationId != null ||
            decliningInvitationId != null
        ) {
            return@withLock null
        }

        pendingInvitations.clear()
        pendingInvitations.addAll(refreshed)
        refreshed
    }

    LaunchedEffect(
        foregroundResumeSignal,
        activeListRestored,
        authState.initialized,
        authState.userId
    ) {
        // Startup already loads invitations; only refresh subsequent returns.
        if (
            foregroundResumeSignal <= 1 ||
            !activeListRestored ||
            !authState.initialized
        ) {
            return@LaunchedEffect
        }

        val accountId = authState.userId ?: return@LaunchedEffect

        try {
            refreshInvitationsForAccount(accountId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(
                "GoListGoInvitation",
                "Invitation discovery failed on foreground return",
                exception
            )
        }
    }

    LaunchedEffect(database, authRefreshSignal) {
        LegacyDataImporter(
            store = store,
            dao = dao
        ).importIfNeeded()

        authRepository.awaitSessionInitialization()

        val accountId = authRepository.currentUserId()

        store.saveActivePushUserId(accountId)

        val loadedLists =
            dao.loadVisibleLists(accountId)

        val loadedItems =
            loadedLists.associate { loadedList ->
                loadedList.id to dao.loadItems(loadedList.id)
            }

        Snapshot.withMutableSnapshot {
            lists.clear()
            lists.addAll(loadedLists)

            itemsByList.clear()

            loadedLists.forEach { loadedList ->
                itemsByList[loadedList.id] =
                    mutableStateListOf<ItemEntity>().apply {
                        addAll(
                            loadedItems[loadedList.id]
                                ?: emptyList()
                        )
                    }
            }
        }

        if (lists.isNotEmpty()) {
            val savedListId = store.loadLastActiveListId()
            val savedIndex =
                lists.indexOfFirst { it.id == savedListId }
            val targetIndex =
                if (savedIndex >= 0) {
                    savedIndex
                } else {
                    0
                }

            pagerState.requestScrollToPage(targetIndex)
        }

        activeListRestored = true

        if (accountId == null) {
            return@LaunchedEffect
        }

        offerNotificationPermission()

        launch {
            try {
                pushDeviceRepository.requestFirebaseRegistration()

                pushDeviceRepository.registerStoredDevice(
                    store = store,
                    clientInstanceId = clientInstanceId
                )
            } catch (exception: Exception) {
                Log.w(
                    "GoListGoPush",
                    "Push-device registration failed at startup",
                    exception
                )
            }
        }

        launch {
            try {
                profileRepository.loadOrCreateMyProfile()
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoProfile",
                    "Automatic profile creation failed",
                    exception
                )
            }
        }

        launch {
            try {
                listSyncRepository.discoverOnlineLists(
                    dao = dao
                )

                val preservedListId =
                    lists.getOrNull(
                        pagerState.currentPage
                    )?.id
                        ?: store.loadLastActiveListId()

                val refreshedLists =
                    dao.loadVisibleLists(accountId)

                val refreshedItems =
                    refreshedLists.associate { loadedList ->
                        loadedList.id to
                            dao.loadItems(loadedList.id)
                    }

                val currentSelectionId =
                    lists.getOrNull(pagerState.currentPage)?.id
                        ?: preservedListId

                val preservedIndex =
                    currentSelectionId?.let { targetId ->
                        refreshedLists.indexOfFirst {
                            it.id == targetId
                        }.takeIf { it >= 0 }
                    }

                Snapshot.withMutableSnapshot {
                    lists.clear()
                    lists.addAll(refreshedLists)

                    itemsByList.clear()

                    refreshedLists.forEach { loadedList ->
                        itemsByList[loadedList.id] =
                            mutableStateListOf<ItemEntity>().apply {
                                addAll(
                                    refreshedItems[loadedList.id]
                                        ?: emptyList()
                                )
                            }
                    }
                }

                if (lists.isNotEmpty()) {
                    pagerState.requestScrollToPage(
                        preservedIndex ?: 0
                    )
                }

                onlineDiscoveryGeneration += 1
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoSync",
                    "Online list discovery failed at startup",
                    exception
                )
            }
        }

        launch {
            try {
                refreshInvitationsForAccount(accountId)
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoInvitation",
                    "Invitation discovery failed at startup",
                    exception
                )
            }
        }
    }

    LaunchedEffect(
        sharingNotificationRouteSignal,
        activeListRestored
    ) {
        if (!activeListRestored) {
            return@LaunchedEffect
        }

        val route =
            sharingNotificationRoute
                ?: return@LaunchedEffect

        val activeAccountId =
            authRepository.currentUserId()

        if (
            activeAccountId == null ||
            activeAccountId != route.recipientUserId
        ) {
            Log.i(
                "GoListGoPush",
                "Ignoring notification route for inactive account"
            )
            targetedInvitationId = null
            return@LaunchedEffect
        }

        when (route.eventType) {
            SharingNotificationManager.EVENT_LIST_INVITATION -> {
                val invitationId =
                    route.invitationId
                        ?: return@LaunchedEffect

                try {
                    val refreshedInvitations =
                        refreshInvitationsForAccount(activeAccountId)
                            ?: return@LaunchedEffect

                    targetedInvitationId =
                        refreshedInvitations
                            .firstOrNull {
                                it.id == invitationId
                            }
                            ?.id

                    if (targetedInvitationId == null) {
                        Log.i(
                            "GoListGoPush",
                            "Tapped invitation is no longer pending"
                        )
                    }
                } catch (exception: Exception) {
                    Log.e(
                        "GoListGoInvitation",
                        "Could not refresh tapped invitation",
                        exception
                    )
                }
            }

            SharingNotificationManager.EVENT_INVITATION_ACCEPTED,
            SharingNotificationManager.EVENT_INVITATION_DECLINED -> {
                targetedInvitationId = null

                val targetIndex =
                    lists.indexOfFirst {
                        it.id == route.listId
                    }

                if (targetIndex >= 0) {
                    pagerState.scrollToPage(
                        targetIndex
                    )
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
        currentRealtimeListId,
        clientInstanceId
    ) {
        val listId = currentRealtimeListId ?: return@LaunchedEffect

        val client = GoListGoSupabase.client

        val channel =
            client.channel(
                "jsimplelist:list:$listId"
            ) {
                isPrivate = true
            }

        try {
            client.realtime.setAuth()

            val changes =
                channel.broadcastFlow<RealtimeListChangedPayload>(
                    event = "list_changed"
                )

            channel.subscribe(
                blockUntilSubscribed = false
            )

            changes.collect { payload ->
                if (payload.listId != listId) {
                    return@collect
                }

                if (payload.originClientId == clientInstanceId) {
                    Log.d(
                        "GoListGoSync",
                        "Ignoring own realtime change list=$listId"
                    )
                    return@collect
                }

                Log.i(
                    "GoListGoSync",
                    "Realtime change received list=$listId origin=${payload.originClientId}"
                )

                try {
                    listSyncRepository.refreshList(
                        listId = listId,
                        dao = dao
                    )

                    val refreshedList =
                        dao.loadList(listId)

                    if (refreshedList != null) {
                        val listIndex =
                            lists.indexOfFirst {
                                it.id == listId
                            }

                        if (listIndex >= 0) {
                            lists[listIndex] = refreshedList
                        }
                    }

                    val refreshedItems =
                        dao.loadItems(listId)

                    itemsByList[listId]?.apply {
                        clear()
                        addAll(refreshedItems)
                    }
                } catch (exception: Exception) {
                    Log.e(
                        "GoListGoSync",
                        "Realtime refresh failed list=$listId",
                        exception
                    )
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(
                "GoListGoSync",
                "Realtime subscription failed list=$listId",
                exception
            )
        } finally {
            client.realtime.removeChannel(channel)
        }
    }

    val coroutineScope = rememberCoroutineScope()
    val reorderWriteMutex = remember { Mutex() }
    val reorderSendMutex = remember { Mutex() }
    var fontScale by remember { mutableFloatStateOf(store.loadFontScale()) }
    var showMenu by remember { mutableStateOf(false) }
    var openListMenuId by remember { mutableStateOf<String?>(null) }
    var showListSharing by remember { mutableStateOf(false) }
    var showSignOutConfirmation by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }
    var deletingOnlineAccount by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showListSelector by remember { mutableStateOf(true) }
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
    suspend fun refreshVisibleListSet(
        preservedListId: String?
    ) {
        val accountId =
            authRepository.currentUserId()
                ?: return

        listSyncRepository.discoverOnlineLists(
            dao = dao
        )

        val loadedLists =
            dao.loadVisibleLists(accountId)

        val loadedItems =
            loadedLists.associate { loadedList ->
                loadedList.id to dao.loadItems(loadedList.id)
            }

        val currentSelectionId =
            lists.getOrNull(pagerState.currentPage)?.id
                ?: preservedListId

        val preservedIndex =
            currentSelectionId?.let { targetId ->
                loadedLists.indexOfFirst {
                    it.id == targetId
                }.takeIf { it >= 0 }
            }

        Snapshot.withMutableSnapshot {
            lists.clear()
            lists.addAll(loadedLists)

            itemsByList.clear()

            loadedLists.forEach { loadedList ->
                itemsByList[loadedList.id] =
                    mutableStateListOf<ItemEntity>().apply {
                        addAll(
                            loadedItems[loadedList.id]
                                ?: emptyList()
                        )
                    }
            }
        }

        if (lists.isNotEmpty()) {
            pagerState.requestScrollToPage(
                preservedIndex ?: 0
            )
        }
    }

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
    var makingOnlineListId by remember { mutableStateOf<String?>(null) }
    var sharingListId by remember { mutableStateOf<String?>(null) }
    var sharedListInfo by remember {
        mutableStateOf<SharedListInfo?>(null)
    }
    var sharedListInfoLoading by remember {
        mutableStateOf(false)
    }
    var sharedListInfoError by remember {
        mutableStateOf<String?>(null)
    }
    var invitationEmail by remember { mutableStateOf("") }
    var sendingInvitation by remember { mutableStateOf(false) }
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

            val index =
                lists.indexOfFirst {
                    it.id == list.id
                }

            if (index >= 0) {
                lists[index] = updatedList
            }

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

    fun openSharedListInfo(listId: String) {
        sharingListId = listId
    }

    LaunchedEffect(sharingListId, authState.userId) {
        val listId = sharingListId
        sharedListInfo = null
        sharedListInfoError = null
        sharedListInfoLoading = false
        if (listId == null) return@LaunchedEffect
        val list = lists.firstOrNull { it.id == listId }
            ?: return@LaunchedEffect
        if (list.onlineState == "LOCAL" || !authState.isSignedIn) {
            return@LaunchedEffect
        }
        sharedListInfoLoading = true
        try {
            sharedListInfo = sharingRepository.loadSharedListInfo(listId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e("GoListGoSharing", "Could not load sharing details", exception)
            sharedListInfoError = "Could not load sharing details"
        } finally {
            sharedListInfoLoading = false
        }
    }

    fun reloadSharingInfo(listId: String) {
        sharedListInfoLoading = true
        sharedListInfoError = null
        coroutineScope.launch {
            try {
                val result = sharingRepository.loadSharedListInfo(listId)
                if (sharingListId == listId) sharedListInfo = result
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.e("GoListGoSharing", "Could not refresh sharing details", exception)
                if (sharingListId == listId) {
                    sharedListInfoError = "Could not load sharing details"
                }
            } finally {
                if (sharingListId == listId) sharedListInfoLoading = false
            }
        }
    }

    suspend fun persistItemUpdate(
        list: ListEntity,
        item: ItemEntity
    ) {
        dao.updateItem(item)

        if (list.onlineState != "LOCAL") {
            try {
                listSyncRepository.upsertItem(
                    item = item,
                    originClientId = clientInstanceId
                )
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoSync",
                    "Item push failed after update id=${item.id} list=${list.id}: ${exception::class.simpleName}"
                )
            }
        }
    }

    fun decodeReorderIds(json: String): List<String> {
        val array = org.json.JSONArray(json)

        return buildList {
            for (index in 0 until array.length()) {
                add(array.getString(index))
            }
        }
    }

    fun encodeReorderIds(ids: List<String>): String =
        org.json.JSONArray(ids).toString()

    fun rebaseReorderTarget(
        queued: PendingReorderEntity,
        remoteItems: List<OnlineOrderItem>
    ): List<String>? {
        val moved =
            remoteItems.firstOrNull {
                it.id == queued.movedItemId
            } ?: return null

        val originalCompleted =
            queued.movedCompleted
                ?: return null

        if (moved.completed != originalCompleted) {
            return null
        }

        val remoteOrder =
            remoteItems.map { it.id }

        val remoteCompletedById =
            remoteItems.associate {
                it.id to it.completed
            }

        val withoutMoved =
            remoteOrder.filterNot {
                it == queued.movedItemId
            }.toMutableList()

        fun validAnchor(itemId: String?): String? {
            if (itemId == null) {
                return null
            }

            return itemId.takeIf {
                remoteCompletedById[it] ==
                    moved.completed &&
                    it in withoutMoved
            }
        }

        val before =
            validAnchor(queued.beforeItemId)

        val after =
            validAnchor(queued.afterItemId)

        val insertionIndex =
            when {
                // Original intent was the top edge of the
                // moved item's checked/unchecked group.
                queued.beforeItemId == null -> {
                    withoutMoved.indexOfFirst {
                        remoteCompletedById[it] ==
                            moved.completed
                    }.let { index ->
                        if (index >= 0) {
                            index
                        } else if (moved.completed) {
                            withoutMoved.size
                        } else {
                            withoutMoved.indexOfFirst {
                                remoteCompletedById[it] == true
                            }.let { checkedIndex ->
                                if (checkedIndex >= 0) {
                                    checkedIndex
                                } else {
                                    withoutMoved.size
                                }
                            }
                        }
                    }
                }

                // Original intent was the bottom edge of the
                // moved item's checked/unchecked group.
                queued.afterItemId == null -> {
                    val lastSameGroup =
                        withoutMoved.indexOfLast {
                            remoteCompletedById[it] ==
                                moved.completed
                        }

                    if (lastSameGroup >= 0) {
                        lastSameGroup + 1
                    } else if (moved.completed) {
                        withoutMoved.size
                    } else {
                        withoutMoved.indexOfFirst {
                            remoteCompletedById[it] == true
                        }.let { checkedIndex ->
                            if (checkedIndex >= 0) {
                                checkedIndex
                            } else {
                                withoutMoved.size
                            }
                        }
                    }
                }

                // Prefer the item that was immediately before
                // the moved item in the user's target order.
                before != null -> {
                    withoutMoved.indexOf(before) + 1
                }

                // If that item was deleted remotely, the item
                // that followed the move still preserves intent.
                after != null -> {
                    withoutMoved.indexOf(after)
                }

                else -> {
                    return null
                }
            }

        if (insertionIndex !in 0..withoutMoved.size) {
            return null
        }

        withoutMoved.add(
            insertionIndex,
            queued.movedItemId
        )

        // Preserve the server's checked/unchecked partition.
        var seenCompleted = false

        withoutMoved.forEach { itemId ->
            val completed =
                remoteCompletedById[itemId]
                    ?: return null

            if (completed) {
                seenCompleted = true
            } else if (seenCompleted) {
                return null
            }
        }

        return withoutMoved
    }

    suspend fun drainPendingReorders(accountId: String) {
        reorderSendMutex.withLock {
            val blockedLists =
                dao.loadConflictReorderListIds(
                    accountId
                ).toMutableSet()

            val refreshCandidates =
                mutableSetOf<String>()

            dao.loadSendableReorders(accountId)
                .forEach { queued ->
                    if (queued.listId in blockedLists) {
                        return@forEach
                    }

                    try {
                        var expectedRevision =
                            queued.expectedRevision

                        if (expectedRevision == null) {
                            val serverState =
                                listSyncRepository
                                    .getListOrderState(
                                        queued.listId
                                    )

                            val serverOrder =
                                serverState.items.map {
                                    it.id
                                }

                            val baseOrder =
                                decodeReorderIds(
                                    queued.baseOrderJson
                                )

                            // There was no authoritative revision
                            // bound when this operation was created.
                            // If its base is already stale, we cannot
                            // prove whether this same item was moved.
                            if (serverOrder != baseOrder) {
                                dao.recordReorderAttempt(
                                    operationId =
                                        queued.operationId,
                                    accountId = accountId,
                                    state = "CONFLICT",
                                    attemptAt =
                                        System.currentTimeMillis()
                                )

                                blockedLists.add(
                                    queued.listId
                                )

                                return@forEach
                            }

                            expectedRevision =
                                serverState.revision

                            dao.bindReorderRevision(
                                operationId =
                                    queued.operationId,
                                accountId = accountId,
                                revision =
                                    expectedRevision
                            )
                        }

                        val targetOrder =
                            decodeReorderIds(
                                queued.targetOrderJson
                            )

                        val result =
                            listSyncRepository
                                .applyOnlineReorder(
                                    listId =
                                        queued.listId,
                                    operationId =
                                        queued.operationId,
                                    expectedRevision =
                                        expectedRevision,
                                    targetOrder =
                                        targetOrder,
                                    movedItemId =
                                        queued.movedItemId,
                                    originClientId =
                                        clientInstanceId
                                )

                        when (result.status) {
                            "applied",
                            "already_applied" -> {
                                dao.deleteAcknowledgedReorder(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId
                                )

                                refreshCandidates.add(
                                    queued.listId
                                )
                            }

                            "conflict" -> {
                                val conflictRevision =
                                    result.revision

                                val rebasedTarget =
                                    if (
                                        result.historyComplete &&
                                        !result.sameItemMoved &&
                                        conflictRevision != null &&
                                        result.items.isNotEmpty()
                                    ) {
                                        rebaseReorderTarget(
                                            queued =
                                                queued,
                                            remoteItems =
                                                result.items
                                        )
                                    } else {
                                        null
                                    }

                                val rebaseRevision =
                                    conflictRevision

                                if (
                                    rebasedTarget == null ||
                                    rebaseRevision == null
                                ) {
                                    dao.recordReorderAttempt(
                                        operationId =
                                            queued.operationId,
                                        accountId =
                                            accountId,
                                        state = "CONFLICT",
                                        attemptAt =
                                            System.currentTimeMillis()
                                    )

                                    blockedLists.add(
                                        queued.listId
                                    )

                                    return@forEach
                                }

                                // Persist the new revision and target
                                // before retrying. A process death after
                                // this point remains restart-safe.
                                dao.rebasePendingReorder(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId,
                                    revision =
                                        rebaseRevision,
                                    targetOrderJson =
                                        encodeReorderIds(
                                            rebasedTarget
                                        )
                                )

                                val retryResult =
                                    listSyncRepository
                                        .applyOnlineReorder(
                                            listId =
                                                queued.listId,
                                            operationId =
                                                queued.operationId,
                                            expectedRevision =
                                                rebaseRevision,
                                            targetOrder =
                                                rebasedTarget,
                                            movedItemId =
                                                queued.movedItemId,
                                            originClientId =
                                                clientInstanceId
                                        )

                                when (retryResult.status) {
                                    "applied",
                                    "already_applied" -> {
                                        dao.deleteAcknowledgedReorder(
                                            operationId =
                                                queued.operationId,
                                            accountId =
                                                accountId
                                        )

                                        refreshCandidates.add(
                                            queued.listId
                                        )
                                    }

                                    else -> {
                                        // A second conflict means the
                                        // list changed again during the
                                        // rebase window. Do not guess.
                                        dao.recordReorderAttempt(
                                            operationId =
                                                queued.operationId,
                                            accountId =
                                                accountId,
                                            state = "CONFLICT",
                                            attemptAt =
                                                System.currentTimeMillis()
                                        )

                                        blockedLists.add(
                                            queued.listId
                                        )
                                    }
                                }
                            }

                            else -> {
                                dao.recordReorderAttempt(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId,
                                    state = "RETRY",
                                    attemptAt =
                                        System.currentTimeMillis()
                                )

                                blockedLists.add(
                                    queued.listId
                                )
                            }
                        }
                    } catch (
                        exception: CancellationException
                    ) {
                        throw exception
                    } catch (exception: Exception) {
                        Log.e(
                            "GoListGoSync",
                            "Reorder send failed operation=${queued.operationId} list=${queued.listId}: ${exception::class.simpleName}"
                        )

                        dao.recordReorderAttempt(
                            operationId =
                                queued.operationId,
                            accountId = accountId,
                            state = "RETRY",
                            attemptAt =
                                System.currentTimeMillis()
                        )

                        blockedLists.add(
                            queued.listId
                        )
                    }
                }

            // A remote refresh may have been deliberately
            // suppressed while an operation was unresolved.
            // Once the list's outbox is clear, merge the
            // authoritative server state.
            refreshCandidates.forEach { listId ->
                if (
                    dao.loadListReorders(
                        listId = listId,
                        accountId = accountId
                    ).isEmpty()
                ) {
                    try {
                        listSyncRepository.refreshList(
                            listId = listId,
                            dao = dao
                        )
                    } catch (
                        exception: CancellationException
                    ) {
                        throw exception
                    } catch (exception: Exception) {
                        Log.w(
                            "GoListGoSync",
                            "Post-reorder refresh failed list=$listId",
                            exception
                        )
                    }
                }
            }
        }
    }

    suspend fun makeListAvailableOnline(
        list: ListEntity,
        listItems: List<ItemEntity>
    ) {
        makingOnlineListId = list.id

        try {
            Log.i(
                "GoListGoSync",
                "Sharing list id=${list.id} name=${list.name} items=${listItems.size}"
            )

            val snapshot =
                listSyncRepository.makeListOnline(
                    list = list,
                    items = listItems,
                    originClientId = clientInstanceId
                )

            check(snapshot.state == "active") {
                "Unexpected sync state: ${snapshot.state}"
            }

            check(snapshot.list?.id == list.id) {
                "Online list UUID does not match local list"
            }

            check(
                snapshot.items
                    .map { it.id }
                    .toSet() ==
                    listItems
                        .map { it.id }
                        .toSet()
            ) {
                "Online item UUIDs do not match local items"
            }

            val listIndex =
                lists.indexOfFirst {
                    it.id == list.id
                }

            if (listIndex >= 0) {
                val onlineList =
                    lists[listIndex].copy(
                        onlineState = "ONLINE_OWNER"
                    )

                lists[listIndex] = onlineList
                dao.updateList(onlineList)

                val accountId =
                    checkNotNull(
                        authRepository.currentUserId()
                    ) {
                        "Not signed in"
                    }

                dao.upsertListAccount(
                    listId = onlineList.id,
                    accountId = accountId,
                    onlineState = "ONLINE_OWNER"
                )
            }

            Log.i(
                "GoListGoSync",
                "Shared list id=${list.id} state=${snapshot.state} items=${snapshot.items.size}"
            )

            Toast.makeText(
                context,
                "List available online · ${snapshot.items.size} items",
                Toast.LENGTH_SHORT
            ).show()
        } catch (exception: Exception) {
            Log.e(
                "GoListGoSync",
                "Share failed for list id=${list.id} name=${list.name}: ${exception::class.simpleName}"
            )

            Toast.makeText(
                context,
                "Could not make list available online",
                Toast.LENGTH_LONG
            ).show()

            throw exception
        } finally {
            makingOnlineListId = null
        }
    }

    BackHandler(enabled = sharingListId != null) {
        if (!sendingInvitation && makingOnlineListId == null) {
            sharingListId = null
            invitationEmail = ""
        }
    }

    BackHandler(enabled = !showListSelector && sharingListId == null) {
        if (editingOpenListNameId != null) {
            editingOpenListNameId = null
        } else {
            showListSelector = true
        }
    }

    LaunchedEffect(
        onlineDiscoveryGeneration
    ) {
        if (onlineDiscoveryGeneration == 0) {
            return@LaunchedEffect
        }

        val accountId =
            authRepository.currentUserId()
                ?: return@LaunchedEffect

        drainPendingReorders(
            accountId
        )

        // The drain may have merged fresh authoritative item
        // state after clearing an outbox. Rebuild visible state
        // from Room so Compose reflects that reconciliation.
        val preservedListId =
            lists.getOrNull(
                pagerState.currentPage
            )?.id
                ?: store.loadLastActiveListId()

        val refreshedLists =
            dao.loadVisibleLists(
                accountId
            )

        val refreshedItems =
            refreshedLists.associate { loadedList ->
                loadedList.id to
                    dao.loadItems(
                        loadedList.id
                    )
            }

        val currentSelectionId =
            lists.getOrNull(pagerState.currentPage)?.id
                ?: preservedListId

        val preservedIndex =
            currentSelectionId?.let { targetId ->
                refreshedLists.indexOfFirst {
                    it.id == targetId
                }.takeIf { it >= 0 }
            }

        Snapshot.withMutableSnapshot {
            lists.clear()
            lists.addAll(
                refreshedLists
            )

            itemsByList.clear()

            refreshedLists.forEach { loadedList ->
                itemsByList[loadedList.id] =
                    mutableStateListOf<ItemEntity>().apply {
                        addAll(
                            refreshedItems[loadedList.id]
                                ?: emptyList()
                        )
                    }
            }
        }

        if (lists.isNotEmpty()) {
            pagerState.requestScrollToPage(
                preservedIndex ?: 0
            )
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
                                    try {
                                        pushDeviceRepository.unregister(
                                            clientInstanceId
                                        )
                                    } catch (exception: Exception) {
                                        /*
                                         * Do not trap the user in a signed-in
                                         * state because a network unregister
                                         * failed. A later registration of the
                                         * same FCM token displaces stale
                                         * ownership server-side.
                                         */
                                        Log.w(
                                            "GoListGoPush",
                                            "Push-device unregister failed",
                                            exception
                                        )
                                    }

                                    authRepository.signOut()

                                    store.saveActivePushUserId(null)

                                    pendingInvitations.clear()
                                    acceptingInvitationId = null

                                    val loadedLists =
                                        dao.loadVisibleLists(null)

                                    lists.clear()
                                    itemsByList.clear()

                                    loadedLists.forEach { list ->
                                        lists.add(list)
                                        itemsByList[list.id] =
                                            mutableStateListOf<ItemEntity>().apply {
                                                addAll(
                                                    dao.loadItems(list.id)
                                                )
                                            }
                                    }

                                    showSignOutConfirmation = false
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
                repository = authRepository,
                authState = authState,
                profileRepository = profileRepository,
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
                onSignedIn = {
                    coroutineScope.launch {
                        try {
                            listSyncRepository.discoverOnlineLists(
                                dao = dao
                            )

                            store.saveActivePushUserId(
                                authRepository.currentUserId()
                            )

                            try {
                                pushDeviceRepository.requestFirebaseRegistration()

                                pushDeviceRepository.registerStoredDevice(
                                    store = store,
                                    clientInstanceId = clientInstanceId
                                )
                            } catch (exception: Exception) {
                                Log.w(
                                    "GoListGoPush",
                                    "Push-device registration failed after sign-in",
                                    exception
                                )
                            }

                            offerNotificationPermission()

                            pendingInvitations.clear()
                            pendingInvitations.addAll(
                                invitationRepository.loadPendingInvitations()
                            )



                            val loadedLists =
                                dao.loadVisibleLists(
                                    authRepository.currentUserId()
                                )

                            lists.clear()
                            itemsByList.clear()

                            loadedLists.forEach { list ->
                                lists.add(list)
                                itemsByList[list.id] =
                                    mutableStateListOf<ItemEntity>().apply {
                                        addAll(dao.loadItems(list.id))
                                    }
                            }
                        } catch (exception: Exception) {
                            Log.e(
                                "GoListGoSync",
                                "Online list discovery failed after sign-in",
                                exception
                            )

                            Toast.makeText(
                                context,
                                "Could not load online lists",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                },
                onDismiss = {
                    showListSharing = false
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

        if (
            !showListSharing &&
            pendingInvitations.isNotEmpty()
        ) {
            val invitation =
                targetedInvitationId
                    ?.let { targetId ->
                        pendingInvitations
                            .firstOrNull {
                                it.id == targetId
                            }
                    }
                    ?: pendingInvitations.first()

            val listTypeDescription =
                when (invitation.listKind) {
                    "SHOPPING" -> "Shopping list"
                    "TODO" -> "To-do list"
                    "DISCUSSION" -> "Discussion list"
                    else -> "list"
                }

            val invitationBusy =
                acceptingInvitationId != null ||
                    decliningInvitationId != null

            AlertDialog(
                onDismissRequest = {
                    /*
                     * Deliberately do nothing.
                     *
                     * A pending invitation remains pending until the user
                     * explicitly accepts or declines it.
                     */
                },
                title = {
                    Text("List invitation")
                },
                text = {
                    Column {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            ProfileAvatar(
                                avatarIcon =
                                    invitation.inviterAvatarIcon,
                                avatarColour =
                                    invitation.inviterAvatarColour,
                                size = 32.dp,
                                contentDescription =
                                    "${invitation.inviterDisplayName} avatar"
                            )

                            Spacer(
                                modifier = Modifier.width(10.dp)
                            )

                            Text(
                                text = invitation.inviterDisplayName,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(
                            modifier = Modifier.height(12.dp)
                        )

                        Text(
                            "You have been invited to join " +
                                invitation.listName +
                                ". This is a " +
                                listTypeDescription +
                                " that you can add items to and mark as done.\n\n" +
                                "Accepting the invitation gives you access to the list."
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            acceptingInvitationId = invitation.id

                            coroutineScope.launch {
                                try {
                                    val acceptedListId =
                                        invitationRepository.acceptInvitation(
                                            invitation.id
                                        )

                                    try {
                                        pushOutboxRepository.processPending()
                                    } catch (exception: Exception) {
                                        Log.w(
                                            "GoListGoPush",
                                            "Push outbox nudge failed",
                                            exception
                                        )
                                    }

                                    val loadedLists =
                                        listSyncRepository.discoverOnlineLists(
                                            dao = dao
                                        )

                                    lists.clear()
                                    itemsByList.clear()

                                    loadedLists.forEach { list ->
                                        lists.add(list)
                                        itemsByList[list.id] =
                                            mutableStateListOf<ItemEntity>().apply {
                                                addAll(
                                                    dao.loadItems(list.id)
                                                )
                                            }
                                    }

                                    pendingInvitations.remove(invitation)

                                    if (
                                        targetedInvitationId ==
                                        invitation.id
                                    ) {
                                        targetedInvitationId = null
                                    }

                                    val acceptedIndex =
                                        lists.indexOfFirst {
                                            it.id == acceptedListId
                                        }

                                    if (acceptedIndex >= 0) {
                                        pagerState.scrollToPage(
                                            acceptedIndex
                                        )
                                    }

                                    Toast.makeText(
                                        context,
                                        "Shared list added",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoInvitation",
                                        "Could not accept invitation",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not accept invitation",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    acceptingInvitationId = null
                                }
                            }
                        },
                        enabled = !invitationBusy
                    ) {
                        Text(
                            if (
                                acceptingInvitationId ==
                                invitation.id
                            ) {
                                "Accepting"
                            } else {
                                "Accept"
                            }
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            decliningInvitationId = invitation.id

                            coroutineScope.launch {
                                try {
                                    invitationRepository.declineInvitation(
                                        invitation.id
                                    )

                                    pendingInvitations.remove(invitation)

                                    if (
                                        targetedInvitationId ==
                                        invitation.id
                                    ) {
                                        targetedInvitationId = null
                                    }

                                    try {
                                        pushOutboxRepository.processPending()
                                    } catch (exception: Exception) {
                                        Log.w(
                                            "GoListGoPush",
                                            "Push outbox nudge failed after decline",
                                            exception
                                        )
                                    }
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoInvitation",
                                        "Could not decline invitation",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not decline invitation",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    decliningInvitationId = null
                                }
                            }
                        },
                        enabled = !invitationBusy
                    ) {
                        Text(
                            if (
                                decliningInvitationId ==
                                invitation.id
                            ) {
                                "Declining"
                            } else {
                                "Decline"
                            }
                        )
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

                                    val ownedListIds =
                                        lists
                                            .filter {
                                                it.onlineState == "ONLINE_OWNER"
                                            }
                                            .map { it.id }

                                    authRepository.deleteOnlineAccount()

                                    dao.deleteListAccountsForAccount(accountId)

                                    ownedListIds.forEach { listId ->
                                        dao.deleteList(listId)
                                    }

                                    try {
                                        authRepository.signOut()
                                    } catch (exception: Exception) {
                                        Log.w(
                                            "GoListGoAuth",
                                            "Sign out after account deletion failed",
                                            exception
                                        )
                                    }

                                    store.saveActivePushUserId(null)

                                    pendingInvitations.clear()
                                    acceptingInvitationId = null

                                    val loadedLists =
                                        dao.loadVisibleLists(null)

                                    lists.clear()
                                    itemsByList.clear()

                                    loadedLists.forEach { list ->
                                        lists.add(list)
                                        itemsByList[list.id] =
                                            mutableStateListOf<ItemEntity>().apply {
                                                addAll(dao.loadItems(list.id))
                                            }
                                    }

                                    showDeleteAccount = false

                                    Toast.makeText(
                                        context,
                                        "Online account deleted",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } catch (exception: Exception) {
                                    Log.e(
                                        "GoListGoAuth",
                                        "Online account deletion failed",
                                        exception
                                    )

                                    Toast.makeText(
                                        context,
                                        "Could not delete online account",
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

                                lists.add(list)
                                itemsByList[list.id] =
                                    mutableStateListOf<ItemEntity>()

                                showNewListDialog = false

                                pagerState.requestScrollToPage(
                                    lists.lastIndex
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
                                    val deleteIndex =
                                        lists.indexOfFirst {
                                            it.id == deleteList.id
                                        }

                                    itemsByList.remove(deleteList.id)

                                    if (deleteIndex >= 0) {
                                        lists.removeAt(deleteIndex)
                                    }

                                    deleteListId = null

                                    if (lists.isNotEmpty()) {
                                        val preservedIndex =
                                            selectedListId?.let { id ->
                                                indexByListId[id]
                                            }
                                        val targetIndex =
                                            preservedIndex
                                                ?: deleteIndex.coerceIn(
                                                    0,
                                                    lists.lastIndex
                                                )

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
                val affectedItems =
                    currentItems
                        ?.filter { it.completed }
                        ?.toList()
                        ?: emptyList()

                if (affectedItems.isNotEmpty()) {
                    val operationTime =
                        System.currentTimeMillis()

                    affectedItems.forEach { item ->
                        val index =
                            currentItems?.indexOfFirst {
                                it.id == item.id
                            } ?: -1

                        if (index >= 0) {
                            val updatedItem =
                                item.copy(
                                    completed = false,
                                    updatedAt = operationTime
                                )

                            currentItems?.set(
                                index,
                                updatedItem
                            )

                            coroutineScope.launch {
                                persistItemUpdate(
                                    list = currentList,
                                    item = updatedItem
                                )
                            }
                        }
                    }

                    coroutineScope.launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message = "All items unchecked",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )

                        if (
                            result ==
                            SnackbarResult.ActionPerformed
                        ) {
                            val undoTime =
                                System.currentTimeMillis()

                            affectedItems.forEach { originalItem ->
                                val index =
                                    currentItems?.indexOfFirst {
                                        it.id == originalItem.id
                                    } ?: -1

                                if (index >= 0) {
                                    val currentItem =
                                        currentItems?.getOrNull(index)

                                    if (
                                        currentItem != null &&
                                        !currentItem.completed &&
                                        currentItem.updatedAt ==
                                        operationTime
                                    ) {
                                        val restoredItem =
                                            currentItem.copy(
                                                completed = true,
                                                updatedAt = undoTime
                                            )

                                        currentItems?.set(
                                            index,
                                            restoredItem
                                        )

                                        coroutineScope.launch {
                                            persistItemUpdate(
                                                list = currentList,
                                                item = restoredItem
                                            )
                                        }
                                    }
                                }
                            }
                        }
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
                                    sharingListId = currentList.id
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
                                            indexByListId[targetListId]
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
                                            indexByListId[targetListId]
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
                                            sharingListId = list.id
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
                                coroutineScope.launch {
                                    dao.insertItem(item)

                                    if (list.onlineState != "LOCAL") {
                                        try {
                                            listSyncRepository.upsertItem(
                                                item = item,
                                                originClientId = clientInstanceId
                                            )
                                        } catch (exception: Exception) {
                                            Log.e(
                                                "GoListGoSync",
                                                "Item push failed after add id=${item.id} list=${list.id}: ${exception::class.simpleName}"
                                            )
                                        }
                                    }
                                }
                            },
                            onItemUpdated = { item ->
                                coroutineScope.launch {
                                    persistItemUpdate(
                                        list = list,
                                        item = item
                                    )
                                }
                            },
                            onReorderCommitted = {
                                changedItems, movedItemId, baseOrderIds, targetOrderIds ->
                                check(movedItemId in baseOrderIds)
                                check(movedItemId in targetOrderIds)

                                coroutineScope.launch {
                                    if (list.onlineState == "LOCAL") {
                                        reorderWriteMutex.withLock {
                                            dao.updateItems(
                                                changedItems
                                            )
                                        }

                                        return@launch
                                    }

                                    val accountId =
                                        authRepository.currentUserId()

                                    if (accountId == null) {
                                        Log.e(
                                            "GoListGoSync",
                                            "Cannot enqueue online reorder without an active account list=${list.id}"
                                        )

                                        reorderWriteMutex.withLock {
                                            dao.updateItems(
                                                changedItems
                                            )
                                        }

                                        return@launch
                                    }

                                    val byId =
                                        items.associateBy { it.id }

                                    val movedItem =
                                        byId[movedItemId]
                                            ?: return@launch

                                    val targetGroup =
                                        targetOrderIds.filter { itemId ->
                                            byId[itemId]?.completed ==
                                                movedItem.completed
                                        }

                                    val movedIndex =
                                        targetGroup.indexOf(
                                            movedItemId
                                        )

                                    val operation =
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
                                                encodeReorderIds(
                                                    baseOrderIds
                                                ),
                                            targetOrderJson =
                                                encodeReorderIds(
                                                    targetOrderIds
                                                ),
                                            createdAt =
                                                System.currentTimeMillis()
                                        )

                                    reorderWriteMutex.withLock {
                                        dao.saveReorderAndEnqueue(
                                            changedItems =
                                                changedItems,
                                            operation =
                                                operation
                                        )
                                    }

                                    drainPendingReorders(
                                        accountId
                                    )
                                }
                            },
                            onItemDeleted = { item ->
                                coroutineScope.launch {
                                    if (list.onlineState == "LOCAL") {
                                        dao.deleteItem(item.id)
                                    } else {
                                        val now = System.currentTimeMillis()
                                        val deletedItem =
                                            item.copy(
                                                updatedAt = now,
                                                deletedAt = now,
                                                updatedByUserId =
                                                    authRepository.currentUserId()
                                            )

                                        dao.updateItem(deletedItem)

                                        try {
                                            listSyncRepository.deleteOnlineItem(
                                                itemId = item.id,
                                                originClientId = clientInstanceId
                                            )
                                        } catch (exception: Exception) {
                                            Log.e(
                                                "GoListGoSync",
                                                "Item tombstone push failed id=${item.id} list=${list.id}: ${exception::class.simpleName}"
                                            )
                                        }
                                    }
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

        sharingListId?.let { listId ->
            val list = lists.firstOrNull { it.id == listId }
            if (list != null) {
                val isLocal = list.onlineState == "LOCAL"
                val isOwner = isLocal || list.onlineState == "ONLINE_OWNER"
                val busy = sendingInvitation || makingOnlineListId != null
                val info = sharedListInfo
                val email = invitationEmail.trim().lowercase()
                val duplicateMember = info?.members?.any {
                    it.email?.trim()?.equals(email, ignoreCase = true) == true
                } == true
                val duplicatePending = info?.pendingInvitations?.any {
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
                                    sharingListId = null
                                    invitationEmail = ""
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
                            if (!isLocal) Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(bottom = 12.dp)
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (isLocal) R.drawable.ic_share_device
                                        else R.drawable.ic_share_cloud
                                    ),
                                    contentDescription = null,
                                    tint = if (isLocal)
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    if (isLocal) "On this device"
                                    else "Available online",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isLocal) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_share_device),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text("Not shared yet", fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Text("People with access", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(8.dp))
                            when {
                                !authState.isSignedIn -> Text("Sign in to share this list")
                                isLocal -> Text(
                                    "Invite someone to use this list with you",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                sharedListInfoLoading && info == null -> Text("Loading members")
                                sharedListInfoError != null -> {
                                    Text(sharedListInfoError ?: "Could not load sharing details")
                                    TextButton(onClick = { reloadSharingInfo(list.id) }) {
                                        Text("Retry")
                                    }
                                }
                                info != null -> {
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
                                                ProfileAvatar(
                                                    avatarIcon = member.avatarIcon,
                                                    avatarColour = member.avatarColour,
                                                    size = 36.dp,
                                                    contentDescription = "${member.displayName} avatar"
                                                )
                                                Spacer(Modifier.width(12.dp))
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
                                            }
                                        }
                                    }
                                }
                            }
                            if (isOwner && info != null && info.pendingInvitations.isNotEmpty()) {
                                Spacer(Modifier.height(20.dp))
                                Text("Pending invitations", fontWeight = FontWeight.SemiBold)
                                info.pendingInvitations.forEach { pending ->
                                    Text(
                                        pending.invitedEmail,
                                        modifier = Modifier.padding(vertical = 6.dp)
                                    )
                                }
                            }
                            if (isOwner && authState.isSignedIn) {
                                Spacer(Modifier.height(if (isLocal) 14.dp else 24.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(if (isLocal) 12.dp else 20.dp))
                                Text("Invite someone", fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = invitationEmail,
                                    onValueChange = { invitationEmail = it },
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
                                            (isLocal || (!sharedListInfoLoading &&
                                                sharedListInfoError == null && info != null)),
                                        onClick = {
                                            if (sendingInvitation) return@Button
                                            val targetEmail = invitationEmail.trim().lowercase()
                                            // Re-check the current state on tap before any network call.
                                            if (targetEmail.isBlank() ||
                                                info?.pendingInvitations?.any {
                                                    it.invitedEmail.equals(targetEmail, true)
                                                } == true ||
                                                info?.members?.any {
                                                    it.email?.equals(targetEmail, true) == true
                                                } == true ||
                                                authState.email?.equals(targetEmail, true) == true
                                            ) return@Button
                                            sendingInvitation = true
                                            coroutineScope.launch {
                                                try {
                                                    if (isLocal) {
                                                        makeListAvailableOnline(
                                                            list,
                                                            itemsByList[list.id]?.toList()
                                                                ?: emptyList()
                                                        )
                                                    }
                                                    invitationRepository.sendInvitation(
                                                        listId = list.id,
                                                        email = targetEmail
                                                    )
                                                    invitationEmail = ""
                                                    Toast.makeText(
                                                        context, "Invitation sent", Toast.LENGTH_SHORT
                                                    ).show()
                                                } catch (exception: CancellationException) {
                                                    throw exception
                                                } catch (exception: Exception) {
                                                    Log.e(
                                                        "GoListGoSharing",
                                                        "Could not send invitation", exception
                                                    )
                                                    Toast.makeText(
                                                        context,
                                                        "Could not send invitation. Check sharing details",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                } finally {
                                                    sendingInvitation = false
                                                    reloadSharingInfo(list.id)
                                                }
                                            }
                                        }
                                    ) { Text(if (busy) "Sending" else "Send invitation") }
                                }
                            }
                        }
                    }
                }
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

@Composable
private fun ListScreen(
    listId: String,
    kind: ListKind,
    onlineState: String,
    currentUserId: String?,
    profileRepository: ProfileRepository,
    items: MutableList<ItemEntity>,
    hasCompletedItems: Boolean,
    onUncheckAll: () -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    fontScale: Float,
    onFontScaleChange: (Float) -> Unit,
    onItemAdded: (ItemEntity) -> Unit,
    onItemUpdated: (ItemEntity) -> Unit,
    onReorderCommitted: (
        changedItems: List<ItemEntity>,
        movedItemId: String,
        baseOrderIds: List<String>,
        targetOrderIds: List<String>
    ) -> Unit,
    onItemDeleted: (ItemEntity) -> Unit

) {
    var creatorProfiles by remember {
        mutableStateOf<Map<String, Profile>>(emptyMap())
    }

    val creatorUserIds =
        if (onlineState != "LOCAL") {
            items
                .mapNotNull { it.createdByUserId }
                .toSet()
        } else {
            emptySet()
        }

    LaunchedEffect(creatorUserIds) {
        creatorProfiles =
            if (creatorUserIds.isEmpty()) {
                emptyMap()
            } else {
                try {
                    profileRepository.loadProfiles(creatorUserIds)
                } catch (exception: Exception) {
                    Log.e(
                        "GoListGoProfile",
                        "Could not load item creator profiles",
                        exception
                    )
                    emptyMap()
                }
            }
    }
    var description by remember(kind) { mutableStateOf("") }
    var quantityText by remember(kind) { mutableStateOf("1") }
    var pendingDuplicateItem by remember(listId) {
        mutableStateOf<ItemEntity?>(null)
    }
    var editingItemId by remember(listId) {
        mutableStateOf<String?>(null)
    }
    // Only the visual order changes during a gesture. Room is updated on release.
    var draggedItemId by remember(listId) { mutableStateOf<String?>(null) }
    var dragOrderIds by remember(listId) { mutableStateOf<List<String>?>(null) }
    var dragStartOrderIds by remember(listId) { mutableStateOf<List<String>>(emptyList()) }
    var pendingScrollItemId by remember(listId) {
        mutableStateOf<String?>(null)
    }

    val visualCompletedOverrides = remember(listId) {
        mutableStateMapOf<String, Boolean>()
    }
    val visualToggleGenerations = remember(listId) {
        mutableStateMapOf<String, Int>()
    }
    val itemAnimationScope = rememberCoroutineScope()

    val descriptionFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val hapticFeedback = LocalHapticFeedback.current

    val currentScale by rememberUpdatedState(fontScale)
    val currentOnScaleChange by rememberUpdatedState(onFontScaleChange)

    val pinchModifier = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            var pinching = false
            var gestureScale = currentScale

            while (true) {
                val event = awaitPointerEvent()
                val pressedCount = event.changes.count { it.pressed }

                if (pressedCount >= 2) {
                    if (!pinching) {
                        pinching = true
                        gestureScale = currentScale
                    }

                    gestureScale = (
                        gestureScale * event.calculateZoom()
                    ).coerceIn(
                        GoListGoStore.MIN_FONT_SCALE,
                        GoListGoStore.MAX_FONT_SCALE
                    )

                    currentOnScaleChange(gestureScale)
                }

                if (pinching) {
                    event.changes.forEach { it.consume() }
                }

                if (event.changes.none { it.pressed }) {
                    break
                }
            }
        }
    }

    fun commitItem(item: ItemEntity) {
        pendingDuplicateItem = null
        items.add(item)
        onItemAdded(item)
        pendingScrollItemId = item.id

        description = ""

        if (kind == ListKind.SHOPPING) {
            quantityText = "1"
        }
    }

    fun addItem() {
        val trimmedDescription = description.trim()

        if (trimmedDescription.isEmpty()) {
            return
        }

        val quantity =
            if (kind == ListKind.SHOPPING) {
                quantityText.toIntOrNull()?.coerceAtLeast(1) ?: 1
            } else {
                null
            }

        val now = System.currentTimeMillis()
        val attributionUserId =
            if (onlineState != "LOCAL") {
                currentUserId
            } else {
                null
            }

        val item = ItemEntity(
            id = UUID.randomUUID().toString(),
            listId = listId,
            description = trimmedDescription,
            quantity = quantity,
            completed = false,
            position = (items.minOfOrNull { it.position } ?: 10) - 10,
            createdAt = now,
            updatedAt = now,
            createdByUserId = attributionUserId,
            updatedByUserId = attributionUserId
        )

        val duplicateExists =
            items.any { existingItem ->
                existingItem.description.trim().equals(
                    trimmedDescription,
                    ignoreCase = true
                )
            }

        if (duplicateExists) {
            pendingDuplicateItem = item
            return
        }

        commitItem(item)
    }

    fun finishDrag(commit: Boolean) {
        val movedId = draggedItemId
        val finalOrder = dragOrderIds
        val originalOrder = dragStartOrderIds
        val changed = mutableListOf<ItemEntity>()

        if (commit && movedId != null && finalOrder != null &&
            finalOrder != originalOrder
        ) {
            val moved = items.firstOrNull { it.id == movedId }
            if (moved != null) {
                val byId = items.associateBy { it.id }
                // Keep the dragged item's relative position within its own
                // group, even if it was visually dragged across the boundary.
                // An unchecked item ends at the bottom of unchecked when
                // dragged into checked; a checked item ends at the top of
                // checked when dragged into unchecked.
                val rawItems = finalOrder.mapNotNull(byId::get)
                val boundedOrder = rawItems.filterNot { it.completed } +
                    rawItems.filter { it.completed }
                val group = boundedOrder.filter {
                    it.completed == moved.completed
                }
                val now = System.currentTimeMillis()
                group.forEachIndexed { index, original ->
                    val position = (index + 1) * 10
                    if (original.position != position) {
                        changed.add(original.copy(
                            position = position,
                            updatedAt = now,
                            updatedByUserId =
                                if (onlineState != "LOCAL") currentUserId else null
                        ))
                    }
                }
            }
        }

        // Preserve a stationary visible item's screen position during drop.
        val viewportAnchor = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { visible ->
                visible.key is String && visible.key != movedId
            }

        val finalVisualIds = if (commit && finalOrder != null) {
            val byId = items.associateBy { it.id }
            finalOrder.filter { byId[it]?.completed == false } +
                finalOrder.filter { byId[it]?.completed == true }
        } else {
            originalOrder
        }

        // One snapshot prevents a momentary return to the old visual ordering.
        Snapshot.withMutableSnapshot {
            changed.forEach { updated ->
                val index = items.indexOfFirst { it.id == updated.id }
                if (index >= 0) items[index] = updated
            }
            dragOrderIds = null
            dragStartOrderIds = emptyList()
            draggedItemId = null
        }
        if (viewportAnchor != null) {
            val anchorIndex =
                finalVisualIds.indexOf(viewportAnchor.key as String)

            if (anchorIndex >= 0) {
                listState.requestScrollToItem(
                    index = anchorIndex,
                    scrollOffset = -viewportAnchor.offset
                )
            }
        }

        if (changed.isNotEmpty() && movedId != null) {
            onReorderCommitted(
                changed,
                movedId,
                originalOrder.toList(),
                finalVisualIds.toList()
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(pinchModifier)
    ) {
        Column {
            EntryRow(
                    kind = kind,
                    description = description,
                    onDescriptionChange = { description = it },
                    quantityText = quantityText,
                    onQuantityChange = { value ->
                        quantityText = value.filter(Char::isDigit)
                    },
                    descriptionFocusRequester = descriptionFocusRequester,
                    fontScale = fontScale,
                    onAdd = ::addItem
                )

                if (items.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = hasCompletedItems,
                            enabled = hasCompletedItems,
                            onCheckedChange = {
                                onUncheckAll()
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.primary,
                                uncheckedColor = MaterialTheme.colorScheme.outline,
                                checkmarkColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )

                        if (kind == ListKind.SHOPPING) {
                            Text(
                                text = "Qty",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(48.dp)
                            )
                        }

                        Text(
                            text = "Item",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    HorizontalDivider()
                }
        }

        val displayedItems =
            remember(
                items.toList(),
                visualCompletedOverrides.toMap()
            ) {
                val orderedItems =
                    items.sortedWith(
                        compareBy<ItemEntity> { it.position }
                            .thenBy { it.createdAt }
                    )

                orderedItems.filterNot { item ->
                    visualCompletedOverrides[item.id]
                        ?: item.completed
                } +
                    orderedItems.filter { item ->
                        visualCompletedOverrides[item.id]
                            ?: item.completed
                    }
            }

        val visualItems = dragOrderIds?.let { order ->
            val byId = displayedItems.associateBy { it.id }
            order.mapNotNull(byId::get) +
                displayedItems.filter { it.id !in order }
        } ?: displayedItems
        val latestVisualItems by rememberUpdatedState(visualItems)

        // onMove must update the visible list synchronously. Never launch a
        // coroutine from here: the library explicitly requires immediate updates.
        val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
            val order = (dragOrderIds ?: latestVisualItems.map { it.id }).toMutableList()
            val fromIndex = order.indexOf(from.key as? String)
            val rawTarget = order.indexOf(to.key as? String)
            if (fromIndex >= 0 && rawTarget >= 0 && fromIndex != rawTarget) {
                // Let Reorderable track the finger without boundary corrections.
                // The checked/unchecked boundary is enforced once, on release.
                order.add(rawTarget, order.removeAt(fromIndex))
                dragOrderIds = order
            }
        }

        LaunchedEffect(
            pendingScrollItemId,
            visualItems
        ) {
            val targetId = pendingScrollItemId

            if (
                targetId != null &&
                visualItems.firstOrNull()?.id == targetId
            ) {
                listState.scrollToItem(0)
                pendingScrollItemId = null
            }
        }

        LaunchedEffect(
            editingItemId,
            displayedItems
        ) {
            val targetId = editingItemId

            if (targetId != null) {
                delay(300)

                val targetIndex =
                    visualItems.indexOfFirst {
                        it.id == targetId
                    }

                if (targetIndex >= 0) {
                    listState.animateScrollToItem(targetIndex)
                }
            }
        }

        val resizeHintHeightPx =
            with(LocalDensity.current) {
                48.dp.roundToPx()
            }

        val showResizeHint by remember(
            listState,
            resizeHintHeightPx,
            displayedItems.size
        ) {
            derivedStateOf {
                val layoutInfo = listState.layoutInfo
                val visibleItems = layoutInfo.visibleItemsInfo

                if (displayedItems.isEmpty() || visibleItems.isEmpty()) {
                    true
                } else {
                    val lastVisibleItem = visibleItems.last()

                    lastVisibleItem.index == displayedItems.lastIndex &&
                        lastVisibleItem.offset + lastVisibleItem.size <=
                            layoutInfo.viewportEndOffset - resizeHintHeightPx
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
        ) {
            val defaultDragViewConfiguration =
                androidx.compose.ui.platform.LocalViewConfiguration.current
            val quickDragViewConfiguration = remember(defaultDragViewConfiguration) {
                object : androidx.compose.ui.platform.ViewConfiguration by
                    defaultDragViewConfiguration {
                    override val longPressTimeoutMillis: Long = 100L
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalViewConfiguration provides
                    quickDragViewConfiguration
            ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    bottom = if (editingItemId != null) 180.dp else 0.dp
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items = visualItems, key = { it.id }) { item ->
                    ReorderableItem(reorderableState, key = item.id) { isDragging ->
                        val elevation by animateDpAsState(
                            targetValue = if (isDragging) 8.dp else 0.dp,
                            label = "picked-up-item-elevation"
                        )
                        Surface(
                            shadowElevation = elevation,
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .longPressDraggableHandle(
                                    onDragStarted = {
                                        draggedItemId = item.id
                                        dragStartOrderIds = latestVisualItems.map { it.id }
                                        dragOrderIds = dragStartOrderIds
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.LongPress
                                        )
                                    },
                                    onDragStopped = {
                                        if (draggedItemId == item.id) finishDrag(true)
                                    }
                                )
                        ) {
                            Column {
                        ListItemRow(
                            item = item,
                            kind = kind,
                            creatorName =
                                if (onlineState != "LOCAL") {
                                    item.createdByUserId?.let {
                                        creatorProfiles[it]?.displayName
                                    }
                                } else {
                                    null
                                },
                            fontScale = fontScale,
                            onEditingChange = { isEditing ->
                                editingItemId =
                                    if (isEditing) {
                                        item.id
                                    } else if (editingItemId == item.id) {
                                        null
                                    } else {
                                        editingItemId
                                    }
                            },
                            onUpdate = { newDescription, newQuantity ->
                                val index =
                                    items.indexOfFirst {
                                        it.id == item.id
                                    }

                                if (index >= 0) {
                                    val updatedItem = item.copy(
                                        description = newDescription,
                                        quantity = newQuantity,
                                        updatedAt = System.currentTimeMillis(),
                                        updatedByUserId =
                                            if (onlineState != "LOCAL") {
                                                currentUserId
                                            } else {
                                                null
                                            }
                                    )

                                    items[index] = updatedItem
                                    onItemUpdated(updatedItem)
                                }
                            },
                            onToggle = {
                                val index =
                                    items.indexOfFirst {
                                        it.id == item.id
                                    }

                                if (index >= 0) {
                                    val oldCompleted =
                                        visualCompletedOverrides[item.id]
                                            ?: item.completed
                                    val updatedItem = item.copy(
                                        completed = !item.completed,
                                        updatedAt = System.currentTimeMillis(),
                                        updatedByUserId =
                                            if (onlineState != "LOCAL") {
                                                currentUserId
                                            } else {
                                                null
                                            }
                                    )

                                    visualCompletedOverrides[item.id] =
                                        oldCompleted

                                    val generation =
                                        (visualToggleGenerations[item.id] ?: 0) + 1

                                    visualToggleGenerations[item.id] =
                                        generation

                                    items[index] = updatedItem
                                    onItemUpdated(updatedItem)

                                    itemAnimationScope.launch {
                                        delay(250)

                                        if (
                                            visualToggleGenerations[item.id] ==
                                            generation
                                        ) {
                                            visualCompletedOverrides.remove(
                                                item.id
                                            )
                                            visualToggleGenerations.remove(
                                                item.id
                                            )
                                        }
                                    }
                                }
                            },
                            onDelete = {
                                visualCompletedOverrides.remove(item.id)
                                visualToggleGenerations.remove(item.id)
                                items.removeAll { it.id == item.id }
                                onItemDeleted(item)
                            }
                        )

                        HorizontalDivider()
                            }
                        }
                    }
                }
            }
            }

            if (showResizeHint) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Pinch anywhere on the list to resize text",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    pendingDuplicateItem?.let { duplicateItem ->
        AlertDialog(
            onDismissRequest = {
                pendingDuplicateItem = null
            },
            title = {
                Text("Item already exists")
            },
            text = {
                Text("This item is already on the list")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        commitItem(duplicateItem)
                    }
                ) {
                    Text("Add anyway")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingDuplicateItem = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EntryRow(
    kind: ListKind,
    description: String,
    onDescriptionChange: (String) -> Unit,
    quantityText: String,
    onQuantityChange: (String) -> Unit,
    descriptionFocusRequester: FocusRequester,
    fontScale: Float,
    onAdd: () -> Unit
) {
    var quantityFieldValue by remember(quantityText) {
        mutableStateOf(
            TextFieldValue(
                text = quantityText,
                selection = TextRange(quantityText.length)
            )
        )
    }

    var quantityFocused by remember { mutableStateOf(false) }
    var descriptionFocused by remember { mutableStateOf(false) }

    LaunchedEffect(quantityFocused) {
        if (quantityFocused) {
            delay(50)

            quantityFieldValue = quantityFieldValue.copy(
                selection = TextRange(
                    0,
                    quantityFieldValue.text.length
                )
            )
        }
    }

    val entryTextStyle = TextStyle(
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = entryFieldSp(16f, fontScale),
        lineHeight = entryFieldSp(16f, fontScale)
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (kind == ListKind.SHOPPING) {
            BasicTextField(
                value = quantityFieldValue,
                onValueChange = { newValue ->
                    val digits = newValue.text.filter(Char::isDigit)

                    quantityFieldValue = newValue.copy(
                        text = digits,
                        selection = TextRange(
                            newValue.selection.start.coerceAtMost(digits.length),
                            newValue.selection.end.coerceAtMost(digits.length)
                        )
                    )

                    onQuantityChange(digits)
                },
                singleLine = true,
                textStyle = entryTextStyle,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next
                ),
                keyboardActions = KeyboardActions(
                    onNext = {
                        descriptionFocusRequester.requestFocus()
                    }
                ),
                modifier = Modifier
                    .width(48.dp)
                    .height(48.dp)
                    .border(
                        width = if (quantityFocused) 2.dp else 1.dp,
                        color = if (quantityFocused) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        shape = MaterialTheme.shapes.small
                    )
                    .onFocusChanged { focusState ->
                        quantityFocused = focusState.isFocused
                    },
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        innerTextField()
                    }
                }
            )
        }

        BasicTextField(
            value = description,
            onValueChange = onDescriptionChange,
            singleLine = true,
            textStyle = entryTextStyle,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { onAdd() }
            ),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .border(
                    width = if (descriptionFocused) 2.dp else 1.dp,
                    color = if (descriptionFocused) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                    shape = MaterialTheme.shapes.small
                )
                .focusRequester(descriptionFocusRequester)
                .onFocusChanged { focusState ->
                    descriptionFocused = focusState.isFocused
                },
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (description.isEmpty()) {
                        Text(
                            text = if (kind == ListKind.SHOPPING) {
                                "Item"
                            } else {
                                "To-do item"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = entryFieldSp(16f, fontScale),
                            lineHeight = entryFieldSp(16f, fontScale)
                        )
                    }

                    innerTextField()
                }
            }
        )

        Button(
            onClick = onAdd,
            modifier = Modifier.height(40.dp)
        ) {
            Text(
                text = "Add",
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun ListItemRow(
    item: ItemEntity,
    kind: ListKind,
    creatorName: String?,
    fontScale: Float,
    onEditingChange: (Boolean) -> Unit,
    onUpdate: (String, Int?) -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    var editing by remember(item.id) { mutableStateOf(false) }
    var itemMenuExpanded by remember(item.id) { mutableStateOf(false) }
    var editDescription by remember(item.id, item.description) {
        mutableStateOf(
            TextFieldValue(
                text = item.description,
                selection = TextRange(item.description.length)
            )
        )
    }
    var editQuantity by remember(item.id, item.quantity) {
        mutableStateOf(item.quantity?.toString().orEmpty())
    }
    var editQuantityFieldValue by remember(item.id, item.quantity) {
        val initialValue = item.quantity?.toString().orEmpty()

        mutableStateOf(
            TextFieldValue(
                text = initialValue,
                selection = TextRange(initialValue.length)
            )
        )
    }

    var editQuantityFocused by remember { mutableStateOf(false) }
    var focusQuantityOnEdit by remember(item.id) {
        mutableStateOf(false)
    }
    val editDescriptionFocusRequester = remember { FocusRequester() }
    val editQuantityFocusRequester = remember { FocusRequester() }
    val editBringIntoViewRequester = remember {
        BringIntoViewRequester()
    }

    LaunchedEffect(editQuantityFocused) {
        if (editQuantityFocused) {
            delay(50)

            editQuantityFieldValue = editQuantityFieldValue.copy(
                selection = TextRange(
                    0,
                    editQuantityFieldValue.text.length
                )
            )
        }
    }

    LaunchedEffect(
        editing,
        focusQuantityOnEdit
    ) {
        if (editing) {
            if (
                focusQuantityOnEdit &&
                kind == ListKind.SHOPPING
            ) {
                editQuantityFocusRequester.requestFocus()
            } else {
                editDescriptionFocusRequester.requestFocus()
            }

            delay(350)
            editBringIntoViewRequester.bringIntoView()
        }
    }

    fun cancelEdit() {
        editDescription = TextFieldValue(
            text = item.description,
            selection = TextRange(item.description.length)
        )
        editQuantity = item.quantity?.toString().orEmpty()
        editQuantityFieldValue = TextFieldValue(
            text = editQuantity,
            selection = TextRange(editQuantity.length)
        )
        editing = false
        onEditingChange(false)
    }

    BackHandler(enabled = editing) {
        cancelEdit()
    }

    fun saveEdit() {
        val newDescription = editDescription.text.trim()

        if (newDescription.isEmpty()) {
            return
        }

        val newQuantity =
            if (kind == ListKind.SHOPPING) {
                editQuantity.toIntOrNull()?.coerceAtLeast(1) ?: 1
            } else {
                null
            }

        onUpdate(newDescription, newQuantity)
        editing = false
        onEditingChange(false)
    }

    val editTextSize = (16f * fontScale).coerceAtMost(22f)
    val editFieldHeight = (
        56f + ((editTextSize - 16f) * 2f)
    ).dp
    val editQuantityWidth = (
        48f + ((editTextSize - 16f) * 1.2f)
    ).dp

    if (editing) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(editBringIntoViewRequester)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = item.completed,
                    onCheckedChange = { onToggle() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        uncheckedColor = MaterialTheme.colorScheme.outline,
                        checkmarkColor = MaterialTheme.colorScheme.onPrimary
                    )
                )

                if (kind == ListKind.SHOPPING) {
                    OutlinedTextField(
                        value = editQuantityFieldValue,
                        onValueChange = { newValue ->
                            val digits = newValue.text.filter(Char::isDigit)

                            editQuantityFieldValue = newValue.copy(
                                text = digits,
                                selection = TextRange(
                                    newValue.selection.start.coerceAtMost(digits.length),
                                    newValue.selection.end.coerceAtMost(digits.length)
                                )
                            )

                            editQuantity = digits
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = editTextSize.sp
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        modifier = Modifier
                            .width(editQuantityWidth)
                            .heightIn(min = editFieldHeight)
                            .focusRequester(editQuantityFocusRequester)
                            .onFocusChanged { focusState ->
                                editQuantityFocused = focusState.isFocused
                            }
                    )
                }

                OutlinedTextField(
                    value = editDescription,
                    onValueChange = { editDescription = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = editTextSize.sp
                    ),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { saveEdit() }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = editFieldHeight)
                        .focusRequester(editDescriptionFocusRequester)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = { cancelEdit() }
                ) {
                    Text(
                        text = "Cancel",
                        fontSize = 13.sp
                    )
                }

                TextButton(onClick = { saveEdit() }) {
                    Text(
                        text = "Save",
                        fontSize = 13.sp
                    )
                }
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = item.completed,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.primary,
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                    checkmarkColor = MaterialTheme.colorScheme.onPrimary
                )
            )

            if (kind == ListKind.SHOPPING) {
                Text(
                    text = item.quantity?.toString().orEmpty(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = scaledSp(16f, fontScale),
                    textDecoration = if (item.completed) {
                        TextDecoration.LineThrough
                    } else {
                        TextDecoration.None
                    },
                    modifier = Modifier.width(48.dp)
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.description,
                    fontSize = scaledSp(16f, fontScale),
                    textDecoration = if (item.completed) {
                        TextDecoration.LineThrough
                    } else {
                        TextDecoration.None
                    },
                    color = if (item.completed) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f)
                )

            }

            Box {
                androidx.compose.material3.IconButton(
                    onClick = {
                        itemMenuExpanded = true
                    }
                ) {
                    Text(
                        text = "⋮",
                        fontSize = 24.sp
                    )
                }

                DropdownMenu(
                    expanded = itemMenuExpanded,
                    onDismissRequest = {
                        itemMenuExpanded = false
                    },
                    modifier = Modifier.width(180.dp)
                ) {
                    if (creatorName != null) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Added by $creatorName",
                                    fontSize = 14.sp
                                )
                            },
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.height(44.dp)
                        )
                    }

                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Edit",
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            itemMenuExpanded = false
                            editDescription = TextFieldValue(
                                text = item.description,
                                selection = TextRange(0, item.description.length)
                            )
                            focusQuantityOnEdit = false
                            editing = true
                            onEditingChange(true)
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
                        text = {
                            Text(
                                text = "Delete",
                                fontSize = 16.sp
                            )
                        },
                        onClick = {
                            itemMenuExpanded = false
                            onDelete()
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
}

private fun entryFieldSp(
    baseSize: Float,
    scale: Float
) = (baseSize * scale).coerceAtMost(22f).sp

private fun scaledSp(
    baseSize: Float,
    scale: Float
) = (baseSize * scale).sp
