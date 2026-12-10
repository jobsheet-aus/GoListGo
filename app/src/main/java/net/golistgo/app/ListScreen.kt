package net.golistgo.app
import androidx.compose.ui.text.style.TextAlign
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
internal fun ListScreen(
    contentsAvailable: Boolean,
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
    onItemUpdated: (
        ItemEntity,
        ItemChanges
    ) -> Unit,
    onReorderCommitted: (
        changedItems: List<ItemEntity>,
        movedItemId: String,
        baseOrderIds: List<String>,
        targetOrderIds: List<String>
    ) -> Unit,
    onItemDeleted: (ItemEntity) -> Unit

) {
    if (!contentsAvailable) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment =
                    Alignment.CenterHorizontally,
                verticalArrangement =
                    Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isRefreshing) {
                        "Synchronising list contents"
                    } else {
                        "List contents require synchronisation"
                    },
                    textAlign = TextAlign.Center
                )

                TextButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing
                ) {
                    Text("Synchronise")
                }
            }
        }

        return
    }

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
                            onUpdate = { changes ->
                                val index =
                                    items.indexOfFirst {
                                        it.id == item.id
                                    }

                                if (index >= 0) {
                                    if (!changes.isEmpty()) {
                                        val updatedItem =
                                            changes.applyTo(
                                                items[index],
                                                System.currentTimeMillis(),
                                                if (onlineState != "LOCAL") {
                                                    currentUserId
                                                } else {
                                                    null
                                                }
                                            )

                                        items[index] = updatedItem

                                        onItemUpdated(
                                            updatedItem,
                                            changes
                                        )
                                    }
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
                                    val changes = ItemChanges(
                                        completed = !items[index].completed
                                    )

                                    val updatedItem = changes.applyTo(
                                        items[index],
                                        System.currentTimeMillis(),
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
                                    onItemUpdated(
                                        updatedItem,
                                        changes
                                    )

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
    onUpdate: (ItemChanges) -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    var editing by remember(item.id) { mutableStateOf(false) }

    var editBaseline by remember(item.id) {
        mutableStateOf(
            ItemEditBaseline(
                item.description,
                item.quantity
            )
        )
    }
    var itemMenuExpanded by remember(item.id) { mutableStateOf(false) }
    var editDescription by remember(item.id) {
        mutableStateOf(
            TextFieldValue(
                text = item.description,
                selection = TextRange(item.description.length)
            )
        )
    }
    var editQuantity by remember(item.id) {
        mutableStateOf(item.quantity?.toString().orEmpty())
    }
    var editQuantityFieldValue by remember(item.id) {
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

        val changes = editBaseline.changes(
            newDescription,
            newQuantity
        )

        if (!changes.isEmpty()) {
            onUpdate(changes)
        }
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
                            editQuantity =
                                item.quantity?.toString().orEmpty()

                            editQuantityFieldValue = TextFieldValue(
                                text = editQuantity,
                                selection = TextRange(editQuantity.length)
                            )

                            focusQuantityOnEdit = false
                            editBaseline = ItemEditBaseline(
                                item.description,
                                item.quantity
                            )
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
