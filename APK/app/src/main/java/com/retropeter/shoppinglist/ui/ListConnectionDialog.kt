package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.*
import com.retropeter.shoppinglist.R

enum class ListConnectionMode { CREATE, JOIN }

@Composable
internal fun ListConnectionDialog(
    mode: ListConnectionMode,
    initialUrl: String,
    busy: Boolean,
    error: AppError?,
    onSubmit: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by rememberSaveable(mode) { mutableStateOf("") }
    var url by rememberSaveable(mode, initialUrl) { mutableStateOf(initialUrl.takeUnless { it == LOCAL_SERVER }.orEmpty()) }
    // A new list may stay on this phone; joining always needs a server.
    var local by rememberSaveable(mode, initialUrl) { mutableStateOf(mode == ListConnectionMode.CREATE && initialUrl == LOCAL_SERVER) }
    val target = if (mode == ListConnectionMode.JOIN) ShareLinks.parse(input) else null
    val bundle = if (mode == ListConnectionMode.JOIN) ShareLinks.parseBundle(input) else null
    // A bundle link without API (`shoppinglist://join#b…`) uses the server field.
    val linkServer = when (target) {
        is JoinTarget.Direct -> target.apiUrl
        is JoinTarget.Lookup -> target.base
        null -> bundle?.let { it.apiUrl ?: it.lookupBase }
    }
    val linkSetsServer = linkServer != null
    val valid = input.isNotBlank() && !busy &&
        (local || linkSetsServer || ShareLinks.serverCandidates(url) != null)
    val submit = { if (valid) onSubmit(input.trim(), if (local) LOCAL_SERVER else url.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (mode == ListConnectionMode.CREATE) R.string.lists_new else R.string.lists_join)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = if (mode == ListConnectionMode.CREATE) it.take(ShoppingListViewModel.MAX_LIST_NAME) else it },
                    label = { Text(stringResource(if (mode == ListConnectionMode.CREATE) R.string.start_new_label else R.string.start_join_label)) },
                    supportingText = if (mode == ListConnectionMode.JOIN) ({ Text(stringResource(R.string.start_join_hint)) }) else null,
                    enabled = !busy,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (mode == ListConnectionMode.JOIN) KeyboardType.Uri else KeyboardType.Text,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (mode == ListConnectionMode.CREATE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = local, onCheckedChange = { local = it }, enabled = !busy)
                        Text(stringResource(R.string.list_local))
                    }
                }
                if (!local) OutlinedTextField(
                    value = linkServer ?: url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.list_server_label)) },
                    supportingText = { Text(stringResource(if (linkSetsServer) R.string.list_server_link_hint else R.string.list_server_hint)) },
                    enabled = !busy && !linkSetsServer,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = valid) {
                Text(stringResource(if (mode == ListConnectionMode.CREATE) R.string.start_create else R.string.start_join))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
