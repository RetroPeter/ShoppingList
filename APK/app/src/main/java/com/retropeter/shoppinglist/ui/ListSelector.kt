package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.*
import com.retropeter.shoppinglist.R

internal fun needsServerSubtitle(list: FollowedList, lists: List<FollowedList>): Boolean =
    lists.count { it.name == list.name } > 1

/** One tap on the title, one tap on a list; adding remains available for a single list. */
@Composable
internal fun ListSelector(
    state: UiState,
    onSelect: (ListIdentity) -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onUpload: () -> Unit,
) {
    var expanded by remember(state.session) { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lists_select)) { expanded = true }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "🛒 ${state.name}",
                modifier = Modifier.weight(1f, fill = false),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.followedLists.forEach { list ->
                val active = list.identity.apiUrl == state.apiUrl && list.identity.code == state.code
                DropdownMenuItem(
                    modifier = Modifier.widthIn(max = 320.dp).semantics { selected = active },
                    text = {
                        Column {
                            Text(list.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (needsServerSubtitle(list, state.followedLists)) {
                                Text(serverText(list.identity.apiUrl), style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    },
                    leadingIcon = {
                        if (active) Icon(Icons.Default.Check, contentDescription = stringResource(R.string.lists_active))
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { expanded = false; onSelect(list.identity) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.lists_new)) },
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                onClick = { expanded = false; onCreate() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.lists_join)) },
                onClick = { expanded = false; onJoin() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_rename)) },
                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                onClick = { expanded = false; onRename() },
            )
            if (state.isLocal && state.hasServer) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_upload)) },
                    onClick = { expanded = false; onUpload() },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(if (state.isLocal) R.string.action_delete_local else R.string.action_delete_list),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                onClick = { expanded = false; onDelete() },
            )
        }
    }
}
