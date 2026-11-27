package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-04: the contract of [defaultPatternEngine] (RE2/J, step 3): which constructs it reads, which it rejects, and that it never throws. The accepted rows are the
 * ones the live table measured as agreeing with the broker; the rejected ones are patterns the broker cannot store (400 `invalid_regexp`) and PCRE constructs RE2 does not read.
 * Red until step 3 (the actual is a stub that throws).
 */
class PatternEngineTest {
    private val engine get() = defaultPatternEngine()

    private fun contains(pattern: String, name: String): Boolean =
        (engine.compile(pattern) as? PatternCompilation.Compiled ?: error("pattern [$pattern] was rejected")).pattern.containsMatchIn(name)

    @Test
    fun `the search is unanchored and case sensitive`() {
        assertTrue(contains("ex", "my-ex.orders"))
        assertFalse(contains("EX", "ex"))
        assertFalse(contains("^ex$", "ex.orders"))
        assertTrue(contains("(?i)ex", "EX"))
    }

    @Test
    fun `constructs that the live rows measured as agreeing are read`() {
        for (pattern in listOf(".*", "^ex\\.", "[a-z]+", "[^a]", "[[:alpha:]]+", "\\d+", "\\w+", "a{1,3}", "^a|b$", "(?s)a.b", "(?m)^b$", "(?<n>ex)", "(?P<n>ex)", "\\x41", "\\p{L}+", "^(a+)+$", "a.*?b", "\\Aex\\z", "é")) {
            assertTrue(engine.compile(pattern) is PatternCompilation.Compiled, "[$pattern] should be read")
        }
    }

    @Test
    fun `constructs the broker cannot store or RE2 does not read are rejected, and compile never throws`() {
        for (pattern in listOf("[", "(", "*a", "a{2,1}", "[z-a]", "ab\\", "([unclosed", "(?=ex)ex", "ex(?!x)", "(?<=my-)ex", "(a)\\1", "a++b", "(?x) ex", "\\Aex\\Z")) {
            assertEquals(PatternCompilation.Rejected, engine.compile(pattern), "[$pattern] should be rejected")
        }
    }

