package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.ServerCert
import java.text.DateFormat
import java.util.Date

/**
 * Asks whether to trust a certificate Android does not trust - e.g. a
 * self-signed one, or one that differs from the certificate trusted before
 * ([ServerCert.previous]: stronger warning, both fingerprints).
 */
@Composable
internal fun CertDialog(cert: ServerCert, onTrust: () -> Unit, onDismiss: () -> Unit) {
    val changed = cert.previous != null
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = {
            Text(stringResource(if (changed) R.string.cert_changed_title else R.string.cert_untrusted_title))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(
                        if (changed) R.string.cert_changed_body else R.string.cert_untrusted_body,
                        cert.endpoint,
                    ),
                )
                cert.previous?.let { Fingerprint(stringResource(R.string.cert_previous), it) }
                Fingerprint(stringResource(R.string.cert_fingerprint), cert.fingerprint)
                Text(
                    stringResource(
                        R.string.cert_details,
                        cert.subject,
                        cert.issuer,
                        date.format(Date(cert.notBefore)),
                        date.format(Date(cert.notAfter)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onTrust,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(R.string.cert_trust))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}

@Composable
private fun Fingerprint(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
