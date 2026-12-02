package dev.caerbannog.mcp

import dev.caerbannog.core.access.AccessAnswer
import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.AccessSummary
import dev.caerbannog.core.access.AccessToolLimits
import dev.caerbannog.core.access.AccessToolReads
import dev.caerbannog.core.access.AccessToolResult
import dev.caerbannog.core.access.AccessToolTexts
import dev.caerbannog.core.access.CheckOutcome
import dev.caerbannog.core.access.CheckRequest
import dev.caerbannog.core.access.CheckResult
import dev.caerbannog.core.access.ClientConnection
import dev.caerbannog.core.access.ClientsByUser
import dev.caerbannog.core.access.ClientsContent
import dev.caerbannog.core.access.ClientsQueue
import dev.caerbannog.core.access.ClientsRequest
import dev.caerbannog.core.access.ClientsStream
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.DisplayPattern
import dev.caerbannog.core.access.Hit
import dev.caerbannog.core.access.OAuthPluginReading
import dev.caerbannog.core.access.PatternCell
import dev.caerbannog.core.access.PatternKind
import dev.caerbannog.core.access.PatternReading
import dev.caerbannog.core.access.PermissionsPart
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.StreamClientsView
import dev.caerbannog.core.access.ToolPermissionsUnavailable
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant

/**
 * The three read-only Access tools (M10-08; brief docs/tasks/M10-08-access-mcp-tools.md). Input parsing with fixed error texts, the JSON encoding of the typed results of
 * `AccessToolReads` (core) and the output cap live here. No rule, no tag decision and no redaction of its own: those are core's, so the screen and the tools cannot drift.
 * Nothing here writes, closes a connection, reads a queue message or touches a Shovel. A provider that throws is answered with [AccessToolTexts.CONNECT_FAILED]
 * (never the exception text, which may carry broker text); `CancellationException` is rethrown.
 */
