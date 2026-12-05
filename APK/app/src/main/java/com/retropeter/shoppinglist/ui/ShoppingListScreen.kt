@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.retropeter.shoppinglist.ui

import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.retropeter.shoppinglist.TransferFailure
import com.retropeter.shoppinglist.Action
import com.retropeter.shoppinglist.AppError
import com.retropeter.shoppinglist.Item
import com.retropeter.shoppinglist.LibraryPhoto
import com.retropeter.shoppinglist.PhotoRef
import com.retropeter.shoppinglist.PhotoSuggestions
import com.retropeter.shoppinglist.Word
import com.retropeter.shoppinglist.WordSuggestions
import com.retropeter.shoppinglist.PhotoProcessor
import com.retropeter.shoppinglist.PreparedPhoto
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.Screen
import com.retropeter.shoppinglist.ShareLinks
import com.retropeter.shoppinglist.ShoppingListViewModel
import com.retropeter.shoppinglist.UiMessage
import com.retropeter.shoppinglist.UiState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** Which dialog is open on the list screen. */
private sealed interface Editor {
    data object Add : Editor
    data class Edit(val item: Item) : Editor
    data class Photo(val item: Item) : Editor
    data object Rename : Editor
    data object Code : Editor
    data object Leave : Editor
    data object DeleteList : Editor
}

