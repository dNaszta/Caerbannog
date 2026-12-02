package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * M10-08 step 2: ONE table for the tag decisions the Clients tab, the Sign-in tab, the Permissions tab and the three tools share (brief finding "from a shared pure function, not a second copy").
 * The table is the spec's: connections need `administrator`, `monitoring` or `management` (S-H); the node list (plugin line) `administrator` or `monitoring`; permissions `administrator`.
 * Tags match exactly (case-sensitive). The view models' own behaviour is pinned by their existing tests, which must stay green when they call this function.
 */
class AccessTagRulesTest {
    private data class Row(val tags: List<String>, val connections: Boolean, val ownOnly: Boolean, val plugins: Boolean, val permissions: Boolean)

    private val table = listOf(
        Row(emptyList(), connections = false, ownOnly = false, plugins = false, permissions = false),
        Row(listOf("policymaker"), connections = false, ownOnly = false, plugins = false, permissions = false),
        Row(listOf("management"), connections = true, ownOnly = true, plugins = false, permissions = false),
        Row(listOf("monitoring"), connections = true, ownOnly = false, plugins = true, permissions = false),
        Row(listOf("administrator"), connections = true, ownOnly = false, plugins = true, permissions = true),
        Row(listOf("management", "monitoring"), connections = true, ownOnly = false, plugins = true, permissions = false),
        Row(listOf("management", "administrator"), connections = true, ownOnly = false, plugins = true, permissions = true),
        Row(listOf("policymaker", "management"), connections = true, ownOnly = true, plugins = false, permissions = false),
        Row(listOf("Administrator", "MONITORING", "Management"), connections = false, ownOnly = false, plugins = false, permissions = false),
        Row(listOf("administrators", "monitoring "), connections = false, ownOnly = false, plugins = false, permissions = false),
    )

    @Test
    fun `canSeeConnections follows the table`() = table.forEach { assertEquals(it.connections, AccessTagRules.canSeeConnections(it.tags), "tags ${it.tags}") }

    @Test
    fun `seesOwnConnectionsOnly follows the table`() = table.forEach { assertEquals(it.ownOnly, AccessTagRules.seesOwnConnectionsOnly(it.tags), "tags ${it.tags}") }

    @Test
    fun `canReadPlugins follows the table`() = table.forEach { assertEquals(it.plugins, AccessTagRules.canReadPlugins(it.tags), "tags ${it.tags}") }

    @Test
    fun `canReadPermissions follows the table`() = table.forEach { assertEquals(it.permissions, AccessTagRules.canReadPermissions(it.tags), "tags ${it.tags}") }
}
