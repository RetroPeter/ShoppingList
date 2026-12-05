package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.UploadOffer

/** Asks before lists kept only on this phone move to [server]; stays open while they move. */
@Composable
internal fun UploadDialog(
    offer: UploadOffer,
    server: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!offer.busy) onDismiss() },
        title = { Text(stringResource(R.string.upload_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.upload_body, serverLabel(server)))
                for (list in offer.lists) Text(list.name, fontWeight = FontWeight.SemiBold)
                if (offer.busy) {
                    Text(stringResource(R.string.upload_busy))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                offer.error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !offer.busy && offer.lists.isNotEmpty()) {
                Text(stringResource(R.string.upload_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !offer.busy) { Text(stringResource(R.string.upload_later)) }
        },
    )
}
