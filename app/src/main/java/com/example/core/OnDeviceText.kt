package com.example.core

import java.lang.Character.UnicodeScript
import kotlin.math.abs

/** Writing systems the on-device text recognizer ships a model for. */
enum class OcrScript(val fallbackLanguage: String?) {
    JAPANESE("ja"),
    KOREAN("ko"),
    CHINESE("zh"),
    DEVANAGARI("hi"),
    LATIN(null),
}

/** A downloadable translation model, identified by its ML Kit tag. */
data class LanguagePack(
    val tag: String,
    val name: String,
    val flagEmoji: String,
    val readableOnScreen: Boolean,
)

data class OcrCandidate(val script: OcrScript, val text: String)

/** Pure text and language rules used by the on-device engine. */
object OnDeviceText {
    const val BUILT_IN_LANGUAGE = "en"
    const val PACK_SIZE_MB = 30

    private const val MIN_NATIVE_LETTERS = 2
    private const val MIN_NATIVE_RATIO = 0.4f

    private val whitespace = Regex("\\s+")
    private val dialogueDash = Regex("^[-–—]")
    private val languagesWithoutOcr = setOf("ru", "uk", "el", "ar", "he", "th")

    /** Maps catalog and language-ID tags to the tags ML Kit Translate uses; null when undetermined. */
    fun toMlKitTag(code: String): String? {
        val lower = code.lowercase()
        // Language ID reports romanised text as e.g. "ja-Latn", which the translator cannot read.
        if (lower == "auto" || lower == "und" || lower.endsWith("-latn")) return null
        return when (val base = lower.substringBefore('-')) {
            "fil" -> "tl"
            "iw" -> "he"
            "in" -> "id"
            else -> base
        }
    }

    /** Every language that needs a download. Both Chinese variants share one model. */
    val LANGUAGE_PACKS: List<LanguagePack> by lazy {
        LanguageCatalog.TARGET_LANGUAGES
            .groupBy { requireNotNull(toMlKitTag(it.code)) }
            .minus(BUILT_IN_LANGUAGE)
            .map { (tag, variants) ->
                LanguagePack(
                    tag = tag,
                    name = variants.first().englishName.substringBefore(" ("),
                    flagEmoji = variants.first().flagEmoji,
                    readableOnScreen = scriptsFor(tag).isNotEmpty(),
                )
            }
            .sortedBy { it.name }
    }

    fun downloadingMessage(tags: List<String>): String {
        val names = tags.joinToString(" and ") { tag ->
            LANGUAGE_PACKS.firstOrNull { it.tag == tag }?.name ?: tag
        }
        return "Downloading $names… (one time, about ${tags.size * PACK_SIZE_MB} MB)"
    }

    /** Recognizers to try for a source language; empty when its script cannot be read on-device. */
    fun scriptsFor(sourceCode: String): List<OcrScript> = when (val tag = toMlKitTag(sourceCode)) {
        null -> OcrScript.entries
        "ja" -> listOf(OcrScript.JAPANESE)
        "ko" -> listOf(OcrScript.KOREAN)
        "zh" -> listOf(OcrScript.CHINESE)
        "hi" -> listOf(OcrScript.DEVANAGARI)
        else -> if (tag in languagesWithoutOcr) emptyList() else listOf(OcrScript.LATIN)
    }

    /**
     * Picks the recognizer output that best matches its own script. Every recognizer also reads
     * Latin, so a non-Latin one only wins when much of its text is in its native script. Returns
     * null when nothing fits, which is typical of scripts such as Arabic that no recognizer knows.
     */
    fun pickBest(candidates: List<OcrCandidate>): OcrCandidate? {
        val readable = candidates.filter { c -> c.text.any(Char::isLetter) }
        return readable
            .filter { it.script != OcrScript.LATIN }
            .map { it to nativeLetters(it) }
            .filter { (candidate, native) ->
                native >= MIN_NATIVE_LETTERS &&
                    native >= candidate.text.count(Char::isLetter) * MIN_NATIVE_RATIO
            }
            .maxByOrNull { (_, native) -> native }
            ?.first
            ?: readable.firstOrNull { it.script == OcrScript.LATIN }
    }

