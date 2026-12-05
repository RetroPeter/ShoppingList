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
import com.retropeter.shoppinglist.LOCAL_SERVER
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

/** User name and default server for new connections; saved lists keep their own server. */
@Composable
fun SettingsScreen(
    initialName: String,
    initialUrl: String,
    busy: Boolean,
    error: AppError?,
    snackbar: SnackbarHostState,
    onSave: (String, String) -> Unit,
    onBack: (() -> Unit)?,
    swipeGestures: Boolean = true,
    onSwipeGestures: ((Boolean) -> Unit)? = null,
    listName: String = "",
    listCode: String? = null,
    /** The open list lives only on this phone: no code, no sharing, no leaving. */
    listLocal: Boolean = false,
    onShare: () -> Unit = {},
    onLeave: () -> Unit = {},
    onLibrary: () -> Unit = {},
    /** null = no server notice to show. */
    onPrivacy: (() -> Unit)? = null,
) {
    var confirmLeave by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(initialName) }
    // "Without server" tapped with an empty name: the name field says what is missing.
    var nameMissing by rememberSaveable { mutableStateOf(false) }
    // Keyed: a share link opened during the first start may change the URL.
    var url by rememberSaveable(initialUrl) { mutableStateOf(initialUrl.takeUnless { it == LOCAL_SERVER }.orEmpty()) }
    var useServer by rememberSaveable(initialUrl) { mutableStateOf(initialUrl != LOCAL_SERVER) }
    val candidates = ShareLinks.serverCandidates(url)
    val valid = name.isNotBlank() && (!useServer || candidates != null) && !busy
    val save = { if (valid) onSave(name.trim(), if (useServer) url.trim() else LOCAL_SERVER) }
    onBack?.let { BackHandler(onBack = it) }

    Scaffold(
        // Every screen hosts the snackbar: showSnackbar suspends the message
        // collector until it is shown.
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (onBack != null) {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (onBack == null) {
                    AppLogo(size = 88)
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.settings_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(40)
                        nameMissing = false
                    },
                    label = { Text(stringResource(R.string.settings_name_label)) },
                    supportingText = {
                        Text(stringResource(if (nameMissing) R.string.settings_name_missing else R.string.settings_name_hint))
                    },
                    isError = nameMissing,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onBack != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_server_title), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.settings_server_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = useServer, onCheckedChange = { useServer = it }, enabled = !busy)
                    }
                }
                if (useServer) OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.settings_url_label)) },
                    supportingText = { Text(stringResource(R.string.settings_url_hint)) },
                    singleLine = true,
                    isError = url.isNotBlank() && candidates == null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onBack != null && onSwipeGestures != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_swipe_title), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.settings_swipe_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = swipeGestures, onCheckedChange = onSwipeGestures)
                    }
                }
                if (onBack != null && listCode != null) {
                    HorizontalDivider()
                    if (!listLocal) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.settings_list_code), modifier = Modifier.weight(1f))
                            SelectionContainer {
                                Text(
                                    ShareLinks.formatCode(listCode),
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        TextButton(onClick = onShare, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.action_share))
                        }
                    }
                    TextButton(onClick = onLibrary, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_library))
                    }
                    if (!listLocal) {
                        TextButton(onClick = { confirmLeave = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.action_leave))
                        }
                    }
                    HorizontalDivider()
                }
                Button(
                    onClick = save,
                    enabled = valid,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(stringResource(if (onBack == null) R.string.settings_continue else R.string.dialog_save))
                }
                if (onBack == null) {
                    OutlinedButton(
                        onClick = {
                            if (name.isBlank()) nameMissing = true else onSave(name.trim(), LOCAL_SERVER)
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Text(stringResource(R.string.settings_offline))
                    }
                    Text(
                        stringResource(R.string.settings_offline_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                error?.let {
                    Text(
                        errorText(it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                if (onBack != null) {
                    HorizontalDivider()
                    val uriHandler = LocalUriHandler.current
                    val context = LocalContext.current
                    val version = remember {
                        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                            .getOrNull().orEmpty()
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_version), modifier = Modifier.weight(1f))
                        Text(version, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    onPrivacy?.let {
                        TextButton(onClick = it, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.action_privacy))
                        }
                    }
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(GITHUB_URL) } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.settings_github))
                    }
                }
            }
        }
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.leave_title)) },
            text = { Text(stringResource(R.string.leave_body, listName)) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave() }) {
                    Text(stringResource(R.string.leave_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

private const val GITHUB_URL = "https://github.com/RetroPeter/Shoppinglist"
