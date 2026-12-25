package com.example

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.PackStatus
import com.example.ui.components.LanguageDownloadsSheet
import com.example.ui.theme.SubGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h820dp-xhdpi")
class LanguageDownloadsSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `each status offers the matching action`() {
        val downloads = mutableListOf<String>()
        val deletions = mutableListOf<String>()
        composeRule.setContent {
            SubGlassTheme {
                LanguageDownloadsSheet(
                    statuses = mapOf(
                        "ar" to PackStatus.FAILED,
                        "zh" to PackStatus.DOWNLOADED,
                        "nl" to PackStatus.DOWNLOADING,
                    ),
                    onDownload = { downloads += it },
                    onDownloadAll = { downloads += "all" },
                    onStopDownloadAll = {},
                    onDelete = { deletions += it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("download_all_button").performClick()
        assertEquals("asks before downloading this much", emptyList<String>(), downloads)
        composeRule.onNodeWithTag("confirm_download_all_button").performClick()
        assertEquals(listOf("all"), downloads)
        downloads.clear()

        composeRule.onNodeWithTag("pack_download_ar").performClick()
        composeRule.onNodeWithTag("pack_delete_zh").performClick()
        composeRule.onNodeWithTag("pack_download_nl").assertDoesNotExist()
        composeRule.onNodeWithTag("pack_status_nl").assertTextContains("Downloading", substring = true)
        composeRule.onNodeWithTag("language_downloads_list").performScrollToNode(hasTestTag("pack_download_vi"))
        composeRule.onNodeWithTag("pack_download_vi").performClick()

        assertEquals(listOf("ar", "vi"), downloads)
        assertEquals(listOf("zh"), deletions)
    }
}
