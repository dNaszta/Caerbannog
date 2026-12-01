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
    fun `app resources contain the RE2J licence`() {
        val file = File(shipped, "licenses/RE2J-LICENSE.txt")
        assertTrue(file.isFile, "Expected $file to exist (BSD-3-Clause notice of RE2/J), but it is missing")
        assertTrue(file.readText().contains("BSD") || file.readText().contains("Redistribution"),
            "RE2J-LICENSE.txt does not look like the BSD-3-Clause text")
    }

    @Test
    fun `every licence file in the repo licenses folder is shipped unchanged`() {
        val source = File(repoRoot, "licenses").listFiles { f -> f.isFile }.orEmpty()
        assertTrue(source.isNotEmpty(), "Repo licenses/ folder is empty or missing")
        for (f in source) {
            val copy = File(shipped, "licenses/${f.name}")
            assertTrue(copy.isFile, "Expected $copy to exist, but licenses/${f.name} is not shipped")
            assertContentEquals(f.readBytes(), copy.readBytes(), "Shipped ${f.name} differs from the repo copy")
        }
    }

    @Test
    fun `gradle build points the packaging at the app resources root`() {
        val build = File(moduleDir, "build.gradle.kts").readText()
        assertTrue(build.contains("appResourcesRootDir"),
            "desktopApp/build.gradle.kts does not set appResourcesRootDir, so the installers would not ship the notices")
        assertTrue(build.contains("prepareShippedNotices"),
            "desktopApp/build.gradle.kts does not register prepareShippedNotices, so nothing copies the notices")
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
    )

    @Test
    fun `every expected licence file is in the repo and shipped with equal bytes`() {
        val problems = mutableListOf<String>()
        for (name in expectedLicenceFiles) {
            val source = File(repoRoot, "licenses/$name")
            val copy = File(shipped, "licenses/$name")
            when {
                !source.isFile -> problems += "licenses/$name is missing in the repo"
                !copy.isFile -> problems += "licenses/$name is not shipped (missing in $shipped/licenses)"
                !source.readBytes().contentEquals(copy.readBytes()) -> problems += "shipped $name differs from the repo copy"
            }
        }
        assertTrue(problems.isEmpty(), "Licence files not in place:\n" + problems.joinToString("\n"))
    }

    @Test
    fun `every expected licence file is not empty`() {
        val problems = expectedLicenceFiles.filter { name ->
            val f = File(repoRoot, "licenses/$name")
            !f.isFile || f.readText().isBlank()
        }
        assertTrue(problems.isEmpty(), "Licence files missing or empty in licenses/: $problems")
    }

    @Test
    fun `every file in licenses is named in THIRD_PARTY_NOTICES md`() {
        val notices = File(repoRoot, "THIRD_PARTY_NOTICES.md").readText()
        val unnamed = File(repoRoot, "licenses").listFiles { f -> f.isFile }.orEmpty().map { it.name }
            .filter { !notices.contains(it) }
        val missingFromNotices = expectedLicenceFiles.filter { !notices.contains(it) }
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
}
