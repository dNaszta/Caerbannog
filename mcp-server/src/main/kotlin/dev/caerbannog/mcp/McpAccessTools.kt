package dev.caerbannog.mcp

import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.connections.ConnectionProfile
import kotlinx.serialization.json.JsonObject

/**
 * M10-08 contract (test developer, COMPILE-ONLY STUB: the three tool names are final, the behaviour behind them is not built).
 * The three read-only Access tools (brief docs/tasks/M10-08-access-mcp-tools.md). Input parsing with fixed error texts, the JSON encoding of the typed results of
 * `AccessToolReads` (core) and the output cap `AccessToolLimits.MAX_OUTPUT_CHARS` live here; no rule and no redaction of its own. A provider that throws is answered with
 * `AccessToolTexts.CONNECT_FAILED` (never the exception text; `CancellationException` is rethrown).
 */
internal class McpAccessTools(
    private val profiles: () -> List<ConnectionProfile>,
    private val accessGatewayProvider: ((ConnectionProfile) -> AccessGateway)?,
) {
    val tools: List<McpTool> = emptyList()

    suspend fun summary(args: JsonObject): McpCallToolResult = TODO("M10-08 part A")

    suspend fun check(args: JsonObject): McpCallToolResult = TODO("M10-08 part A")

    suspend fun clients(args: JsonObject): McpCallToolResult = TODO("M10-08 part B")

    companion object {
        const val SUMMARY = "caerbannog_get_access_summary"
        const val CHECK = "caerbannog_check_access"
        const val CLIENTS = "caerbannog_list_clients"
    }
}
