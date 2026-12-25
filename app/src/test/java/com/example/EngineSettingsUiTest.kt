package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.core.ClaudeModel
import com.example.core.OverlaySettings
import com.example.core.TranslationEngine
import com.example.ui.ApiKeyCheck
import com.example.ui.components.ApiKeysSheet
import com.example.ui.components.TranslationEngineSettings
import com.example.ui.theme.SubGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h820dp-xhdpi")
class EngineSettingsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `keys can be entered, corrected and removed`() {
        val saved = mutableListOf<Pair<TranslationEngine, String>>()
        val removed = mutableListOf<TranslationEngine>()
        composeRule.setContent {
            SubGlassTheme {
                ApiKeysSheet(
                    savedKeys = setOf(TranslationEngine.GEMINI),
                    check = ApiKeyCheck(TranslationEngine.CLAUDE, false, "Claude didn't accept this key."),
                    onSave = { engine, key -> saved += engine to key },
                    onRemove = { removed += it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("key_save_claude").assertIsNotEnabled()
        composeRule.onNodeWithText("Claude didn't accept this key.").assertExists()
        composeRule.onNodeWithTag("key_input_claude").performTextInput("my-secret")
        composeRule.onNodeWithTag("key_input_claude").assert(
            SemanticsMatcher("is masked") { it.config[SemanticsProperties.EditableText].text == "•".repeat(9) }
        )
        composeRule.onNodeWithTag("key_save_claude").performClick()
        composeRule.onNodeWithTag("key_remove_gemini").performClick()
        assertEquals(listOf(TranslationEngine.CLAUDE to "my-secret"), saved)
        assertEquals(listOf(TranslationEngine.GEMINI), removed)
    }

    @Test
    fun `claude options appear when it is the fallback`() {
        var model: ClaudeModel? = null
        var images = false
        composeRule.setContent {
            SubGlassTheme {
                Surface {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TranslationEngineSettings(
                            settings = OverlaySettings(fallbackEngine = TranslationEngine.CLAUDE),
                            onSelectEngine = {},
                            onSelectFallback = {},
                            onSelectClaudeModel = { model = it },
                            onSelectClaudeEffort = {},
                            onQuickDraftChange = {},
                            onSendImagesChange = { images = it },
                            onManageLanguages = {},
                            onManageKeys = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("claude_model_opus").performScrollTo().performClick()
        composeRule.onNodeWithTag("send_images_switch").performScrollTo().performClick()
        assertEquals(ClaudeModel.OPUS, model)
        assertEquals(true, images)
    }
}
