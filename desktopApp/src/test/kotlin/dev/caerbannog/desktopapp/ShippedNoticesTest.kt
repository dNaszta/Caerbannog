package dev.caerbannog.desktopapp

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/**
 * M10-04c: the installers must carry THIRD_PARTY_NOTICES.md and the licenses/ folder (BSD-3-Clause notice of
 * RE2/J for binary redistribution). The contract (architect ruling): the Gradle Sync task `prepareShippedNotices`
 * fills `build/shippedResources/common` (the Compose `appResourcesRootDir/common` convention, copied into every
 * installer) with the repo root file and the root `licenses/` folder; `tasks.test` passes that directory as the
 * system property `shippedNoticesDir`. No committed duplicates.
 */
class ShippedNoticesTest {
    // Gradle runs module tests with the module directory as working directory.
    private val moduleDir = File(System.getProperty("user.dir"))
    private val repoRoot = moduleDir.parentFile
    private val shipped = File(
        System.getProperty("shippedNoticesDir") ?: error("System property shippedNoticesDir is not set by tasks.test"),
    )

    @Test
    fun `app resources contain THIRD_PARTY_NOTICES md equal to the repo copy`() {
        val file = File(shipped, "THIRD_PARTY_NOTICES.md")
        assertTrue(file.isFile, "Expected $file to exist (shipped notices), but it is missing")
        assertContentEquals(File(repoRoot, "THIRD_PARTY_NOTICES.md").readBytes(), file.readBytes(),
            "Shipped THIRD_PARTY_NOTICES.md differs from the repo root copy")
    }

    @Test
    fun `notices file says where it is shipped`() {
        val text = File(repoRoot, "THIRD_PARTY_NOTICES.md").readText()
        assertTrue(text.contains("shippedResources"),
            "THIRD_PARTY_NOTICES.md must mention where the notices are shipped (shippedResources)")
    }

    // M10-04g: licence texts the runtime classpath asks to be redistributed with binaries.
    private val expectedLicenceFiles = listOf(
        "RE2J-LICENSE.txt",
        "APACHE-2.0.txt",
        "NOTICE-proton-j.txt",
        "PAHO-EDL-1.0.txt",
        "JAVA-KEYRING-LICENSE.txt",
        "JKEYCHAIN-LICENSE.txt",
        "ZSTD-JNI-LICENSE.txt",
        "DBUS-JAVA-LICENSE.txt",
        "SECRET-SERVICE-LICENSE.txt",
        "SLF4J-LICENSE.txt",
        "NOTICE-snappy-java.txt",
        "NETTY-NOTICE.txt",
    )

    @Test
    fun `every expected and every repo licence file is non-blank and shipped with equal bytes`() {
        val problems = mutableListOf<String>()
        for (name in expectedLicenceFiles) {
            val source = File(repoRoot, "licenses/$name")
            when {
                !source.isFile -> problems += "licenses/$name is missing in the repo"
                source.readText().isBlank() -> problems += "licenses/$name is empty"
            }
        }
        val inRepo = File(repoRoot, "licenses").listFiles { f -> f.isFile }.orEmpty()
        if (inRepo.isEmpty()) problems += "repo licenses/ folder is empty or missing"
        for (source in inRepo) {
            val copy = File(shipped, "licenses/${source.name}")
            when {
                !copy.isFile -> problems += "licenses/${source.name} is not shipped (missing in $shipped/licenses)"
                !source.readBytes().contentEquals(copy.readBytes()) -> problems += "shipped ${source.name} differs from the repo copy"
            }
        }
        val re2j = File(repoRoot, "licenses/RE2J-LICENSE.txt")
        if (re2j.isFile && !re2j.readText().contains("Redistribution")) problems += "RE2J-LICENSE.txt does not look like the BSD-3-Clause text"
        assertTrue(problems.isEmpty(), "Licence files not in place:\n" + problems.joinToString("\n"))
    }

    // Exact file name in backticks, with or without the licenses/ prefix; a substring of another name does not count.
    private fun named(notices: String, fileName: String): Boolean =
        notices.contains("`$fileName`") || notices.contains("`licenses/$fileName`")

    @Test
    fun `every file in licenses is named in THIRD_PARTY_NOTICES md`() {
        val notices = File(repoRoot, "THIRD_PARTY_NOTICES.md").readText()
        val unnamed = File(repoRoot, "licenses").listFiles { f -> f.isFile }.orEmpty().map { it.name }
            .filter { !named(notices, it) }
        val missingFromNotices = expectedLicenceFiles.filter { !named(notices, it) }
        assertTrue(unnamed.isEmpty() && missingFromNotices.isEmpty(),
            "THIRD_PARTY_NOTICES.md must name every licence file. Files in licenses/ not named: $unnamed; " +
                "expected files not named: $missingFromNotices")
    }

    @Test
    fun `package workflow runs when the notices change`() {
        val workflow = File(repoRoot, ".github/workflows/package.yml").readText()
        val paths = workflow.lines().map { it.trim() }
        for (entry in listOf("- 'THIRD_PARTY_NOTICES.md'", "- 'licenses/**'")) {
            assertTrue(entry in paths, "package.yml paths: filter must contain $entry, but it does not")
        }
    }

    @Test
    fun `gitattributes keeps licence files byte-exact`() {
        val lines = File(repoRoot, ".gitattributes").takeIf { it.isFile }?.readLines().orEmpty().map { it.trim() }
        assertTrue("licenses/** -text" in lines, ".gitattributes must contain the line 'licenses/** -text'")
    }

    @Test
    fun `SLF4J licence keeps the CRLF bytes of the jar`() {
        for (f in listOf(File(repoRoot, "licenses/SLF4J-LICENSE.txt"), File(shipped, "licenses/SLF4J-LICENSE.txt"))) {
            assertTrue(f.isFile && String(f.readBytes(), Charsets.ISO_8859_1).contains("\r\n"),
                "$f must exist and contain CRLF line endings (upstream-exact)")
        }
    }

    @Test
    fun `every Netty licence file named by the Netty NOTICE is shipped with equal bytes`() {
        val notice = File(repoRoot, "licenses/NETTY-NOTICE.txt")
        assertTrue(notice.isFile, "licenses/NETTY-NOTICE.txt is missing")
        val named = Regex("""license/((?:LICENSE|NOTICE)\.[A-Za-z0-9._-]+\.txt)""").findAll(notice.readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue(named.isNotEmpty(), "NETTY-NOTICE.txt names no license/ files; is it the real Netty NOTICE.txt?")
        val problems = mutableListOf<String>()
        for (n in named) {
            val source = File(repoRoot, "licenses/NETTY-$n")
            val copy = File(shipped, "licenses/NETTY-$n")
            when {
                !source.isFile -> problems += "licenses/NETTY-$n is missing in the repo"
                !copy.isFile -> problems += "licenses/NETTY-$n is not shipped"
                !source.readBytes().contentEquals(copy.readBytes()) -> problems += "shipped NETTY-$n differs"
            }
        }
        assertTrue(problems.isEmpty(), "Netty licence files not in place:\n" + problems.joinToString("\n"))
    }
}
