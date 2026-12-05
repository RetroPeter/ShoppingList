package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.FollowedList
import com.retropeter.shoppinglist.Item
import com.retropeter.shoppinglist.ListIdentity
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.UiState
import com.retropeter.shoppinglist.ShoppingListViewModel

/** Editing and moving are one save; a failed move retains the draft. */
@Composable
internal fun ItemEditor(
    item: Item,
    state: UiState,
    remembered: Boolean,
    onConfirm: (String, Boolean?, FollowedList) -> Unit,
    onDismiss: () -> Unit,
) {
    val source = ListIdentity(state.apiUrl, state.code.orEmpty())
    var target by remember(item.id, state.session) { mutableStateOf(source) }
    var expanded by remember { mutableStateOf(false) }
    val initial = item.displayText
    var value by remember(item.id) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var keepPhoto by remember(item.id) { mutableStateOf(remembered) }
    val moving = target != source
    val selected = state.followedLists.firstOrNull { it.identity == target }
        ?: FollowedList(source, state.name)
    val valid = !state.transferBusy && (value.text.isNotBlank() || item.photo != null && !keepPhoto)
    AlertDialog(
        onDismissRequest = { if (!state.transferBusy) onDismiss() },
        title = { Text(stringResource(R.string.dialog_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { next ->
                        if (next.text.length <= ShoppingListViewModel.MAX_TEXT_LENGTH || next.text.length < value.text.length) value = next
                    },
                    enabled = !state.transferBusy,
                    leadingIcon = { EmojiButton { emoji ->
                        val next = value.insert(emoji)
                        if (next.text.length <= ShoppingListViewModel.MAX_TEXT_LENGTH) value = next
                    } },
                    label = { Text(stringResource(R.string.dialog_field_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (item.photo != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = keepPhoto, onCheckedChange = { keepPhoto = it }, enabled = !state.transferBusy)
                        Text(stringResource(R.string.photo_remember))
                    }
                    if (moving) Text(stringResource(R.string.transfer_photo_hint), style = MaterialTheme.typography.bodySmall)
                }
                Column {
                    Text(stringResource(R.string.transfer_list_label), style = MaterialTheme.typography.labelMedium)
                    OutlinedButton(onClick = { expanded = true }, enabled = !state.transferBusy, modifier = Modifier.fillMaxWidth()) {
                        Text(selected.name, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        state.followedLists.forEach { list ->
                            val local = list.identity.apiUrl == state.apiUrl
                            DropdownMenuItem(
                                text = { Column {
                                    Text(list.name)
                                    if (!local || needsServerSubtitle(list, state.followedLists))
                                        Text(serverText(list.identity.apiUrl), style = MaterialTheme.typography.bodySmall)
                                } },
                                // Moving needs the server; lists only on this phone keep their items.
                                enabled = list.identity == source || (local && !state.isLocal),
                                onClick = { target = list.identity; expanded = false },
                            )
                        }
                    }
                }
                if (state.followedLists.any { it.identity.apiUrl != state.apiUrl })
                    Text(stringResource(R.string.transfer_other_server), style = MaterialTheme.typography.bodySmall)
                if (state.transferBusy) Text(stringResource(R.string.transfer_busy))
                state.transferError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.text.trim(), item.photo?.let { keepPhoto }, selected) }, enabled = valid) {
                Text(stringResource(if (moving) R.string.transfer_action else R.string.dialog_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !state.transferBusy) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
