package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.TranslationEngine
import com.example.ui.ApiKeyCheck

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeysSheet(
    savedKeys: Set<TranslationEngine>,
    check: ApiKeyCheck?,
    onSave: (TranslationEngine, String) -> Unit,
    onRemove: (TranslationEngine) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("api_keys_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "API Keys",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("close_api_keys_button")) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close API keys",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "Optional. Use your own key for more natural translations. Keys are encrypted on this " +
                    "phone and only sent to the service they belong to, which bills your account for what you use.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TranslationEngine.HOSTED.forEach { engine ->
                ApiKeyCard(
                    engine = engine,
                    isSaved = engine in savedKeys,
                    check = check?.takeIf { it.engine == engine },
                    onSave = { onSave(engine, it) },
                    onRemove = { onRemove(engine) },
                )
            }
        }
    }
}

@Composable
private fun ApiKeyCard(
    engine: TranslationEngine,
    isSaved: Boolean,
    check: ApiKeyCheck?,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
) {
    // Plain remember on purpose: a typed key must not end up in saved instance state.
    var input by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    val isChecking = check?.isChecking == true
    val canSave = input.isNotBlank() && !isChecking
    LaunchedEffect(isSaved) { if (isSaved) input = "" }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isSaved) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = engine.label,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (isSaved) {
                    Text(
                        text = "Key saved",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("key_saved_${engine.id}"),
                    )
                }
            }
            if (isSaved) {
                TextButton(onClick = onRemove, modifier = Modifier.testTag("key_remove_${engine.id}")) {
                    Text("Remove key")
                }
            } else {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("${engine.label} API key") },
                    singleLine = true,
                    enabled = !isChecking,
                    isError = check?.error != null,
                    supportingText = check?.error?.let { { Text(it) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(input) }),
                    modifier = Modifier.fillMaxWidth().testTag("key_input_${engine.id}"),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onSave(input) },
                        enabled = canSave,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("key_save_${engine.id}"),
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Check and save")
                        }
                    }
                    engine.keyPageUrl?.let { url ->
                        TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) { Text("Get a key") }
                    }
                }
            }
        }
    }
}