    @Test
    fun `a pattern is matched in linear time, not backtracked`() {
        val started = System.nanoTime()
        assertFalse(contains("^(a+)+$", "a".repeat(255) + "b"))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000, "a nested quantifier on 255 characters took long: the engine backtracks")
    }

    @Test
    fun `the engine folds Latin-1 case on UTF-8 bytes where the broker does not (why the (?i) entry is a measured divergence, row NEW-065)`() {
        val compiled = (engine.compile("(?i)Á") as PatternCompilation.Compiled).pattern
        assertTrue(compiled.containsMatchIn("あ"), "RE2/J folds byte C3 to E3; the broker said Refused for this row")
    }

    /** M10-04d: patterns that stress RE2/J's limits (repeat counts, nesting, program size, escapes above the Unicode range, odd names). Any type of exception other than `PatternSyntaxException` fails here. */
    @Test
    fun `hostile patterns inside the 256 character limit never make compile throw`() {
        val hostile = listOf(
            "a{1001}", "a{1000}", "(a{1000}){1000}", "((a{100}){100}){100}", "(((a{50}){50}){50}){50}", "(a{500}){500}", "(?:a{1000}){2}",
            "(".repeat(128) + ")".repeat(128), "(".repeat(200) + "a" + ")".repeat(200), "[".repeat(200), "(?:".repeat(80) + "a" + ")".repeat(80),
            "\\x{110000}", "\\x{10FFFF}", "\\x{FFFFFFFF}", "\\x{}", "\\x{", "\\p{Foo}", "\\p{", "\\pZ", "\\P{L}", "[[:foo:]]", "[[:alpha:]", "[a-\\d]", "[\\d-z]",
            "(?P<n>a)(?P<n>b)", "(?P<>a)", "(?P<1n>a)", "(?<n", "(?i", "(?i:", "(?-", "(?", "(?#comment)", "(?|a|b)", "(*UTF8)a", "(*ANYCRLF)a", "\\Qab", "\\Q\\E", "\\E",
            "\\g{1}", "\\k<n>", "\\R", "\\X", "\\C", "\\G", "\\K", "\\h", "\\N", "\\8", "\\0", "\\o{101}", "\\cA", "\\ca", "\\c", "\\a\\e\\f",
            "a**", "a+*", "a{,3}", "a{3,}", "a{99999999999}", "a{2}{3}", "(?:)*", "()*", "(|a)*", "^*", "$+", "\\b+", "\\B*",
            "[\\x{100}-\\x{200}]", "[\\x{10FFFF}-\\x{0}]", "[\\p{L}-z]", "[^\\x00-\\x{10FFFF}]", "\\uFFFF", "\\U0001F600", "\\N{U+41}",
            "\ud800", "\udfff\ud800", "\u0000", "a\u0000b", "é".repeat(100), "\uFFFD".repeat(100), "(?i)" + "ſ".repeat(50), "(?i)K", "(?i)k",
        )
        for (pattern in hostile) {
            val result = try { engine.compile(pattern) } catch (e: Throwable) { error("compile threw ${e.javaClass.name} for [${pattern.take(40)}] (length ${pattern.length}): ${e.message}") }
            if (result is PatternCompilation.Compiled) {
                try { result.pattern.containsMatchIn("a") ; result.pattern.containsMatchIn("é") ; result.pattern.containsMatchIn("") } catch (e: Throwable) { error("matching threw ${e.javaClass.name} for [${pattern.take(40)}]: ${e.message}") }
            }
        }
    }

    @Test
    fun `a name with characters above the Latin-1 range or a lone surrogate never makes the match throw`() {
        val compiled = (engine.compile(".") as PatternCompilation.Compiled).pattern
        for (name in listOf("\uD800", "\uDFFF", "a\uD800b", "\uD83D\uDE00", "\u0000", "\uFFFF", "あ".repeat(85))) {
            try { compiled.containsMatchIn(name) } catch (e: Throwable) { error("match threw ${e.javaClass.name} for a name of ${name.length} chars: ${e.message}") }
        }
    }

    /** M10-04d ruling: Erlang `re` has no UTF mode, so a brace escape above FF cannot be stored (400 `invalid_regexp`, NEW-119); RE2/J reads it, so the engine must reject it. */
    @Test
    fun `a character value above FF is rejected, one up to FF is read`() {
        for (pattern in listOf("\\x{100}", "\\x{0100}", "\\x{10FFFF}", "[\\x{100}-\\x{200}]")) {
            assertEquals(PatternCompilation.Rejected, engine.compile(pattern), "[$pattern] should be rejected")
        }
        for (pattern in listOf("\\x{e9}", "\\x{00e9}", "\\xe9")) {
            assertTrue(engine.compile(pattern) is PatternCompilation.Compiled, "[$pattern] should be read")
        }
    }

    /** M10-04d step 4: edges of the above-FF check (a regex over the pattern text). */
    @Test
    fun `the above FF check has no false positive on values up to FF, and the odd spellings are decided`() {
        for (pattern in listOf("\\x{c3}", "\\xE9", "\\xC3\\xA9", "\\x{00e9}", "\\x{0000e9}", "\\x{00000000FF}", "\\x{0}", "\\x{ff}", "[\\x{e9}-\\x{ff}]", "\\\\x{1}")) {
            assertTrue(engine.compile(pattern) is PatternCompilation.Compiled, "[$pattern] should be read")
        }
        for (pattern in listOf("\\x{100}", "\\x{000100}", "\\x{FFFFFFFF}", "\\x{1000000000000}", "[a\\x{100}]", "[^\\x{FFF}]", "a\\x{1F600}b", "\\x{", "\\x{1", "\\x{}")) {
            assertEquals(PatternCompilation.Rejected, engine.compile(pattern), "[$pattern] should be rejected")
        }
        // documented as conservative: an escaped backslash followed by text is rejected too (only ever "could not be read")
        assertEquals(PatternCompilation.Rejected, engine.compile("\\\\x{100}"))
    }
}