@Composable
fun ShoppingListScreen(
    vm: ShoppingListViewModel,
    state: UiState,
    snackbar: SnackbarHostState,
    onSettings: () -> Unit,
    onCreateList: () -> Unit,
    onJoinList: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    // Keyed on the list: an open edit/rename dialog must not carry over to
    // another list after a join or "list gone".
    var editor by remember(state.session) { mutableStateOf<Editor?>(null) }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    ListSelector(
                        state = state,
                        onSelect = vm::selectList,
                        onCreate = onCreateList,
                        onJoin = onJoinList,
                        onRename = { editor = Editor.Rename },
                        onDelete = { editor = Editor.DeleteList },
                        onUpload = vm::offerUpload,
                    )
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.action_settings))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            if (!state.connecting) {
                ExtendedFloatingActionButton(
                    onClick = { editor = Editor.Add },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_add)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Keep the last error while the banner animates out.
            var lastError by remember { mutableStateOf<AppError?>(null) }
            if (state.error != null) lastError = state.error
            AnimatedVisibility(visible = state.error != null) {
                lastError?.let { ErrorBanner(it, state.pendingChanges, onRetry = vm::refreshNow) }
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = vm::refreshNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val open = state.items.filterNot { it.done }
                val done = state.items.filter { it.done }
                val listState = rememberLazyListState()
                val haptics = LocalHapticFeedback.current
                // Only open items are reorderable; the hint, the done header and
                // done items are not targets.
                val reorder = rememberReorderableLazyListState(listState) { from, to ->
                    val target = to.key as? Long ?: return@rememberReorderableLazyListState
                    val moved = from.key as? Long ?: return@rememberReorderableLazyListState
                    if (open.any { it.id == target }) {
                        vm.dragMove(moved, target)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
                when {
                    state.connecting -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }

                    state.items.isEmpty() -> EmptyState()

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        // Bottom padding: the FAB must not cover the last row.
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(open, key = { it.id }) { item ->
                            ReorderableItem(reorder, key = item.id) { dragging ->
                                val elevation by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "drag")
                                ItemRow(
                                    item = item,
                                    vm = vm,
                                    onEdit = { editor = Editor.Edit(item) },
                                    onOpenPhoto = { editor = Editor.Photo(item) },
                                    swipe = state.swipeGestures,
                                    elevation = elevation,
                                    handle = {
                                        DragHandle(
                                            Modifier.draggableHandle(
                                                onDragStarted = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    vm.startDrag()
                                                },
                                                onDragStopped = { vm.finishDrag(item.id) },
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                        if (open.isNotEmpty()) {
                            item(key = "hint") {
                                Text(
                                    stringResource(R.string.hint_gestures),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(),
                                )
                            }
                        }
                        if (done.isNotEmpty()) {
                            item(key = "done-header") {
                                DoneHeader(
                                    count = done.size,
                                    onClear = vm::clearDone,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                            items(done, key = { it.id }) { item ->
                                ItemRow(
                                    item = item,
                                    vm = vm,
                                    onEdit = { editor = Editor.Edit(item) },
                                    onOpenPhoto = { editor = Editor.Photo(item) },
                                    swipe = state.swipeGestures,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val code = state.code
    when (val e = editor) {
        null -> Unit
        Editor.Add -> AddDialog(
            words = state.words,
            library = state.photos,
            loadThumb = vm::thumbnail,
            isCurrent = { vm.isCurrentSession(state.session) },
            onAddText = { if (vm.isCurrentSession(state.session)) vm.add(it) },
            onAddPhoto = { photo, caption, remember ->
                if (vm.isCurrentSession(state.session)) vm.addPhoto(photo, caption, remember, state.session)
            },
            onAddFromLibrary = { if (vm.isCurrentSession(state.session)) vm.addFromLibrary(it) },
            onDismiss = { editor = null },
        )
        is Editor.Edit -> ItemEditor(
            item = e.item,
            state = state,
            remembered = vm.isRemembered(e.item),
            onConfirm = { text, remember, target ->
                if (target.identity.apiUrl == state.apiUrl && target.identity.code == state.code) {
                    vm.edit(e.item, text, remember)
                    editor = null
                } else {
                    vm.transfer(e.item, target, text, remember) { editor = null }
                }
            },
            onDismiss = { vm.clearTransferError(); editor = null },
        )
        is Editor.Photo -> PhotoViewer(
            item = e.item,
            load = vm::fullImage,
            onDismiss = { editor = null },
        )
        Editor.Rename -> TextDialog(
            title = stringResource(R.string.rename_title),
            initial = state.name,
            label = stringResource(R.string.start_new_label),
            allowEmpty = false,
            maxLength = ShoppingListViewModel.MAX_LIST_NAME,
            confirmLabel = stringResource(R.string.dialog_save),
            onConfirm = vm::rename,
            onDismiss = { editor = null },
        )
        Editor.Code -> if (code != null) CodeDialog(code = code, onDismiss = { editor = null })
        Editor.Leave -> AlertDialog(
            onDismissRequest = { editor = null },
            title = { Text(stringResource(R.string.leave_title)) },
            text = { Text(stringResource(R.string.leave_body, state.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        editor = null
                        vm.leave()
                    },
                ) {
                    Text(stringResource(R.string.leave_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { editor = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
        Editor.DeleteList -> AlertDialog(
            onDismissRequest = { editor = null },
            title = { Text(stringResource(R.string.delete_list_title)) },
            text = {
                Text(stringResource(if (state.isLocal) R.string.delete_local_body else R.string.delete_list_body, state.name))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editor = null
                        vm.deleteList()
                    },
                ) {
                    Text(stringResource(R.string.delete_list_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { editor = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

@Composable
private fun DoneHeader(count: Int, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.section_done, count),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClear) {
            Text(stringResource(R.string.action_clear_done))
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            // PullToRefreshBox needs scrollable content to detect the pull.
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(96.dp))
        EmojiBadge("🧺", size = 96)
        Spacer(Modifier.height(20.dp))
        Text(
            stringResource(R.string.empty_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ErrorBanner(error: AppError, pending: Int, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Warning, contentDescription = null)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                val offline = error is AppError.Unreachable
                Text(
                    if (offline) stringResource(R.string.offline_banner) else errorText(error),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (pending > 0) {
                    Text(
                        pluralStringResource(R.plurals.offline_pending, pending, pending),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // Technical detail helps with setup problems (proxy, TLS, DNS).
                (error as? AppError.Unreachable)?.detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
            }
            IconButton(onClick = onRetry) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_retry))
            }
        }
    }
}
