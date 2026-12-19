package com.v2ray.ang.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import com.v2ray.ang.R
import com.v2ray.ang.dto.profile.ServerRowItem
import com.v2ray.ang.enums.profile.EConfigType
import com.v2ray.ang.ui.components.ItemDivider
import com.v2ray.ang.ui.components.LocalAppColors
import com.v2ray.ang.ui.components.ReorderableGridItem
import com.v2ray.ang.ui.components.ReorderableListItem
import com.v2ray.ang.ui.components.verticalScrollbar
import kotlinx.coroutines.flow.first
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState

private const val ServerRowContentType = "server-row"
private val SelectionGutterWidth = 10.dp
private val SelectionBarWidth = 4.dp
private val SelectionBarInset = 6.dp
private val SelectionBarVerticalPadding = 10.dp
private val RowIconSize = 24.dp
private val RowIconButtonSize = 36.dp
private val RowLineSpacing = 6.dp
private val SubscriptionBadgeSize = 24.dp
private const val SubscriptionBadgeAlpha = 0.2f

@Composable
fun GroupPagerPage(
    groupId: String,
    selectedGuid: String?,
    doubleColumnDisplay: Boolean,
    canReorder: Boolean,
    handles: MainScreenHandles,
    contentPadding: PaddingValues,
    query: String,
    modifier: Modifier = Modifier
) {
    val items = remember(groupId, handles) { handles.slices.servers(groupId) }
        .collectAsLazyPagingItems()

    // Report the first settled page (rows, an empty result, or an error). LazyPagingItems starts
    // with NotLoading(endOfPaginationReached = false) before any load, so "not Loading" alone
    // would fire too early. The ViewModel ignores repeats and gates prepare()/reportFullyDrawn().
    LaunchedEffect(items) {
        snapshotFlow {
            items.itemCount > 0 ||
                items.loadState.refresh is LoadState.Error ||
                items.loadState.append.endOfPaginationReached
        }.first { it }
        handles.dispatch(MainAction.FirstPageShown)
    }

    val callbacks = remember(handles) {
        ServerRowCallbacks(
            onSelect = { guid -> handles.dispatch(MainAction.SelectServer(guid)) },
            onEdit = { guid, type -> handles.dispatch(MainAction.EditServer(guid, type)) },
            onShare = { row -> handles.showDialog(MainDialog.Share(row, false)) },
            onMore = { row -> handles.showDialog(MainDialog.Share(row, true)) },
            onRemove = handles.requestRemove
        )
    }
    val showBadge = groupId.isEmpty()
    if (doubleColumnDisplay) {
        val gridState = remember(handles, groupId) { handles.scrollStates.grid(groupId) }
        ObserveGridScrollAnchor(groupId, query, items, handles.scrollStates, gridState, handles.dispatch)
        val reorderable = if (canReorder) {
            rememberReorderableLazyGridState(
                lazyGridState = gridState,
                scrollThresholdPadding = contentPadding
            ) { from, to ->
                val moved = from.key as? String ?: return@rememberReorderableLazyGridState
                moveServerAndAwaitPresentation(
                    MainAction.MoveServer(groupId, moved, to.index),
                    handles.dispatch,
                    snapshotFlow { items.itemSnapshotList.getOrNull(to.index)?.guid }
                )
            }
        } else null
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = modifier.fillMaxSize().verticalScrollbar(gridState),
            contentPadding = contentPadding
        ) {
            items(
                count = items.itemCount,
                key = items.itemKey { it.guid },
                contentType = items.itemContentType { ServerRowContentType }
            ) { index ->
                val row = items[index]
                if (row == null) {
                    ServerRowPlaceholder()
                } else {
                    val content: @Composable () -> Unit = {
                        Column {
                            ServerRow(row, row.guid == selectedGuid, showBadge, true, callbacks)
                            ItemDivider()
                        }
                    }
                    if (reorderable != null) {
                        ReorderableItem(reorderable, key = row.guid) { isDragging ->
                            ReorderableGridItem(scope = this, isDragging = isDragging) { content() }
                        }
                    } else content()
                }
            }
        }
    } else {
        val listState = remember(handles, groupId) { handles.scrollStates.list(groupId) }
        ObserveListScrollAnchor(groupId, query, items, handles.scrollStates, listState, handles.dispatch)
        val reorderable = if (canReorder) {
            rememberReorderableLazyListState(
                lazyListState = listState,
                scrollThresholdPadding = contentPadding
            ) { from, to ->
                val moved = from.key as? String ?: return@rememberReorderableLazyListState
                moveServerAndAwaitPresentation(
                    MainAction.MoveServer(groupId, moved, to.index),
                    handles.dispatch,
                    snapshotFlow { items.itemSnapshotList.getOrNull(to.index)?.guid }
                )
            }
        } else null
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize().verticalScrollbar(listState),
            contentPadding = contentPadding
        ) {
            items(
                count = items.itemCount,
                key = items.itemKey { it.guid },
                contentType = items.itemContentType { ServerRowContentType }
            ) { index ->
                val row = items[index]
                if (row == null) {
                    ServerRowPlaceholder()
                } else {
                    val content: @Composable () -> Unit = {
                        Column {
                            ServerRow(row, row.guid == selectedGuid, showBadge, false, callbacks)
                            ItemDivider()
                        }
                    }
                    if (reorderable != null) {
                        ReorderableItem(reorderable, key = row.guid) { isDragging ->
                            ReorderableListItem(scope = this, isDragging = isDragging) { content() }
                        }
                    } else content()
                }
            }
        }
    }
}

