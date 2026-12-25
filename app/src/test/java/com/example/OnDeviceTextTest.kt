package com.example

import com.example.core.LanguageCatalog
import com.example.core.OcrCandidate
import com.example.core.OcrScript
import com.example.core.OnDeviceText
import com.google.mlkit.nl.translate.TranslateLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceTextTest {
    private fun pick(vararg candidates: Pair<OcrScript, String>) =
        OnDeviceText.pickBest(candidates.map { OcrCandidate(it.first, it.second) })?.script

    @Test
    fun `every catalog language maps to a supported translation model`() {
        LanguageCatalog.TARGET_LANGUAGES.forEach { language ->
            val tag = OnDeviceText.toMlKitTag(language.code)
            assertNotNull(language.englishName, tag?.let(TranslateLanguage::fromLanguageTag))
        }
    }

    @Test
    fun `undetermined and romanised tags are not treated as languages`() {
        listOf("auto", "und", "ja-Latn", "ru-Latn").forEach { assertNull(it, OnDeviceText.toMlKitTag(it)) }
        assertEquals("he", OnDeviceText.toMlKitTag("iw"))
    }

    @Test
    fun `scripts follow the source language`() {
        assertEquals(OcrScript.entries, OnDeviceText.scriptsFor("auto"))
        assertEquals(listOf(OcrScript.CHINESE), OnDeviceText.scriptsFor("zh-Hant"))
        assertEquals(listOf(OcrScript.LATIN), OnDeviceText.scriptsFor("vi"))
        assertTrue(OnDeviceText.scriptsFor("ru").isEmpty())
    }

    @Test
    fun `picks the recognizer matching the script on screen`() {
        assertEquals(
            OcrScript.JAPANESE,
            pick(
                OcrScript.JAPANESE to "終電はもう行ってしまった",
                OcrScript.CHINESE to "終電行",
                OcrScript.LATIN to "tEIt",
            ),
        )
        assertEquals(
            OcrScript.CHINESE,
            pick(OcrScript.JAPANESE to "我们走吧", OcrScript.CHINESE to "我们走吧", OcrScript.LATIN to "EN"),
        )
        assertEquals(
            OcrScript.KOREAN,
            pick(OcrScript.KOREAN to "안녕하세요", OcrScript.CHINESE to "", OcrScript.LATIN to "o"),
        )
        assertEquals(
            OcrScript.DEVANAGARI,
            pick(OcrScript.DEVANAGARI to "नमस्ते दोस्त", OcrScript.LATIN to "HHR"),
        )
    }

    @Test
    fun `stray native glyphs do not beat Latin text`() {
        assertEquals(
            OcrScript.LATIN,
            pick(
                OcrScript.JAPANESE to "Mira cómo cambia エ mar",
                OcrScript.CHINESE to "Mira 二 cambia 三 mar",
                OcrScript.LATIN to "Mira cómo cambia el mar",
            ),
        )
    }

    @Test
    fun `no letters means no subtitle`() {
        assertNull(pick(OcrScript.JAPANESE to "", OcrScript.LATIN to "12:30"))
    }

    @Test
    fun `wrapped lines are rejoined but speakers stay apart`() {
        assertEquals("Mira cómo cambia el mar", OnDeviceText.joinWrappedLines("Mira cómo\n cambia  el mar"))
        assertEquals("雨が止むまで、ここで待とう", OnDeviceText.joinWrappedLines("雨が止むまで、\nここで待とう"))
        assertEquals("- Hola.\n- Adiós.", OnDeviceText.joinWrappedLines("- Hola.\n- Adiós."))
    }

    @Test
    fun `translations in the wrong script are recognised`() {
        assertFalse(OnDeviceText.isInScriptOf("Доброе утро! Какой день.", "en"))
        assertFalse(OnDeviceText.isInScriptOf("صباح الخير", "es"))
        assertTrue(OnDeviceText.isInScriptOf("Good morning, Иван!", "en"))
        assertTrue(OnDeviceText.isInScriptOf("おはよう、John", "ja"))
        assertTrue(OnDeviceText.isInScriptOf("Доброе утро", "ru"))
        assertTrue("names stay in Latin letters", OnDeviceText.isInScriptOf("John Smith", "ar"))
        assertTrue(OnDeviceText.isInScriptOf("", "en"))
    }
}
