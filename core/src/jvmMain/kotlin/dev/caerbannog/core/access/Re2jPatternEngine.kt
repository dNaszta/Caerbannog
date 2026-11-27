package dev.caerbannog.core.access

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException

/**
 * [PatternEngine] over RE2/J (owner decision 2026-11-27, OQ-1). RabbitMQ's Erlang `re` runs without UTF mode, so it reads pattern and name as BYTES. RE2/J reads
 * characters, so both are fed as their UTF-8 bytes, one Latin-1 character per byte: this removes the non-ASCII differences at the cause. What still differs is
 * listed in [KnownDivergences]. RE2/J runs in linear time, so no step budget is needed.
 */
internal class Re2jPatternEngine : PatternEngine {
    override fun compile(pattern: String): PatternCompilation =
        if (hasBraceEscapeAboveFf(pattern)) PatternCompilation.Rejected else compileWithRe2j(pattern)

    private fun compileWithRe2j(pattern: String): PatternCompilation =
        try {
            val compiled = Pattern.compile(asByteChars(pattern))
            PatternCompilation.Compiled(CompiledPattern { name -> compiled.matcher(asByteChars(name)).find() })
        } catch (_: PatternSyntaxException) {
            PatternCompilation.Rejected
        }

    /**
     * Erlang `re` has no UTF mode, so the broker cannot store `\x{100}` or higher (400 `invalid_regexp`, NEW-119), while RE2/J reads it. This is not a
     * name-dependent difference, so it is a rejection here and not a [KnownDivergences] entry. It is conservative: `\\x{100}` (an escaped backslash
     * followed by text) is rejected too, which only ever turns an answer into "could not be read".
     */
    private fun hasBraceEscapeAboveFf(pattern: String): Boolean = ABOVE_FF_BRACE_ESCAPE.containsMatchIn(pattern)

    private fun asByteChars(text: String): String {
        val bytes = text.encodeToByteArray()
        return String(CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() })
    }
}

private val ABOVE_FF_BRACE_ESCAPE = Regex("""\\x\{0*[1-9a-fA-F][0-9a-fA-F]{2,}\}""")

actual fun defaultPatternEngine(): PatternEngine = Re2jPatternEngine()
