@file:OptIn(ExperimentalMaterial3Api::class)

package com.retropeter.shoppinglist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.Item
import com.retropeter.shoppinglist.LibraryPhoto
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.ShoppingListViewModel

/**
 * Menu "Remembered photos": the list's library as a grid. Tap = rename
 * (renames every item with that photo), trash = forget (items keep the photo;
 * an unused photo asks first, it gets deleted).
 */
@Composable
internal fun PhotoLibraryScreen(
    photos: List<LibraryPhoto>,
    items: List<Item>,
    snackbar: SnackbarHostState,
    loadThumb: ThumbLoader,
    onRelabel: (LibraryPhoto, String) -> Unit,
    onForget: (LibraryPhoto) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var renaming by remember { mutableStateOf<LibraryPhoto?>(null) }
    var forgetting by remember { mutableStateOf<LibraryPhoto?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_library), fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        if (photos.isEmpty()) {
            EmptyLibrary(Modifier.padding(padding))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                items(photos, key = { it.id }) { photo ->
                    LibraryCell(
                        photo = photo,
                        load = loadThumb,
                        onRename = { renaming = photo },
                        // Unused photos are deleted after the grace time: confirm those. A
                        // used one can be remembered again from its item's edit dialog.
                        onForget = {
                            if (items.any { it.photo?.id == photo.id }) onForget(photo) else forgetting = photo
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    renaming?.let { photo ->
        val uses = items.count { it.photo?.id == photo.id }
        TextDialog(
            title = stringResource(R.string.library_rename_title),
            initial = photo.label,
            label = stringResource(R.string.library_label),
            allowEmpty = false,
            maxLength = ShoppingListViewModel.MAX_TEXT_LENGTH,
            supportingText = if (uses > 0) {
                LocalResources.current.getQuantityString(R.plurals.library_rename_items, uses, uses)
            } else {
                null
            },
            emojis = true,
            confirmLabel = stringResource(R.string.dialog_save),
            onConfirm = { onRelabel(photo, it) },
            onDismiss = { renaming = null },
        )
    }

    forgetting?.let { photo ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text(stringResource(R.string.library_forget_title)) },
            text = { Text(stringResource(R.string.library_forget_body, photo.label)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        forgetting = null
                        onForget(photo)
                    },
                ) {
                    Text(stringResource(R.string.library_forget_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { forgetting = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

@Composable
private fun LibraryCell(
    photo: LibraryPhoto,
    load: ThumbLoader,
    onRename: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.clickable(
                onClickLabel = stringResource(R.string.library_rename_title),
                onClick = onRename,
            ),
        ) {
            Box {
                RemoteThumbnail(
                    name = photo.name,
                    hasThumb = photo.thumb,
                    load = load,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                )
                FilledTonalIconButton(
                    onClick = onForget,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(36.dp),
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.library_forget),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                photo.label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(64.dp))
        EmojiBadge("📷", size = 96)
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.library_empty_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
