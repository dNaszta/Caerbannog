package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * M10-08 step 2 (architect ruling 2026-12-02): `ClientsViewModel`, `PermissionsViewModel` and `SignInViewModel` call [AccessTagRules] where the rules overlap, so there is one table. A source check
 * (no network, no clock): each file mentions `AccessTagRules` and no longer keeps its own private tag sets. Their existing behaviour tests must stay green (no behaviour change).
 */
class AccessToolsUseTagRulesTest {
    private fun source(name: String): String {
        val dirs = listOf("src/commonMain/kotlin/dev/caerbannog/core/access", "core/src/commonMain/kotlin/dev/caerbannog/core/access")
        val file = dirs.map { java.io.File(it, name) }.firstOrNull { it.exists() } ?: throw AssertionError("cannot find $name from ${java.io.File(".").absoluteFile}")
        return file.readText()
    }

    @Test
    fun `the three view models call AccessTagRules`() {
        for (name in listOf("ClientsViewModel.kt", "PermissionsViewModel.kt", "SignInViewModel.kt")) {
            assertTrue(source(name).contains("AccessTagRules."), "$name must use AccessTagRules")
        }
    }

    @Test
    fun `the Clients view model keeps no tag set of its own`() {
        val text = source("ClientsViewModel.kt")
        assertTrue(!text.contains("SEEING_TAGS") && !text.contains("BROKER_WIDE_TAGS"), "ClientsViewModel still has its own tag sets")
    }
}
