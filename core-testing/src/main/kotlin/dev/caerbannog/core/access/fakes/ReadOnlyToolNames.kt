package dev.caerbannog.core.access.fakes

/**
 * M10-08: the ONE name denylist of the MCP tool list, shared by the unit test over the real tool list (`mcp-server`) and by the Gherkin steps (`acceptance-tests`, features `14` and `25`).
 * A tool name is split into its words (`caerbannog_close_connection` is `caerbannog`, `close`, `connection`); a word on a list, or a phrase on a list, is a violation. The one name that
 * may say "shovel" is [LIST_SHOVELS] (the read-only status tool of M8-10). New product capabilities that change something need an MCP decision, so a new word here is cheap and a missing one is not.
 */
object ReadOnlyToolNames {
    const val LIST_SHOVELS: String = "caerbannog_list_shovels"

    /** Words that change access: users, tags, permissions, topic permissions, virtual hosts. */
    val ACCESS_CHANGE_WORDS: Set<String> = setOf("create", "edit", "update", "delete", "remove", "add", "set", "grant", "revoke", "rename", "change")
    val ACCESS_CHANGE_PHRASES: List<String> = listOf("create_user", "set_permission", "set_tag", "set_topic", "add_user", "delete_user", "create_vhost", "delete_vhost")

    /** Words that close or kill a connection. */
    val CONNECTION_CLOSE_WORDS: Set<String> = setOf("close", "kill", "terminate", "disconnect")
    val CONNECTION_CLOSE_PHRASES: List<String> = listOf("close_connection", "delete_connection", "force_close")

    /** Words that get, consume, acknowledge, reject, purge or delete queue messages. */
    val MESSAGE_WORDS: Set<String> = setOf("ack", "nack", "reject", "consume", "purge", "dequeue")
    val MESSAGE_PHRASES: List<String> = listOf("get_message", "read_queue", "purge_queue", "get_messages", "peek_queue")

    /** Anything about a Shovel except the one status tool. */
    val SHOVEL_WORDS: Set<String> = setOf("shovel", "shovels")

    private fun words(name: String): List<String> = name.lowercase().split('_', '-')

    private fun violations(names: List<String>, wordList: Set<String>, phrases: List<String>): List<String> = names.filter { name ->
        val lower = name.lowercase()
        words(name).any { it in wordList } || phrases.any { lower.contains(it) }
    }

    /** Names that look like a tool that creates, edits or deletes a user, tag, permission, topic permission or virtual host. */
    fun accessChanging(names: List<String>): List<String> = violations(names, ACCESS_CHANGE_WORDS, ACCESS_CHANGE_PHRASES)

    fun connectionClosing(names: List<String>): List<String> = violations(names, CONNECTION_CLOSE_WORDS, CONNECTION_CLOSE_PHRASES)

    fun queueMessageTouching(names: List<String>): List<String> = violations(names, MESSAGE_WORDS, MESSAGE_PHRASES)

    fun shovelTouching(names: List<String>): List<String> = names.filter { it != LIST_SHOVELS && words(it).any { w -> w in SHOVEL_WORDS } }

    /** Every violation of every group, each name once; empty means the tool list is read-only by name. */
    fun all(names: List<String>): List<String> =
        (accessChanging(names) + connectionClosing(names) + queueMessageTouching(names) + shovelTouching(names)).distinct()
}
