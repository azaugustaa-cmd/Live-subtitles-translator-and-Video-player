package com.example.data

import com.example.core.SubtitleShape
import com.example.core.TranslationResult

private const val MAX_LINES = 200

/** One failed attempt can be bad luck; after this many a line is taken to be untranslatable. */
private const val ATTEMPTS = 2

/** The lines of the current video, recognised by the shape of their lettering. */
class LineMemory {
    private class Line(val context: Any, val shape: SubtitleShape, var result: TranslationResult, var failures: Int)

    /** Most recently seen first. */
    private val lines = ArrayDeque<Line>()

    /** [context] is everything besides the line that affects the result. */
    @Synchronized
    fun find(shape: SubtitleShape, context: Any): TranslationResult? {
        val line = closest(shape, context) ?: return null
        lines.remove(line)
        lines.addFirst(line)
        return line.result.takeIf { it.detected || line.failures >= ATTEMPTS }
    }

    @Synchronized
    fun remember(shape: SubtitleShape, context: Any, result: TranslationResult) {
        val failures = if (result.detected) 0 else 1
        val known = closest(shape, context)
        if (known != null) {
            known.result = result
            known.failures = if (result.detected) 0 else known.failures + failures
            return
        }
        lines.addFirst(Line(context, shape, result, failures))
        if (lines.size > MAX_LINES) lines.removeLast()
    }

    /** Remembers lettering that needs no translation, so it isn't looked at again. */
    @Synchronized
    fun ignore(shape: SubtitleShape, context: Any, result: TranslationResult) {
        closest(shape, context)?.let(lines::remove)
        lines.addFirst(Line(context, shape, result.copy(detected = false), failures = ATTEMPTS))
    }

    @Synchronized
    fun isEmpty(): Boolean = lines.isEmpty()

    @Synchronized
    fun clear() = lines.clear()

    private fun closest(shape: SubtitleShape, context: Any): Line? =
        lines.filter { it.context == context }
            .mapNotNull { line -> line.shape.similarityIfSameLine(shape)?.let { line to it } }
            .maxByOrNull { (_, similarity) -> similarity }
            ?.first
}