@Stable
class ServerRowCallbacks(
    val onSelect: (String) -> Unit,
    val onEdit: (String, EConfigType) -> Unit,
    val onShare: (ServerRowItem) -> Unit,
    val onMore: (ServerRowItem) -> Unit,
    val onRemove: (ServerRowItem) -> Unit
)

private class LongPressClickGuard {
    var suppressSelection = false
}

/** Observes the release without consuming events, leaving drag reordering and child buttons intact. */
private fun Modifier.trackLongPress(guard: LongPressClickGuard): Modifier = pointerInput(guard) {
    awaitEachGesture {
        guard.suppressSelection = false
        try {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    guard.suppressSelection =
                        change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                    // selectable handles release during Main; keep the guard until Final.
                    awaitPointerEvent(PointerEventPass.Final)
                    break
                }
            }
        } finally {
            // A drag or cancellation may not click; never suppress a later keyboard/accessibility click.
            guard.suppressSelection = false
        }
    }
}

/**
 * Mirrors the ServerRow skeleton so the scrollbar does not jump while a page loads:
 * icon-button row height plus three text lines at the same styles.
 */
@Composable
private fun ServerRowPlaceholder(modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            Spacer(Modifier.width(SelectionGutterWidth))
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Box(Modifier.height(RowIconButtonSize))
                Spacer(Modifier.height(RowLineSpacing))
                Text("", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Spacer(Modifier.height(RowLineSpacing))
                Text("", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
        ItemDivider()
    }
}

@Composable
private fun ServerRow(
    row: ServerRowItem,
    isSelected: Boolean,
    showSubscriptionBadge: Boolean,
    doubleColumnDisplay: Boolean,
    callbacks: ServerRowCallbacks,
    modifier: Modifier = Modifier
) {
    val clickGuard = remember { LongPressClickGuard() }
    val selectionColor = MaterialTheme.colorScheme.primary
    val bodyLarge = MaterialTheme.typography.bodyLarge
    val remarksStyle = remember(bodyLarge) {
        bodyLarge.copy(lineBreak = LineBreak.Paragraph)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .trackLongPress(clickGuard)
            .selectable(
                selected = isSelected,
                role = Role.RadioButton,
                onClick = {
                    if (!clickGuard.suppressSelection) callbacks.onSelect(row.guid)
                }
            )
            .drawBehind {
                if (isSelected) {
                    val inset = SelectionBarInset.toPx()
                    val barWidth = SelectionBarWidth.toPx()
                    val verticalPadding = SelectionBarVerticalPadding.toPx()
                    drawRect(
                        color = selectionColor,
                        topLeft = Offset(inset, verticalPadding),
                        size = Size(
                            width = barWidth,
                            height = (size.height - verticalPadding * 2).coerceAtLeast(0f)
                        )
                    )
                }
            }
    ) {
        Spacer(Modifier.width(SelectionGutterWidth))
        Column(
            Modifier
                .weight(1f)
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.remarks,
                    Modifier.weight(1f),
                    style = remarksStyle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (doubleColumnDisplay) {
                    IconButton({ callbacks.onMore(row) }, Modifier.size(RowIconButtonSize)) {
                        Icon(
                            painterResource(R.drawable.ic_more_vert_24dp),
                            stringResource(R.string.acc_more),
                            Modifier.size(RowIconSize)
                        )
                    }
                } else {
                    IconButton({ callbacks.onShare(row) }, Modifier.size(RowIconButtonSize)) {
                        Icon(
                            painterResource(R.drawable.ic_share_24dp),
                            stringResource(R.string.title_configuration_share),
                            Modifier.size(RowIconSize)
                        )
                    }
                    IconButton({ callbacks.onEdit(row.guid, row.configType) }, Modifier.size(RowIconButtonSize)) {
                        Icon(
                            painterResource(R.drawable.ic_edit_24dp),
                            stringResource(R.string.acc_edit),
                            Modifier.size(RowIconSize)
                        )
                    }
                    IconButton({ callbacks.onRemove(row) }, Modifier.size(RowIconButtonSize)) {
                        Icon(
                            painterResource(R.drawable.ic_delete_24dp),
                            stringResource(
                                R.string.acc_action_target,
                                stringResource(R.string.acc_delete),
                                row.remarks.ifBlank { row.guid }
                            ),
                            Modifier.size(RowIconSize)
                        )
                    }
                }
            }
            Spacer(Modifier.height(RowLineSpacing))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (showSubscriptionBadge && row.subscriptionBadge.isNotBlank()) {
                    Box(
                        Modifier
                            .size(SubscriptionBadgeSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = SubscriptionBadgeAlpha)),
                        Alignment.Center
                    ) {
                        Text(
                            row.subscriptionBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    row.statistics,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(RowLineSpacing))
            val delayText = if (row.testDelayMillis == 0L) {
                ""
            } else {
                stringResource(R.string.server_test_delay_value, row.testDelayMillis)
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    row.typeDescription,
                    modifier = Modifier.weight(1f, fill = true),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (delayText.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        delayText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.testDelayMillis < 0L) LocalAppColors.current.pingBad
                                else MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
