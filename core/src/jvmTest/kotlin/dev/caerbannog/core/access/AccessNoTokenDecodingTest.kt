package dev.caerbannog.core.access

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): owner decision AQ3 (2026-11-25), no local token decoding in v1. A small source guard: nothing under `core/access` and no Access gateway file of
 * `data-rabbit` mentions a Base64 or JWT decoder. (The secret GUARD recognises the SHAPE of a token with a regular expression; it never decodes one.) Revisit only with the
 * architect's word and the spike S-B. Comments are not exempt on purpose: a comment that names a decoder is a sign someone is about to write one.
 */
class AccessNoTokenDecodingTest {
    private val forbidden = listOf("Base64", "decodeJwt", "JWTParser", "JwtParser", "com.auth0", "com.nimbusds", "io.jsonwebtoken", "kotlin.io.encoding")

    private fun root(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return checkNotNull(dir) { "settings.gradle.kts not found above ${System.getProperty("user.dir")}" }
    }

    private fun accessSources(): List<File> {
        val root = root()
        val core = File(root, "core/src/commonMain/kotlin/dev/caerbannog/core/access").listFiles { f -> f.extension == "kt" }.orEmpty().toList()
        val data = listOf("ManagementAccessGateway.kt", "AccessRequests.kt").map { File(root, "data-rabbit/src/main/kotlin/dev/caerbannog/datarabbit/$it") }
        return core + data
    }

    @Test
    fun `the guard looks at the files it is meant to look at`() {
        val names = accessSources().map { it.name }
        assertTrue("SecretGuard.kt" in names && "SignInPresenter.kt" in names && "ManagementAccessGateway.kt" in names, "files seen: $names")
        assertTrue(accessSources().all { it.isFile }, "a listed file does not exist: ${accessSources().filter { !it.isFile }}")
    }

    @Test
    fun `no access source decodes a token`() {
        val hits = accessSources().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> forbidden.any { it in line } }.map { (index, line) -> "${file.name}:${index + 1}: ${line.trim()}" }
        }
        assertTrue(hits.isEmpty(), "token decoding is not allowed in v1 (AQ3):\n" + hits.joinToString("\n"))
    }
}
