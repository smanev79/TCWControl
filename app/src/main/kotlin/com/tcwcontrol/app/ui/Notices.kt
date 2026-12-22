package com.tcwcontrol.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.tcwcontrol.app.R

/** Product Lifecycle Notice: shown once after installing this version, and from Settings → About. */
@Composable
fun LifecycleNoticeDialog(onOk: () -> Unit) = NoticeDialog(
    title = stringResource(R.string.lifecycle_notice_title),
    paragraphs = listOf(
        stringResource(R.string.lifecycle_notice_1),
        stringResource(R.string.lifecycle_notice_2),
        stringResource(R.string.lifecycle_notice_3),
    ),
    onOk = onOk,
)

/** Security Notice: shown on the first start after an install or update, and after adding a device. */
@Composable
fun SecurityNoticeDialog(onOk: () -> Unit) = NoticeDialog(
    title = stringResource(R.string.security_notice_title),
    paragraphs = listOf(
        stringResource(R.string.security_notice_1),
        stringResource(R.string.security_notice_2),
        stringResource(R.string.security_notice_3),
        stringResource(R.string.security_notice_4),
        stringResource(R.string.security_notice_5),
    ),
    onOk = onOk,
)

@Composable
private fun NoticeDialog(title: String, paragraphs: List<String>, onOk: () -> Unit) {
    AlertDialog(
        // Only OK closes it, so the notice is not skipped by an accidental tap outside.
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton(onClick = onOk) { Text(stringResource(R.string.ok)) } },
    )
}
