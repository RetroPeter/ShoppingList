package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.LOCAL_SERVER
import com.retropeter.shoppinglist.PendingBundle
import com.retropeter.shoppinglist.PendingJoin
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.UiState
import com.retropeter.shoppinglist.ShoppingListViewModel

/** No list yet: create a new one or join one by link / code. */
@Composable
internal fun StartScreen(
    state: UiState,
    snackbar: SnackbarHostState,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onSettings: () -> Unit,
    /** null = no server notice to show. */
    onPrivacy: (() -> Unit)?,
) {
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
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
                AppLogo(size = 88)
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.start_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (state.listGone) {
                    Notice(stringResource(R.string.start_list_gone))
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onCreate,
                    enabled = !state.startBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.start_new))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.start_or),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    HorizontalDivider(modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = onJoin,
                    enabled = !state.startBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(stringResource(R.string.start_join))
                }
                if (state.startBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                state.startError?.let {
                    Text(
                        errorText(it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onPrivacy?.let { TextButton(onClick = it) { Text(stringResource(R.string.action_privacy)) } }
                    TextButton(onClick = onSettings) { Text(stringResource(R.string.action_settings)) }
                }
            }
        }
    }

}

@Composable
private fun Notice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Warning, contentDescription = null)
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

/** Confirmation for a share link that was opened (landing page button). */
@Composable
internal fun JoinDialog(
    pending: PendingJoin,
    currentApiUrl: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val name = pending.name
    // A link may point to any server (shoppinglist://join?api=…): say so
    // before the app switches to it.
    val otherServer = pending.apiUrl?.takeIf { it != currentApiUrl }?.let(::serverLabel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (name != null) {
                    stringResource(R.string.join_title_named, name)
                } else {
                    stringResource(R.string.join_title)
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    pending.error != null -> Text(
                        errorText(pending.error),
                        color = MaterialTheme.colorScheme.error,
                    )
                    pending.loading -> {
                        Text(stringResource(R.string.join_checking))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    else -> {
                        Text(stringResource(R.string.join_body))
                        otherServer?.let {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        stringResource(R.string.join_server, it),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        stringResource(R.string.join_server_switch),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (pending.error == null) {
                TextButton(onClick = onConfirm, enabled = !pending.loading) {
                    Text(stringResource(R.string.join_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(if (pending.error != null) R.string.action_close else R.string.dialog_cancel),
                )
            }
        },
    )
}

/** Join dialog of a bundle link: the lists not saved yet, all preselected. */
@Composable
internal fun BundleJoinDialog(
    pending: PendingBundle,
    currentApiUrl: String,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val lists = pending.lists
    var chosen by remember(lists) { mutableStateOf(lists.orEmpty().map { it.identity.code }.toSet()) }
    val otherServer = pending.apiUrl?.takeIf { it != currentApiUrl }?.let(::serverLabel)
    val choosing = pending.error == null && !lists.isNullOrEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bundle_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    pending.error != null -> Text(errorText(pending.error), color = MaterialTheme.colorScheme.error)
                    pending.loading -> {
                        Text(stringResource(R.string.join_checking))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    lists.isNullOrEmpty() -> Text(stringResource(R.string.bundle_known))
                    else -> {
                        Text(stringResource(R.string.bundle_body))
                        otherServer?.let {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(stringResource(R.string.join_server, it), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        stringResource(R.string.join_server_switch),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        for (list in lists) {
                            val code = list.identity.code
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = code in chosen,
                                    onCheckedChange = { on -> chosen = if (on) chosen + code else chosen - code },
                                )
                                Text(list.name)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (choosing) {
                TextButton(
                    enabled = chosen.isNotEmpty(),
                    onClick = { onConfirm(lists.map { it.identity.code }.filter { it in chosen }) },
                ) { Text(stringResource(R.string.join_confirm)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (choosing || pending.loading) R.string.dialog_cancel else R.string.action_close))
            }
        },
    )
}

/**
 * API URL for display: host(+port) + path prefix; the scheme only for
 * cleartext http, e.g. `list.example.org/wek`, `http://example.org:8080/api`.
 */
internal fun serverLabel(apiUrl: String): String {
    val uri = runCatching { java.net.URI(apiUrl.trim()) }.getOrNull() ?: return apiUrl
    val authority = uri.rawAuthority ?: return apiUrl
    val label = (authority + uri.rawPath.orEmpty()).trimEnd('/')
    return if (uri.scheme.equals("http", ignoreCase = true)) "http://$label" else label
}

/** [serverLabel], or "this phone" for a list without server. */
@Composable
internal fun serverText(apiUrl: String): String =
    if (apiUrl == LOCAL_SERVER) stringResource(R.string.server_local) else serverLabel(apiUrl)
