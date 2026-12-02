package dev.caerbannog.mcp

import dev.caerbannog.core.access.fakes.ReadOnlyToolNames
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * M10-08 step 2: the shared name denylist (core-testing `ReadOnlyToolNames`, also used by the Gherkin steps of features `14` and `25`) over the REAL tool list of the server, and a self-test
 * so that the list itself cannot silently go blind. The denylist is test tooling and passes today for the existing tools; the three new names are checked once they are listed.
 */
class ReadOnlyToolNamesTest {
    @Test
    fun `the real tool list has no name that changes access, closes a connection, touches queue messages or a shovel`() {
        val names = AccessToolsWorld().toolList().map { it.str("name")!! }
        assertTrue(names.size >= 13, "the premise: the list is read: $names")
        assertEquals(emptyList<String>(), ReadOnlyToolNames.all(names), "tools that look like a write: $names")
    }

    @Test
    fun `the list flags what the brief names and lets the legitimate names pass`() {
        val bad = listOf(
            "caerbannog_create_user", "caerbannog_set_permission", "caerbannog_set_tag", "caerbannog_delete_vhost", "caerbannog_add_topic_permission", "caerbannog_remove_user",
            "caerbannog_close_connection", "caerbannog_kill_connection",
            "caerbannog_purge_queue", "caerbannog_get_message", "caerbannog_read_queue", "caerbannog_ack_message", "caerbannog_consume_queue",
            "caerbannog_create_shovel", "caerbannog_remove_shovel", "caerbannog_forward_shovel",
        )
        for (name in bad) assertTrue(ReadOnlyToolNames.all(listOf(name)).isNotEmpty(), "$name must be flagged")
        val good = listOf(
            "caerbannog_list_profiles", "caerbannog_check_connection", "caerbannog_list_streams", "caerbannog_get_stream_details", "caerbannog_list_queues", "caerbannog_list_exchanges",
            "caerbannog_list_bindings", "caerbannog_browse_stream", "caerbannog_publish_test_message", "caerbannog_list_mqtt_clients", "caerbannog_publish_mqtt",
            "caerbannog_analyze_3x_definitions", "caerbannog_list_shovels", "caerbannog_get_access_summary", "caerbannog_check_access", "caerbannog_list_clients",
        )
        assertEquals(emptyList<String>(), ReadOnlyToolNames.all(good))
    }
}
