package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.LanguagePack
import com.example.core.OnDeviceText
import com.example.data.PackStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageDownloadsSheet(
    statuses: Map<String, PackStatus>,
    onDownload: (String) -> Unit,
    onDownloadAll: () -> Unit,
    onStopDownloadAll: () -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val downloadedCount = OnDeviceText.LANGUAGE_PACKS.count { statuses[it.tag] == PackStatus.DOWNLOADED }
    val remaining = OnDeviceText.LANGUAGE_PACKS.size - downloadedCount
    val isDownloadingAll = statuses.containsValue(PackStatus.WAITING)
    var isConfirming by remember { mutableStateOf(false) }

    if (isConfirming) {
        ConfirmDownloadAll(
            remaining = remaining,
            onConfirm = {
                isConfirming = false
                onDownloadAll()
            },
            onDismiss = { isConfirming = false },
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("language_downloads_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Language Downloads", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = if (downloadedCount == 0) {
                            "Nothing downloaded yet · about ${OnDeviceText.PACK_SIZE_MB} MB each"
                        } else {
                            "$downloadedCount downloaded · about ${downloadedCount * OnDeviceText.PACK_SIZE_MB} MB"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_language_downloads_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close language downloads",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "Get the language you're watching and the one you're translating to. " +
                    "English is built in. Downloads can use mobile data.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 10.dp),
            )
            if (isDownloadingAll) {
                OutlinedButton(
                    onClick = onStopDownloadAll,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stop_download_all_button"),
                ) {
                    Text("Stop after the current downloads")
                }
            } else if (remaining > 0) {
                OutlinedButton(
                    onClick = { isConfirming = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("download_all_button"),
                ) {
                    Text("Download all (about ${remaining * OnDeviceText.PACK_SIZE_MB} MB)")
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .testTag("language_downloads_list"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(OnDeviceText.LANGUAGE_PACKS, key = { it.tag }) { pack ->
                    LanguagePackRow(
                        pack = pack,
                        status = statuses[pack.tag] ?: PackStatus.NOT_DOWNLOADED,
                        onDownload = { onDownload(pack.tag) },
                        onDelete = { onDelete(pack.tag) },
                    )
                }
                item { Spacer(modifier = Modifier.height(4.dp)) }
            }
        }
    }
}

@Composable
private fun ConfirmDownloadAll(remaining: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download all languages?") },
        text = {
            Text(
                "This downloads $remaining languages, about ${remaining * OnDeviceText.PACK_SIZE_MB} MB in total. " +
                    "Wi-Fi is best. Keep SubGlass open until it finishes."
            )
        },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("confirm_download_all_button")) { Text("Download all") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LanguagePackRow(
    pack: LanguagePack,
    status: PackStatus,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (status == PackStatus.DOWNLOADED) colors.primary.copy(alpha = 0.6f) else colors.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = pack.flagEmoji, fontSize = 22.sp)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = pack.name, style = MaterialTheme.typography.titleMedium)
                val note = if (pack.readableOnScreen) "" else " · can't be read on screen"
                Text(
                    text = when (status) {
                        PackStatus.NOT_DOWNLOADED -> "Not downloaded"
                        PackStatus.WAITING -> "Waiting to download"
                        PackStatus.DOWNLOADING -> "Downloading…"
                        PackStatus.DOWNLOADED -> "Ready offline"
                        PackStatus.FAILED -> "Download failed. Check your connection and free space."
                    } + if (status == PackStatus.FAILED) "" else note,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (status) {
                        PackStatus.DOWNLOADED -> colors.primary
                        PackStatus.FAILED -> colors.error
                        else -> colors.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("pack_status_${pack.tag}"),
                )
            }
            when (status) {
                // A waiting language can be fetched right away instead.
                PackStatus.NOT_DOWNLOADED, PackStatus.WAITING -> PackButton(
                    Icons.Rounded.Download, "Download ${pack.name}", colors.primary, "pack_download_${pack.tag}", onDownload,
                )
                PackStatus.FAILED -> PackButton(
                    Icons.Rounded.Refresh, "Retry ${pack.name}", colors.primary, "pack_download_${pack.tag}", onDownload,
                )
                PackStatus.DOWNLOADED -> PackButton(
                    Icons.Rounded.Delete, "Delete ${pack.name}", colors.onSurfaceVariant, "pack_delete_${pack.tag}", onDelete,
                )
                PackStatus.DOWNLOADING -> Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun PackButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
        Icon(imageVector = icon, contentDescription = description, tint = tint)
    }
}
