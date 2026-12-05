package com.retropeter.shoppinglist.ui

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.AppError
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.ShareState
import com.retropeter.shoppinglist.ShoppingListViewModel

/** Share: lists of the active server (all preselected), link or QR code. */
@Composable
internal fun ShareDialog(
    share: ShareState,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // LocalResources, not LocalContext: follows configuration changes (locale).
    val res = LocalResources.current
    var qr by rememberSaveable { mutableStateOf(false) }
    val link = share.link
    var copied by remember(link) { mutableStateOf(false) }
    val clipLabel = stringResource(R.string.share_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.share_lists), style = MaterialTheme.typography.titleSmall)
                val full = share.selected.size >= ShoppingListViewModel.MAX_BUNDLE_LISTS
                for (list in share.candidates) {
                    val code = list.identity.code
                    val checked = code in share.selected
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggle(code) },
                            enabled = checked || !full,
                        )
                        Text(list.name)
                    }
                }
                when {
                    share.selected.isEmpty() -> Text(
                        stringResource(R.string.share_none),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    full -> Text(stringResource(R.string.share_max), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val any = share.selected.isNotEmpty()
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !qr,
                        onClick = { qr = false },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        enabled = any,
                    ) { Text(stringResource(R.string.share_link)) }
                    SegmentedButton(
                        selected = qr,
                        onClick = { qr = true },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        enabled = any,
                    ) { Text(stringResource(R.string.share_qr)) }
                }
                when {
                    share.error != null -> Text(
                        if (share.error == AppError.ListNotFound) stringResource(R.string.share_list_gone)
                        else errorText(share.error),
                        color = MaterialTheme.colorScheme.error,
                    )
                    share.loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    link == null -> Unit
                    qr -> QrImage(link)
                    else -> SelectionContainer { Text(link, style = MaterialTheme.typography.bodyMedium) }
                }
                Text(
                    stringResource(R.string.join_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(
                    enabled = link != null,
                    onClick = {
                        if (link != null) {
                            copyToClipboard(context, clipLabel, link)
                            copied = true
                        }
                    },
                ) { Text(stringResource(if (copied) R.string.code_copied else R.string.action_copy)) }
                TextButton(
                    enabled = link != null,
                    onClick = {
                        val names = share.candidates.filter { it.identity.code in share.selected }.map { it.name }
                        if (link != null) sendShare(context, res, names, link)
                    },
                ) { Text(stringResource(R.string.share_send)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun QrImage(link: String) {
    val bitmap = remember(link) { qrBitmap(link) }
    // Dark on light regardless of the theme: scanners expect it.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(Color.White)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = stringResource(R.string.qr_description),
            filterQuality = FilterQuality.None,
            modifier = Modifier.size(240.dp),
        )
    }
}

/** Android share sheet with the invitation text + link. */
private fun sendShare(context: Context, res: Resources, names: List<String>, link: String) {
    val text = if (names.size == 1) {
        res.getString(R.string.share_text, names[0], link)
    } else {
        res.getString(R.string.share_text_many, names.joinToString(", "), link)
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, res.getString(R.string.share_chooser)))
}