    private fun nativeLetters(candidate: OcrCandidate): Int {
        val text = candidate.text
        return when (candidate.script) {
            // Kanji alone is ambiguous with Chinese, so Japanese needs at least one kana.
            OcrScript.JAPANESE -> if (text.any(::isKana)) text.count { isKana(it) || isHan(it) } else 0
            OcrScript.KOREAN -> text.count { it in '\uAC00'..'\uD7A3' }
            OcrScript.CHINESE -> text.count(::isHan)
            OcrScript.DEVANAGARI -> text.count { it.isLetter() && it in '\u0900'..'\u097F' }
            OcrScript.LATIN -> 0
        }
    }

    // Excludes the long-vowel mark, which recognizers confuse with a dash.
    private fun isKana(c: Char) = c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FA'

    private fun isHan(c: Char) = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    /**
     * False when a translation is clearly in the wrong language because it is mostly written in
     * another script, such as Cyrillic for English.
     */
    fun isInScriptOf(text: String, targetCode: String): Boolean {
        val expected = when (toMlKitTag(targetCode)) {
            "ja" -> setOf(UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HAN)
            "ko" -> setOf(UnicodeScript.HANGUL)
            "zh" -> setOf(UnicodeScript.HAN)
            "hi" -> setOf(UnicodeScript.DEVANAGARI)
            "ru", "uk" -> setOf(UnicodeScript.CYRILLIC)
            "el" -> setOf(UnicodeScript.GREEK)
            "ar" -> setOf(UnicodeScript.ARABIC)
            "he" -> setOf(UnicodeScript.HEBREW)
            "th" -> setOf(UnicodeScript.THAI)
            else -> setOf(UnicodeScript.LATIN)
        }
        // Names and brands often stay in Latin letters, so those never count against a translation.
        val foreign = text.filter(Char::isLetter).map { UnicodeScript.of(it.code) }
            .filter { it != UnicodeScript.LATIN && it != UnicodeScript.COMMON && it != UnicodeScript.INHERITED }
        return foreign.count { it !in expected } * 2 <= text.count(Char::isLetter)
    }

    /**
     * Reduces a line to what matters for recognising it again: its letters and digits, and whether
     * it asks a question. Punctuation and spacing are what readers get wrong most often.
     */
    fun fingerprint(text: String): String {
        val letters = text.lowercase().filter(Char::isLetterOrDigit)
        return if (letters.isNotEmpty() && text.any { it in "?？؟" }) "$letters?" else letters
    }

    /**
     * True when at most [tolerance] of two fingerprints differs, so they are probably one line read
     * twice. A changed number is never ignored.
     */
    fun isSameLine(a: String, b: String, tolerance: Float): Boolean {
        if (a == b) return true
        val allowed = (minOf(a.length, b.length) * tolerance).toInt()
        if (allowed == 0 || abs(a.length - b.length) > allowed) return false
        if (a.endsWith('?') != b.endsWith('?') || a.filter(Char::isDigit) != b.filter(Char::isDigit)) return false
        return editDistance(a, b) <= allowed
    }

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val replaced = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(replaced, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** Rejoins a sentence wrapped over several lines, keeping "- Hi" / "- Hello" speakers apart. */
    fun joinWrappedLines(text: String): String {
        val out = StringBuilder()
        for (raw in text.lines()) {
            val line = raw.trim().replace(whitespace, " ")
            if (line.isEmpty()) continue
            if (out.isNotEmpty()) {
                when {
                    dialogueDash.containsMatchIn(line) -> out.append('\n')
                    isUnspaced(out.last()) && isUnspaced(line.first()) -> Unit
                    else -> out.append(' ')
                }
            }
            out.append(line)
        }
        return out.toString()
    }

    private fun isUnspaced(c: Char) =
        isKana(c) || isHan(c) || c == 'ー' || c in '\u3001'..'\u301F' || c in '\uFF01'..'\uFF1F'
}
