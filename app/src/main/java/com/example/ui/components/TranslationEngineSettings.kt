package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ClaudeEffort
import com.example.core.ClaudeModel
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.data.SubtitleTranslators

/** Contents of the Style tab's "Translation Engine" card. */
@Composable
fun TranslationEngineSettings(
    settings: OverlaySettings,
    onSelectEngine: (TranslationEngine) -> Unit,
    onSelectFallback: (TranslationEngine?) -> Unit,
    onSelectClaudeModel: (ClaudeModel) -> Unit,
    onSelectClaudeEffort: (ClaudeEffort) -> Unit,
    onQuickDraftChange: (Boolean) -> Unit,
    onSendImagesChange: (Boolean) -> Unit,
    onManageLanguages: () -> Unit,
    onManageKeys: () -> Unit,
) {
    val engine = settings.translationEngine
    val isOnDevice = engine == TranslationEngine.ON_DEVICE
    val hostedInUse = if (isOnDevice) settings.fallbackEngine else engine

    ChoiceRow(
        options = TranslationEngine.entries,
        selected = engine,
        label = { it.label },
        tag = { "engine_chip_${it.id}" },
        onSelect = onSelectEngine,
    )
    Note(
        if (isOnDevice) {
            "Private and works offline after a one-time download per language. " +
                "Can't read Russian, Ukrainian, Greek, Arabic, Hebrew or Thai from the screen."
        } else {
            "More natural translations in the tone you pick. Your phone reads the subtitle and sends " +
                "its text to ${engine.label}, using your own key."
        }
    )

    if (isOnDevice) {
        Label("WHEN THE PHONE CAN'T TRANSLATE A LINE")
        ChoiceRow(
            options = listOf(null) + TranslationEngine.HOSTED,
            selected = settings.fallbackEngine,
            label = { it?.label ?: "Skip it" },
            tag = { "fallback_chip_${it?.id ?: "off"}" },
            onSelect = onSelectFallback,
        )
        settings.fallbackEngine?.let {
            Note(
                "Sends only that line to ${it.label}, up to ${SubtitleTranslators.MAX_AUTOMATIC_REQUESTS} " +
                    "times per video. Those subtitles are labelled."
            )
        }
    }

    if (hostedInUse == TranslationEngine.CLAUDE) {
        Label("CLAUDE MODEL")
        ChoiceRow(
            options = ClaudeModel.entries,
            selected = settings.claudeModel,
            label = { it.label },
            tag = { "claude_model_${it.name.lowercase()}" },
            onSelect = onSelectClaudeModel,
        )
        Note(settings.claudeModel.note)
        Label("CLAUDE EFFORT")
        ChoiceRow(
            options = ClaudeEffort.entries,
            selected = settings.claudeEffort,
            label = { it.label },
            tag = { "claude_effort_${it.id}" },
            onSelect = onSelectClaudeEffort,
        )
        Note("Higher effort is slower and costs more. Low suits most subtitles.")
    }

    if (!isOnDevice) {
        SwitchRow(
            title = "Show a quick draft first",
            note = "Shows your phone's own translation until ${engine.label}'s arrives. Only for languages " +
                "you have downloaded.",
            checked = settings.showQuickDraft,
            tag = "quick_draft_switch",
            onChange = onQuickDraftChange,
        )
    }
    if (hostedInUse != null) {
        SwitchRow(
            title = "Send subtitle images",
            note = "Off: only text is ever sent. On: if your phone can't read a subtitle, a small " +
                "picture of it goes to ${hostedInUse.label}, including the film behind the words.",
            checked = settings.sendImagesToApi,
            tag = "send_images_switch",
            onChange = onSendImagesChange,
        )
    }

    // Quick drafts need downloaded languages too.
    WideButton("Manage language downloads", "manage_languages_button", onManageLanguages)
    WideButton("Manage API keys", "manage_api_keys_button", onManageKeys)
}

@Composable
private fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag(option)),
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, note: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Note(note)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WideButton(text: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) {
        Text(text)
    }
}
