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

/**
 * Add dialog: text (bulk with commas), a remembered photo from the
 * suggestion row, or a new photo from camera/gallery with a caption
 * (required when it is remembered). The photo is scaled here already, the
 * upload only starts on confirm.
 */
@Composable
internal fun AddDialog(
    isCurrent: () -> Boolean,
    words: List<Word>,
    library: List<LibraryPhoto>,
    loadThumb: ThumbLoader,
    onAddText: (String) -> Unit,
    onAddPhoto: (PreparedPhoto, String, Boolean) -> Unit,
    onAddFromLibrary: (LibraryPhoto) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var photo by remember { mutableStateOf<PreparedPhoto?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var rememberPhoto by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val suggestions = remember(library, value.text) { PhotoSuggestions.filter(library, value.text) }
    val completions = remember(words, value.text) { WordSuggestions.suggest(words, value.text) }

    fun process(uri: Uri) {
        if (!isCurrent()) return
        processing = true
        unreadable = false
        scope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching { PhotoProcessor.prepare(context.contentResolver, uri) }.getOrNull()
            }
            if (!isCurrent()) return@launch
            if (prepared == null) {
                unreadable = true
            } else {
                photo = prepared
                preview = withContext(Dispatchers.Default) { PhotoProcessor.decode(prepared.jpeg, 768) }
            }
            processing = false
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::process)
    }
    // The camera app writes into our cache through the FileProvider.
    val captureUri = remember {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        FileProvider.getUriForFile(context, "${context.packageName}.photos", File.createTempFile("capture-", ".jpg", dir))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) process(captureUri)
    }

    val captionMissing = photo != null && rememberPhoto && value.text.isBlank()
    val canSubmit = !processing && !captionMissing && (photo != null || value.text.isNotBlank())
    val submit = {
        val prepared = photo
        if (prepared != null) {
            onAddPhoto(prepared, value.text.trim(), rememberPhoto)
            onDismiss()
        } else if (value.text.isNotBlank()) {
            onAddText(value.text.trim())
            onDismiss()
        }
    }

    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val image = preview
                if (photo != null && image != null) {
                    Box {
                        Image(
                            bitmap = image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                                .clip(MaterialTheme.shapes.large),
                        )
                        FilledTonalIconButton(
                            onClick = {
                                photo = null
                                preview = null
                                rememberPhoto = false
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.photo_discard))
                        }
                    }
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(captionLabel(photo != null, rememberPhoto))) },
                    leadingIcon = { EmojiButton { value = value.insert(it) } },
                    supportingText = when {
                        photo == null -> {
                            { Text(stringResource(R.string.dialog_add_supporting)) }
                        }
                        captionMissing -> {
                            { Text(stringResource(R.string.photo_caption_missing)) }
                        }
                        else -> null
                    },
                    isError = captionMissing,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
                if (completions.isNotEmpty()) {
                    CompletionRow(completions) { word ->
                        val text = WordSuggestions.complete(value.text, word)
                        value = TextFieldValue(text, TextRange(text.length))
                        if (!processing) submit()
                    }
                }
                if (photo != null) {
                    RememberPhotoRow(checked = rememberPhoto, onCheckedChange = { rememberPhoto = it })
                } else {
                    if (suggestions.isNotEmpty()) {
                        SuggestionRow(
                            photos = suggestions,
                            load = loadThumb,
                            onPick = {
                                onAddFromLibrary(it)
                                onDismiss()
                            },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                // No camera app: nothing to do, the gallery still works.
                                runCatching { camera.launch(captureUri) }
                            },
                            enabled = !processing,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(painterResource(R.drawable.ic_camera), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.photo_camera))
                        }
                        OutlinedButton(
                            onClick = {
                                gallery.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            enabled = !processing,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(painterResource(R.drawable.ic_image), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.photo_gallery))
                        }
                    }
                }
                if (processing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (unreadable) {
                    Text(
                        stringResource(R.string.photo_unreadable),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = canSubmit) {
                Text(stringResource(R.string.action_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}

private fun captionLabel(isPhoto: Boolean, remembered: Boolean): Int = when {
    !isPhoto -> R.string.dialog_field_label
    remembered -> R.string.photo_caption_required_label
    else -> R.string.photo_caption_label
}

/** Known words for the item being typed; a tap completes it and adds everything typed, like *Add*. */
@Composable
private fun CompletionRow(words: List<Word>, onPick: (Word) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(words, key = { it.word }) { word ->
            SuggestionChip(onClick = { onPick(word) }, label = { Text("${word.emoji} ${word.word}") })
        }
    }
}

/** Remembered photos matching the typed text; a tap adds one right away. */
@Composable
private fun SuggestionRow(photos: List<LibraryPhoto>, load: ThumbLoader, onPick: (LibraryPhoto) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(R.string.action_library),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(photos, key = { it.id }) { photo ->
                Column(
                    modifier = Modifier
                        .width(72.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClickLabel = stringResource(R.string.action_add)) { onPick(photo) }
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RemoteThumbnail(
                        name = photo.name,
                        hasThumb = photo.thumb,
                        load = load,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(MaterialTheme.shapes.medium),
                    )
                    Text(
                        photo.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** Checkbox "Remember photo" with a one-line explanation; the whole row toggles. */
@Composable
private fun RememberPhotoRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(stringResource(R.string.photo_remember), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.photo_remember_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