internal class McpAccessTools(
    private val profiles: () -> List<ConnectionProfile>,
    private val accessGatewayProvider: ((ConnectionProfile) -> AccessGateway)?,
) {
    val tools: List<McpTool> = listOf(
        McpTool(
            name = SUMMARY,
            description = "Read what RabbitMQ resolved for the connection user of a profile: user, tags, virtual hosts and sign-in method, and with includePermissions the permission patterns (administrator only). " +
                "Read only; no token, claim, password or address is ever returned.",
            inputSchema = schema(required = listOf("profile")) {
                putJsonObject("profile") { put("type", "string"); put("description", "A saved connection profile") }
                putJsonObject("includePermissions") { put("type", "boolean"); put("description", "Also read the permission patterns (default false; needs the administrator tag)") }
                putJsonObject("user") { put("type", "string"); put("description", "With includePermissions: the user to read (default the connection user; another user needs the administrator tag)") }
            },
        ),
        McpTool(
            name = CHECK,
            description = "Predict whether a user's permission patterns allow publish, read or configure on a name. A prediction from the patterns, the broker decides. " +
                "Read only: it reads the permissions and sends nothing else, no message is published or read.",
            inputSchema = schema(required = listOf("profile", "action")) {
                putJsonObject("profile") { put("type", "string"); put("description", "A saved connection profile") }
                putJsonObject("action") {
                    put("type", "string")
                    putJsonArray("enum") { ACTIONS.forEach { add(JsonPrimitive(it)) } }
                    put("description", "publish (to an exchange), read (from a queue) or configure")
                }
                putJsonObject("vhost") { put("type", "string"); put("description", "Virtual host (default the profile's)") }
                putJsonObject("name") { put("type", "string"); put("description", "Exchange for publish, queue for read, exchange or queue for configure; empty only for publish (the default exchange)") }
                putJsonObject("routingKey") { put("type", "string"); put("description", "Routing key (default empty)") }
                putJsonObject("user") { put("type", "string"); put("description", "User to check (default the connection user; another user needs the administrator tag)") }
            },
        ),
        McpTool(
            name = CLIENTS,
            description = "List the clients of a profile, read only: connections grouped by user (with MQTT clients), or the consumers and publishers of one queue, or of one stream. " +
                "Bounded: limit defaults to ${AccessToolLimits.DEFAULT_LIMIT}, at most ${AccessToolLimits.MAX_LIMIT}. No connection is closed, no message is read.",
            inputSchema = schema(required = listOf("profile")) {
                putJsonObject("profile") { put("type", "string"); put("description", "A saved connection profile") }
                putJsonObject("user") { put("type", "string"); put("description", "Only this user (case-insensitive substring)") }
                putJsonObject("queue") { put("type", "string"); put("description", "One queue (not together with stream)") }
                putJsonObject("stream") { put("type", "string"); put("description", "One stream, a super stream partition is a stream (not together with queue)") }
                putJsonObject("vhost") { put("type", "string"); put("description", "Virtual host for queue or stream (default the profile's)") }
                putJsonObject("limit") {
                    put("type", "integer")
                    put("description", "Rows per list (default ${AccessToolLimits.DEFAULT_LIMIT}, at most ${AccessToolLimits.MAX_LIMIT}; a value outside is clamped)")
                }
            },
        ),
    )

    suspend fun summary(args: JsonObject): McpCallToolResult = execute(args) { profile, _ ->
        val user = args.text("user")
        val includePermissions = args.bool("includePermissions") ?: false
        AccessToolReads.validateSummary(user)?.let { return@execute Prepared.Rejected(it) }
        Prepared.Ready { reads -> render(profile, reads.summary(user, includePermissions), ::summaryJson) }
    }

    suspend fun check(args: JsonObject): McpCallToolResult = execute(args) { profile, defaultVhost ->
        val request = CheckRequest(
            action = args.text("action"),
            vhost = args.text("vhost")?.takeIf { it.isNotEmpty() } ?: defaultVhost,
            name = args.text("name"),
            routingKey = args.text("routingKey"),
            user = args.text("user"),
        )
        AccessToolReads.validateCheck(request)?.let { return@execute Prepared.Rejected(it) }
        Prepared.Ready { reads -> render(profile, reads.check(request), ::checkJson) }
    }

    suspend fun clients(args: JsonObject): McpCallToolResult = execute(args) { profile, defaultVhost ->
        val request = ClientsRequest(
            user = args.text("user"),
            queue = args.text("queue"),
            stream = args.text("stream"),
            vhost = args.text("vhost")?.takeIf { it.isNotEmpty() } ?: defaultVhost,
            limit = args.int("limit"),
        )
        AccessToolReads.validateClients(request)?.let { return@execute Prepared.Rejected(it) }
        Prepared.Ready { reads -> render(profile, reads.clients(request), ::clientsJson) }
    }

    // ---- one flow for the three tools ---------------------------------------------------------------------------------------------------------------------

    private sealed interface Prepared {
        /** Bad input: answered before any connection is opened. */
        data class Rejected(val text: String) : Prepared

        data class Ready(val read: suspend (AccessToolReads) -> Output) : Prepared
    }

    /** What a read produced: a JSON object plus the lists the output cap may shorten, or a failure text. */
    private sealed interface Output {
        data class Json(val body: JsonObject, val trim: List<Trim>) : Output

        data class Failure(val text: String) : Output
    }

    /** A list the cap may shorten from its end, and the counter that then grows by the dropped entries. Paths are keys from the root object. */
    private class Trim(val list: List<String>, val omitted: List<String>)

    private suspend fun execute(args: JsonObject, prepare: (ConnectionProfile, String) -> Prepared): McpCallToolResult {
        val provider = accessGatewayProvider ?: return error(AccessToolTexts.NOT_AVAILABLE_ON_SERVER)
        val name = args.text("profile") ?: return error("Missing required field 'profile'")
        val profile = profiles().firstOrNull { it.name == name } ?: return error(AccessToolTexts.profileNotFound(name))
        val ready = when (val prepared = prepare(profile, profile.virtualHost)) {
            is Prepared.Rejected -> return error(prepared.text)
            is Prepared.Ready -> prepared
        }
        val gateway = try {
            provider(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The connect error may carry broker text: the agent gets the fixed text.
            return error(AccessToolTexts.CONNECT_FAILED)
        }
        val output = try {
            ready.read(AccessToolReads(gateway))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return error(AccessToolTexts.UNREADABLE)
        }
        return when (output) {
            is Output.Failure -> error(output.text)
            is Output.Json -> capped(output)
        }
    }

    /** The shared states are the same words in all three tools; only [AccessToolResult.Ok] is the tool's own shape. */
    private fun <T> render(profile: ConnectionProfile, result: AccessToolResult<T>, encode: (T) -> Pair<JsonObject, List<Trim>>): Output = when (result) {
        is AccessToolResult.Ok -> encode(result.value).let { (body, trim) -> Output.Json(withProfile(profile, body), trim) }
        is AccessToolResult.BadInput -> Output.Failure(result.text)
        AccessToolResult.NotOffered -> state(profile) { put("available", false); put("reason", AccessToolTexts.NOT_OFFERED) }
        AccessToolResult.NoManagementTag -> state(profile) { put("readable", false); put("reason", SecretGuard.REASON_NO_MANAGEMENT_TAG) }
        AccessToolResult.Refused -> state(profile) { put("readable", false); put("reason", SecretGuard.REASON_REFUSED) }
        AccessToolResult.Unreadable -> Output.Failure(AccessToolTexts.UNREADABLE)
    }

    private fun state(profile: ConnectionProfile, fields: JsonObjectBuilder.() -> Unit): Output = Output.Json(withProfile(profile, buildJsonObject(fields)), emptyList())

    // ---- summary ------------------------------------------------------------------------------------------------------------------------------------------

    private fun summaryJson(s: AccessSummary): Pair<JsonObject, List<Trim>> {
        val body = buildJsonObject {
            putJsonObject("user") {
                put("name", s.user)
                put("tags", strings(s.tags))
                put("tokenUser", s.tokenUser)
            }
            put("virtualHosts", strings(s.virtualHosts))
            put("omittedVirtualHosts", s.omittedVirtualHosts)
            putJsonObject("signIn") {
                put("tokenUser", s.signIn.tokenUser)
                put(
                    "oauth2PluginLoaded",
                    when (s.signIn.oauth2Plugin) {
                        OAuthPluginReading.Loaded -> JsonPrimitive(true)
                        OAuthPluginReading.NotLoaded -> JsonPrimitive(false)
                        OAuthPluginReading.Unknown -> JsonPrimitive("unknown")
                    },
                )
                put("note", s.signIn.note)
                put("statement", s.signIn.statement)
            }
            put("note", s.honesty)
            s.permissions?.let { put("permissions", permissionsJson(it)) }
            put("hiddenValues", s.hidden)
        }
        return body to listOf(
            Trim(listOf("permissions", "topicRows"), listOf("permissions", "omittedRows")),
            Trim(listOf("permissions", "rows"), listOf("permissions", "omittedRows")),
            Trim(listOf("virtualHosts"), listOf("omittedVirtualHosts")),
        )
    }

    private fun permissionsJson(part: PermissionsPart): JsonObject = when (part) {
        is PermissionsPart.NotReadable -> buildJsonObject { put("readable", false); put("reason", part.reason) }
        is PermissionsPart.Readable -> buildJsonObject {
            put("readable", true)
            put("source", "broker")
            put("user", part.user)
            put(
                "rows",
                buildJsonArray {
                    part.rows.forEach { row ->
                        add(buildJsonObject { put("vhost", row.vhost); put("configure", pattern(row.configure)); put("write", pattern(row.write)); put("read", pattern(row.read)) })
                    }
                },
            )
            put(
                "topicRows",
                buildJsonArray {
                    part.topicRows.forEach { row ->
                        add(buildJsonObject { put("vhost", row.vhost); put("exchange", row.exchange); put("write", pattern(row.write)); put("read", pattern(row.read)) })
                    }
                },
            )
            put("omittedRows", part.omittedRows)
        }
    }

    /** The empty pattern is shown by the flag, never by words; a pattern the guard replaced reads `hidden`. */
    private fun pattern(cell: PatternCell): JsonObject = buildJsonObject {
        put("text", if (cell.hidden) SecretGuard.HIDDEN else cell.text)
        put("noPermission", cell.reading is PatternReading.NoPermission)
    }

    // ---- check --------------------------------------------------------------------------------------------------------------------------------------------

    private fun checkJson(r: CheckResult): Pair<JsonObject, List<Trim>> {
        val body = buildJsonObject {
            val answer = (r.outcome as? CheckOutcome.Answered)?.answer
            put(
                "result",
                when (answer) {
                    is AccessAnswer.WouldMatch -> "would_match"
                    is AccessAnswer.NoMatch -> "no_match"
                    is AccessAnswer.UnreadablePattern -> "unreadable_pattern"
                    is AccessAnswer.PermissionsNotReadable, null -> "permissions_not_readable"
                },
            )
            put("prediction", true)
            put("note", AccessToolTexts.CHECK_NOTE)
            put("user", r.user)
            put("vhost", r.vhost)
            put("action", r.action)
            put("hits", buildJsonArray { if (answer is AccessAnswer.WouldMatch) answer.hits.forEach { add(hit(it)) } })
            if (answer is AccessAnswer.NoMatch) {
                put("deciding", hit(answer.deciding))
                if (answer.noRowForVhost) put("noRowForVhost", true)
            }
            if (answer is AccessAnswer.UnreadablePattern) put("unreadableKind", kind(answer.kind))
            (r.outcome as? CheckOutcome.NotReadable)?.let {
                put("reason", it.reason.code())
                put("reasonText", it.reason.text())
            }
            put("hiddenValues", 0)
        }
        return body to emptyList()
    }

    private fun hit(h: Hit): JsonObject = buildJsonObject {
        put("kind", kind(h.kind))
        put("pattern", display(h.pattern))
        h.exchange?.let { put("exchange", it) }
        put("checked", h.checked)
    }

    private fun display(p: DisplayPattern): JsonObject = buildJsonObject { put("text", p.text); put("noPermission", p.noPermission) }

    private fun kind(k: PatternKind): String = when (k) {
        PatternKind.Configure -> "configure"
        PatternKind.Write -> "write"
        PatternKind.Read -> "read"
        PatternKind.TopicWrite -> "topic_write"
        PatternKind.TopicRead -> "topic_read"
    }

    private fun ToolPermissionsUnavailable.code(): String = when (this) {
        ToolPermissionsUnavailable.Locked -> "locked"
        ToolPermissionsUnavailable.TokenUser -> "token_user"
        ToolPermissionsUnavailable.NoSuchUser -> "no_such_user"
    }

    private fun ToolPermissionsUnavailable.text(): String = when (this) {
        ToolPermissionsUnavailable.Locked -> AccessToolTexts.ONLY_ADMINISTRATOR
        ToolPermissionsUnavailable.TokenUser -> AccessToolTexts.TOKEN_USER_PERMISSIONS
        ToolPermissionsUnavailable.NoSuchUser -> AccessToolTexts.NO_SUCH_USER
    }

    // ---- clients ------------------------------------------------------------------------------------------------------------------------------------------

    private fun clientsJson(content: ClientsContent): Pair<JsonObject, List<Trim>> {
        val (body, trim) = when (content) {
            is ClientsByUser -> byUserJson(content)
            is ClientsQueue -> queueJson(content)
            is ClientsStream -> streamJson(content)
        }
        return JsonObject(body + ("hiddenValues" to JsonPrimitive(content.hidden))) to trim
    }

    private fun JsonObjectBuilder.common(c: ClientsContent) {
        put("limit", c.limit)
        put("visibility", if (c.ownConnectionsOnly) AccessToolTexts.OWN_CONNECTIONS else AccessToolTexts.ALL_CONNECTIONS)
        if (c.ownConnectionsOnly) put("visibilityNote", StreamClientsTexts.OWN_CONNECTIONS_NOTICE)
    }

    private fun byUserJson(c: ClientsByUser): Pair<JsonObject, List<Trim>> {
        val body = buildJsonObject {
            common(c)
            put("totalConnections", c.totalConnections)
            put("readConnections", c.readConnections)
            put("readCut", c.readCut)
            c.readNote?.let { put("readNote", it) }
            put(
                "groups",
                buildJsonArray {
                    c.groups.forEach { g ->
                        add(
                            buildJsonObject {
                                put("user", g.user)
                                put("connections", g.connections)
                                put("channels", g.channels)
                                putJsonObject("protocols") { g.protocols.forEach { (protocol, count) -> put(protocol, count) } }
                                g.consumers?.let { put("consumers", it) }
                            },
                        )
                    }
                },
            )
            put("omittedGroups", c.omittedGroups)
            put("rows", buildJsonArray { c.rows.forEach { add(connectionJson(it)) } })
            put("omittedRows", c.omittedRows)
            put(
                "mqtt",
                buildJsonArray {
                    c.mqtt.forEach { m ->
                        add(buildJsonObject { put("user", m.user); put("label", m.label); put("peer", m.peer); put("protocol", m.protocol); put("tls", m.tls) })
                    }
                },
            )
            put("omittedMqtt", c.omittedMqtt)
            put("consumersCut", c.consumersCut)
            c.sharedNameWarning?.let { put("sharedNameWarning", it) }
        }
        return body to listOf(
            Trim(listOf("rows"), listOf("omittedRows")),
            Trim(listOf("mqtt"), listOf("omittedMqtt")),
            Trim(listOf("groups"), listOf("omittedGroups")),
        )
    }

    // Allow-listed fields only: the record is never passed on as it came.
    private fun connectionJson(c: ClientConnection): JsonObject = buildJsonObject {
        put("user", c.user)
        put("name", c.name)
        put("vhost", c.vhost)
        c.peer?.let { put("peer", it) }
        c.protocol?.let { put("protocol", it) }
        put("tls", c.tls)
        c.state?.let { put("state", it) }
        put("channels", c.channels)
        c.connectedAtMillis?.let { put("connectedAt", Instant.ofEpochSecond(Math.floorDiv(it, 1000L)).toString()) }
        c.product?.let { put("product", it) }
        c.version?.let { put("version", it) }
        c.platform?.let { put("platform", it) }
        c.connectionName?.let { put("connectionName", it) }
        c.clientId?.let { put("clientId", it) }
    }

    private fun queueJson(c: ClientsQueue): Pair<JsonObject, List<Trim>> {
        val body = buildJsonObject {
            common(c)
            put("found", c.found)
            if (c.found) {
                put(
                    "consumers",
                    buildJsonArray {
                        c.consumers.forEach { q ->
                            add(
                                buildJsonObject {
                                    put("consumerTag", q.consumerTag)
                                    put("channel", q.channel)
                                    put("connection", q.connection)
                                    put("user", q.user)
                                    put("active", q.active)
                                    q.prefetch?.let { put("prefetch", it) }
                                },
                            )
                        }
                    },
                )
                put("omittedConsumers", c.omittedConsumers)
                put("consumersCut", c.consumersCut)
                put("publishers", buildJsonArray { c.publishers.forEach { p -> add(buildJsonObject { put("exchange", p.exchange); put("user", p.user) }) } })
                put("omittedPublishers", 0)
                put("publishersAvailable", c.publishersAvailable)
                c.publishersNote?.let { put("publishersNote", it) }
            }
        }
        return body to listOf(Trim(listOf("consumers"), listOf("omittedConsumers")), Trim(listOf("publishers"), listOf("omittedPublishers")))
    }

    private fun streamJson(c: ClientsStream): Pair<JsonObject, List<Trim>> {
        val body = buildJsonObject {
            common(c)
            when (val view = c.view) {
                is StreamClientsView.Rows -> {
                    put(
                        "publishers",
                        buildJsonArray {
                            view.publishers.forEach { p ->
                                add(
                                    buildJsonObject {
                                        put("reference", p.reference)
                                        put("connection", p.connection)
                                        put("user", if (p.userMissing) JsonNull else JsonPrimitive(p.user))
                                        put("published", p.published)
                                        put("settling", p.settling)
                                        put("userMissing", p.userMissing)
                                    },
                                )
                            }
                        },
                    )
                    put("omittedPublishers", c.omittedPublishers)
                    put(
                        "consumers",
                        buildJsonArray {
                            view.consumers.forEach { s ->
                                add(
                                    buildJsonObject {
                                        put("name", s.name)
                                        put("connection", s.connection)
                                        put("user", if (s.userMissing) JsonNull else JsonPrimitive(s.user))
                                        put("offset", s.offset)
                                        put("settling", s.settling)
                                        put("userMissing", s.userMissing)
                                    },
                                )
                            }
                        },
                    )
                    put("omittedConsumers", c.omittedConsumers)
                }
                is StreamClientsView.PluginMissing -> { put("streamClientsAvailable", false); put("reason", view.text) }
                is StreamClientsView.Gone -> { put("found", false); put("note", view.text) }
                StreamClientsView.Loading -> Unit
            }
        }
        return body to listOf(Trim(listOf("publishers"), listOf("omittedPublishers")), Trim(listOf("consumers"), listOf("omittedConsumers")))
    }

    // ---- common fields and the output cap -----------------------------------------------------------------------------------------------------------------

    /** `profile`, `encrypted` (and the note on a plain profile) first, then the tool's own fields, then `hiddenValues` (0 without one) and its sentence when above 0. */
    private fun withProfile(profile: ConnectionProfile, body: JsonObject): JsonObject = buildJsonObject {
        put("profile", profile.name)
        put("encrypted", profile.tls)
        if (!profile.tls) put("encryptionNote", ConnectionNotes.NOT_ENCRYPTED)
        body.forEach { (key, value) -> if (key != "hiddenValues") put(key, value) }
        val hidden = (body["hiddenValues"] as? JsonPrimitive)?.intOrNull ?: 0
        put("hiddenValues", hidden)
        if (hidden > 0) put("hiddenNote", ClientsTexts.hidden(hidden))
    }

    /** Whole text at most [AccessToolLimits.MAX_OUTPUT_CHARS]: entries are dropped from the end of a list and its omitted counter grows by exactly those. */
    private fun capped(output: Output.Json): McpCallToolResult {
        var body = output.body
        fun fits(candidate: JsonObject): Boolean = Json.encodeToString(JsonObject.serializer(), candidate).length <= AccessToolLimits.MAX_OUTPUT_CHARS
        if (!fits(body)) {
            for (trim in output.trim) {
                val list = at(body, trim.list) as? JsonArray ?: continue
                if (list.isEmpty()) continue
                // The largest number of entries that still fits (the size only grows with the count), found by halving.
                var low = 0
                var high = list.size
                while (low < high) {
                    val mid = (low + high + 1) / 2
                    if (fits(shortened(body, trim, list, mid))) low = mid else high = mid - 1
                }
                body = shortened(body, trim, list, low)
                if (fits(body)) break
            }
            if (!fits(body)) return error(OUTPUT_TOO_LARGE)
        }
        return McpCallToolResult(listOf(McpContent(text = Json.encodeToString(JsonObject.serializer(), body))))
    }

    private fun shortened(root: JsonObject, trim: Trim, list: JsonArray, keep: Int): JsonObject {
        val omitted = ((at(root, trim.omitted) as? JsonPrimitive)?.intOrNull ?: 0) + (list.size - keep)
        return set(set(root, trim.list, JsonArray(list.take(keep))), trim.omitted, JsonPrimitive(omitted))
    }

    private fun at(root: JsonObject, path: List<String>): JsonElement? = path.fold(root as JsonElement?) { node, key -> (node as? JsonObject)?.get(key) }

    private fun set(root: JsonObject, path: List<String>, value: JsonElement): JsonObject {
        val key = path.first()
        if (path.size == 1) return JsonObject(root + (key to value))
        val child = root[key] as? JsonObject ?: return root
        return JsonObject(root + (key to set(child, path.drop(1), value)))
    }

    private fun strings(values: List<String>): JsonArray = JsonArray(values.map { JsonPrimitive(it) })

    private fun error(text: String) = McpCallToolResult(listOf(McpContent(text = text)), isError = true)

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val SUMMARY = "caerbannog_get_access_summary"
        const val CHECK = "caerbannog_check_access"
        const val CLIENTS = "caerbannog_list_clients"

        private val ACTIONS = listOf("publish", "read", "configure")
        private const val OUTPUT_TOO_LARGE = "The result is too large to return. Narrow it with the user filter or a smaller limit."

        private fun schema(required: List<String>, properties: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties", properties)
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        }
    }
}
