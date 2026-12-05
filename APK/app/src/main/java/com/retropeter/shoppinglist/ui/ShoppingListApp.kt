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

@Composable
fun ShoppingListApp(vm: ShoppingListViewModel) {
    ShoppingListTheme {
        val state by vm.state.collectAsState()
        // LocalResources, not LocalContext: follows configuration changes (locale).
        val res = LocalResources.current
        // One snackbar for all screens: messages (e.g. an invalid deep link)
        // also arrive while the start screen is shown.
        val snackbar = remember { SnackbarHostState() }
        var showSettings by rememberSaveable { mutableStateOf(false) }
        // Keyed on the list: the library of one list never shows for another.
        var showLibrary by rememberSaveable(state.session) { mutableStateOf(false) }

        var connectionMode by rememberSaveable(state.session) { mutableStateOf<ListConnectionMode?>(null) }
        var connectionUrl by rememberSaveable(state.session) { mutableStateOf(state.apiUrl) }
        fun openConnection(mode: ListConnectionMode) {
            vm.cancelListConnection()
            // From a list only on this phone, the settings decide where a new list goes.
            connectionUrl = if (state.isLocal) state.defaultApiUrl else state.apiUrl
            connectionMode = mode
        }
        LaunchedEffect(state.session) { snackbar.currentSnackbarData?.dismiss() }
        LaunchedEffect(vm, state.session) {
            vm.messages.collect { event ->
                if (event.session == null || vm.isCurrentSession(event.session))
                    showMessage(event.message, snackbar, res, vm, event.session)
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            key(state.session) {
                when {
                    state.screen == Screen.SETTINGS -> SettingsScreen(
                        initialName = state.userName,
                        initialUrl = state.defaultApiUrl,
                        busy = state.settingsBusy,
                        error = state.settingsError,
                        onSave = { name, url -> vm.saveSettings(name, url) },
                        snackbar = snackbar,
                        onBack = null,
                    )
                    showSettings -> SettingsScreen(
                        initialName = state.userName,
                        initialUrl = state.defaultApiUrl,
                        busy = state.settingsBusy,
                        error = state.settingsError,
                        snackbar = snackbar,
                        onSave = { name, url -> vm.saveSettings(name, url) { showSettings = false } },
                        swipeGestures = state.swipeGestures,
                        onSwipeGestures = vm::setSwipeGestures,
                        listName = state.name,
                        listCode = state.code,
                        listLocal = state.isLocal,
                        onShare = { showSettings = false; vm.openShare() },
                        onLeave = { showSettings = false; vm.leave() },
                        onLibrary = { showSettings = false; showLibrary = true },
                        onPrivacy = if (state.isLocal) null else vm::showPrivacy,
                        onBack = {
                            vm.cancelSettings()
                            showSettings = false
                        },
                    )
                    showLibrary && state.screen == Screen.LIST -> PhotoLibraryScreen(
                        photos = state.photos,
                        items = state.items,
                        snackbar = snackbar,
                        loadThumb = vm::thumbnail,
                        onRelabel = vm::relabelPhoto,
                        onForget = vm::forgetPhoto,
                        onBack = { showLibrary = false },
                    )
                    state.screen == Screen.START -> StartScreen(
                        state = state,
                        snackbar = snackbar,
                        onCreate = { openConnection(ListConnectionMode.CREATE) },
                        onJoin = { openConnection(ListConnectionMode.JOIN) },
                        onSettings = { showSettings = true },
                        onPrivacy = if (state.isLocal) null else vm::showPrivacy,
                    )
                    else -> ShoppingListScreen(
                        vm = vm,
                        state = state,
                        snackbar = snackbar,
                        onSettings = { showSettings = true },
                        onCreateList = { openConnection(ListConnectionMode.CREATE) },
                        onJoinList = { openConnection(ListConnectionMode.JOIN) },
                    )
                }
            }
            // Full-screen overlay above every screen.
            state.privacy?.let {
                PrivacyScreen(state = it, onDismiss = vm::dismissPrivacy, onRetry = vm::retryPrivacy)
            }
        }
        connectionMode?.let { mode ->
            ListConnectionDialog(
                mode = mode,
                initialUrl = connectionUrl,
                busy = state.listConnectionBusy,
                error = state.listConnectionError,
                onSubmit = { input, url ->
                    when {
                        mode == ListConnectionMode.CREATE -> vm.createList(input, url)
                        vm.openBundle(input, url) -> connectionMode = null
                        else -> vm.join(input, url)
                    }
                },
                onDismiss = { vm.cancelListConnection(); connectionMode = null },
            )
        }
        // One join dialog at a time: a bundle link replaces a pending list link.
        val pendingBundle = state.pendingBundle
        if (pendingBundle != null) {
            BundleJoinDialog(
                pending = pendingBundle,
                currentApiUrl = state.apiUrl,
                onConfirm = vm::confirmBundle,
                onDismiss = vm::cancelBundle,
            )
        } else {
            state.pendingJoin?.let {
                JoinDialog(
                    pending = it,
                    currentApiUrl = state.apiUrl,
                    onConfirm = vm::confirmJoin,
                    onDismiss = vm::cancelJoin,
                )
            }
        }
        state.share?.let {
            ShareDialog(share = it, onToggle = vm::toggleShare, onDismiss = vm::closeShare)
        }
        state.uploadOffer?.let {
            UploadDialog(
                offer = it,
                server = state.defaultApiUrl,
                onConfirm = vm::confirmUpload,
                onDismiss = vm::cancelUpload,
            )
        }
        // Last: above the join dialog that may have triggered it.
        state.certPrompt?.let {
            CertDialog(cert = it, onTrust = vm::trustCertificate, onDismiss = vm::declineCertificate)
        }
    }
}

private suspend fun showMessage(
    msg: UiMessage,
    snackbar: SnackbarHostState,
    res: Resources,
    vm: ShoppingListViewModel,
    session: Long?,
) {
    when (msg) {
        is UiMessage.Skipped -> snackbar.showSnackbar(
            res.getQuantityString(R.plurals.msg_skipped, msg.count, msg.count),
        )
        is UiMessage.Transferred -> {
            val result = snackbar.showSnackbar(
                res.getString(R.string.msg_transferred, msg.target.name),
                actionLabel = res.getString(R.string.action_undo),
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && session != null)
                vm.undoTransfer(msg.itemId, msg.target.identity, msg.operation, session)
        }
        is UiMessage.Cleared -> snackbar.showSnackbar(
            res.getQuantityString(R.plurals.msg_cleared, msg.count, msg.count),
        )
        is UiMessage.Removed -> {
            val label = msg.item.text.ifBlank { res.getString(R.string.photo_untitled) }
            val result = snackbar.showSnackbar(
                message = res.getString(R.string.msg_removed, label),
                actionLabel = res.getString(R.string.action_undo),
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) session?.let { vm.restore(msg.item, it) }
        }
        is UiMessage.Failed -> {
            val text = when (msg.action) {
                Action.ADD -> R.string.msg_add_failed
                Action.EDIT -> R.string.msg_edit_failed
                Action.REMOVE, Action.CLEAR, Action.FORGET -> R.string.msg_remove_failed
                Action.DELETE_LIST -> R.string.msg_delete_list_failed
                Action.CHECK -> R.string.msg_check_failed
                Action.PHOTO -> R.string.msg_photo_failed
                Action.RENAME, Action.RELABEL -> R.string.msg_rename_failed
                Action.MOVE -> R.string.msg_move_failed
                Action.RESTORE -> R.string.msg_restore_failed
            }
            snackbar.showSnackbar(res.getString(text, res.errorText(msg.error)))
        }
        is UiMessage.SyncDropped -> snackbar.showSnackbar(
            res.getQuantityString(R.plurals.msg_sync_dropped, msg.count, msg.count),
        )
        UiMessage.ListGone -> snackbar.showSnackbar(res.getString(R.string.start_list_gone))
        UiMessage.InvalidLink -> snackbar.showSnackbar(res.getString(R.string.msg_invalid_link))
        UiMessage.PhotoLimit -> snackbar.showSnackbar(res.getString(R.string.error_photo_limit))
    }
}

@Composable
internal fun errorText(error: AppError): String = LocalResources.current.errorText(error)

/** Non-composable variant for the snackbar (runs inside a coroutine). */
internal fun Resources.errorText(error: AppError): String = when (error) {
    is AppError.Unreachable -> getString(R.string.error_unreachable)
    is AppError.Transfer -> getString(when (error.failure) {
        TransferFailure.DUPLICATE -> R.string.transfer_duplicate
        TransferFailure.CHANGED -> R.string.transfer_changed
        TransferFailure.EXPIRED -> R.string.transfer_expired
        TransferFailure.NOT_FOUND -> R.string.transfer_not_found
        TransferFailure.TARGET_GONE -> R.string.transfer_target_gone
        TransferFailure.UNAVAILABLE -> R.string.transfer_unavailable
        TransferFailure.OTHER_SERVER -> R.string.transfer_other_server
    })
    AppError.InvalidResponse -> getString(R.string.error_invalid_response)
    AppError.ListNotFound -> getString(R.string.error_list_not_found)
    AppError.InvalidCode -> getString(R.string.error_invalid_code)
    AppError.PhotoLimit -> getString(R.string.error_photo_limit)
    AppError.PhotoGone -> getString(R.string.error_photo_gone)
    AppError.BundleNotFound -> getString(R.string.error_bundle_not_found)
    AppError.BundlesUnsupported -> getString(R.string.error_bundles_unsupported)
    is AppError.RateLimited -> error.retryAfterSeconds?.takeIf { it > 0 }?.let {
        val minutes = ((it + 59) / 60).toInt()
        getQuantityString(R.plurals.error_rate_limited_minutes, minutes, minutes)
    } ?: getString(R.string.error_rate_limited)
    is AppError.UntrustedCertificate -> getString(R.string.error_untrusted_certificate)
    is AppError.Http -> getString(R.string.error_http, error.status)
}
