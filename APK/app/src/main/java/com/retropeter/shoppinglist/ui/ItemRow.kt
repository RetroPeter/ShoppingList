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
internal fun ItemRow(
    item: Item,
    vm: ShoppingListViewModel,
    onEdit: () -> Unit,
    onOpenPhoto: () -> Unit,
    swipe: Boolean,
    modifier: Modifier = Modifier,
    elevation: Dp = 0.dp,
    /** Drag handle of open items; done items have none. */
    handle: (@Composable () -> Unit)? = null,
) {
    val container = if (item.done) {
        MaterialTheme.colorScheme.surfaceContainerLowest
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val untitled = item.text.isBlank()
    SwipeActions(enabled = swipe, onDelete = { vm.delete(item) }, onEdit = onEdit, modifier = modifier) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = container),
        elevation = CardDefaults.cardElevation(defaultElevation = elevation),
    ) {
        ListItem(
            // Tap = check off / back on, pencil = edit, handle = reorder.
            modifier = Modifier
                .clickable { vm.toggleDone(item) }
                .alpha(if (item.done) 0.6f else 1f),
            headlineContent = {
                Text(
                    if (untitled) stringResource(R.string.photo_untitled) else item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = if (untitled) FontStyle.Italic else null,
                    textDecoration = if (item.done) TextDecoration.LineThrough else null,
                )
            },
            // Items added without a name (e.g. by a script) have no author: no second line.
            supportingContent = if (item.author != null) {
                {
                    Text(
                        stringResource(R.string.item_author, item.author),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                null
            },
            leadingContent = {
                when {
                    item.photo != null -> PhotoThumb(
                        photo = item.photo,
                        load = vm::thumbnail,
                        done = item.done,
                        onClick = onOpenPhoto,
                    )
                    item.done -> CheckBadge()
                    // No emoji known: first letter, so the column stays aligned.
                    else -> EmojiBadge(item.emoji ?: item.text.take(1).uppercase(), size = 44)
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEdit) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = stringResource(R.string.action_edit),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.delete(item) }) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.action_remove),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    handle?.invoke()
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    }
}

/**
 * Swipe left = delete, swipe right = edit (the row springs back and the editor
 * opens). Off: the content is shown as it is.
 */
@Composable
private fun SwipeActions(
    enabled: Boolean,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        Box(modifier) { content() }
        return
    }
    val currentDelete by rememberUpdatedState(onDelete)
    val currentEdit by rememberUpdatedState(onEdit)
    val dismiss = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> { currentDelete(); true }
                // Edit: the row snaps back, the dialog opens.
                SwipeToDismissBoxValue.StartToEnd -> { currentEdit(); false }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
        positionalThreshold = { it * 0.4f },
    )
    SwipeToDismissBox(
        state = dismiss,
        modifier = modifier,
        backgroundContent = {
            val toDelete = dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val toEdit = dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            if (toDelete || toEdit) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(MaterialTheme.shapes.large)
                        .background(
                            if (toDelete) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.secondaryContainer,
                        )
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (toDelete) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Icon(
                        if (toDelete) Icons.Default.Delete else Icons.Default.Edit,
                        contentDescription = null,
                    )
                }
            }
        },
    ) { content() }
}

/** ≡ at the end of an open item; dragging it moves the item. */
@Composable
internal fun DragHandle(modifier: Modifier) {
    Box(modifier = modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(R.drawable.ic_drag_handle),
            contentDescription = stringResource(R.string.action_reorder),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CheckBadge() {
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** Rounded photo thumbnail in the list; tap opens the viewer. */
@Composable
private fun PhotoThumb(
    photo: PhotoRef,
    load: ThumbLoader,
    done: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        RemoteThumbnail(name = photo.name, hasThumb = photo.thumb, load = load, modifier = Modifier.fillMaxSize())
        if (done) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Color.White)
            }
        }
    }
}

/** Loads a thumbnail by image name + "the server has a thumbnail". */
internal typealias ThumbLoader = suspend (name: String, hasThumb: Boolean) -> ImageBitmap?

/** Server thumbnail, cropped to fill [modifier]; a placeholder icon while loading. */
@Composable
internal fun RemoteThumbnail(name: String, hasThumb: Boolean, load: ThumbLoader, modifier: Modifier = Modifier) {
    // produceState keeps the old bitmap while a new key loads: no flicker
    // when the thumbnail replaces the full-image fallback.
    val bitmap by produceState<ImageBitmap?>(null, name, hasThumb) { value = load(name, hasThumb) }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painterResource(R.drawable.ic_image),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
