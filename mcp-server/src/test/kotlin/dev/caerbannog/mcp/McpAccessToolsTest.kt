package dev.caerbannog.mcp

import dev.caerbannog.core.access.AccessLimits
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessToolLimits
import dev.caerbannog.core.access.AccessToolTexts
import dev.caerbannog.core.access.ClientsLimits
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * M10-08 step 2 (test developer): the three read-only Access tools as an agent meets them, through `McpServer.handleRequest` (brief "Tool contracts", "Shared states", "Acceptance").
 * The shaping decisions are pinned in core (`AccessToolReads*Test`); this file pins the SERVER side: schemas, input errors and their order (before any connection), the JSON shapes, the fixed texts,
 * the output cap, that no secret reaches any output, and that nothing but reads is asked. Red until built: the stub lists no tool and every call throws NotImplementedError.
 */
class McpAccessToolsTest {
    private val S = AccessToolsWorld.SUMMARY
    private val C = AccessToolsWorld.CHECK
    private val L = AccessToolsWorld.CLIENTS

    // ================================================================ list and schemas

    @Test
    fun `the three tools are listed, each with a description and an object schema that requires the profile`() {
        val tools = AccessToolsWorld().toolList().associateBy { it.str("name") }
        for (name in listOf(S, C, L)) {
            val tool = assertNotNull(tools[name], "tool $name is not listed: ${tools.keys}")
            assertTrue(tool.str("description").orEmpty().isNotBlank())
            val schema = tool.obj("inputSchema")
            assertEquals("object", schema.str("type"))
            assertTrue(schema.arr("required").any { it.toString().trim('"') == "profile" }, "profile is required for $name")
            assertEquals("string", schema.obj("properties").obj("profile").str("type"))
        }
    }

    @Test
    fun `summary schema has includePermissions as boolean and user as string`() {
        val props = AccessToolsWorld().tool(S).obj("inputSchema").obj("properties")
        assertEquals("boolean", props.obj("includePermissions").str("type"))
        assertEquals("string", props.obj("user").str("type"))
    }

    @Test
    fun `check schema requires the action and offers exactly publish, read and configure`() {
        val schema = AccessToolsWorld().tool(C).obj("inputSchema")
        val required = schema.arr("required").map { it.toString().trim('"') }
        assertTrue("profile" in required && "action" in required, "required: $required")
        val enum = schema.obj("properties").obj("action").arr("enum").map { it.toString().trim('"') }
        assertEquals(listOf("publish", "read", "configure"), enum)
        for (key in listOf("vhost", "name", "routingKey", "user")) assertEquals("string", schema.obj("properties").obj(key).str("type"), key)
    }

    @Test
    fun `clients schema has limit as integer and the string filters, and mentions the default and the maximum`() {
        val tool = AccessToolsWorld().tool(L)
        val props = tool.obj("inputSchema").obj("properties")
        assertEquals("integer", props.obj("limit").str("type"))
        for (key in listOf("user", "queue", "stream", "vhost")) assertEquals("string", props.obj(key).str("type"), key)
        val words = props.obj("limit").str("description").orEmpty() + tool.str("description").orEmpty()
        assertTrue(words.contains("${AccessToolLimits.DEFAULT_LIMIT}") && words.contains("${AccessToolLimits.MAX_LIMIT}"), "the schema says the default and the maximum: $words")
    }

    @Test
    fun `the tools say they are read only in their description, and no schema field can change anything`() {
        val tools = AccessToolsWorld().toolList().filter { it.str("name") in listOf(S, C, L) }
        assertEquals(3, tools.size)
        for (t in tools) {
            assertTrue(t.str("description").orEmpty().contains("read", ignoreCase = true), "${t.str("name")}: ${t.str("description")}")
            val keys = t.obj("inputSchema").obj("properties").keys
            assertTrue(keys.none { it.lowercase() in setOf("password", "token", "secret", "uri", "url", "host", "port", "force", "confirm", "close", "delete") }, "fields of ${t.str("name")}: $keys")
        }
    }

    // ================================================================ input errors, before any connection

    @Test
    fun `without the provider the three tools say they are not available`() {
        val world = AccessToolsWorld(withProvider = false)
        for ((tool, args) in listOf(S to """{"profile":"prod-eu"}""", C to """{"profile":"prod-eu","action":"publish"}""", L to """{"profile":"prod-eu"}""")) {
            val r = world.call(tool, args)
            assertTrue(r.isError, tool)
            assertTrue(r.text.contains("not available"), "$tool: ${r.text}")
        }
    }

    @Test
    fun `a missing or unknown profile is an error and no connection is opened`() {
        val world = AccessToolsWorld()
        for ((tool, base) in listOf(S to "", C to ""","action":"publish"""", L to "")) {
            val missing = world.call(tool, "{${base.removePrefix(",")}}")
            assertTrue(missing.isError, "$tool without a profile")
            val unknown = world.call(tool, """{"profile":"nope"$base}""")
            assertTrue(unknown.isError, tool)
            assertEquals("Profile 'nope' not found", unknown.text)
        }
        assertEquals(emptyList(), world.providerCalls)
    }

    @Test
    fun `an unknown profile name is echoed with the 200 character bound`() {
        val long = "p".repeat(5_000)
        val r = AccessToolsWorld().call(S, """{"profile":"$long"}""")
        assertTrue(r.isError)
        assertEquals(AccessToolTexts.profileNotFound(long), r.text)
        assertTrue(r.text.length < 300, "${r.text.length} characters")
    }

    @Test
    fun `a secret-shaped unknown profile name is not echoed by any of the three tools (M10-08c)`() {
        val jwt = HostileValues.JWT
        val bases = listOf(S to "", C to ""","action":"publish"""", L to "")
        for ((tool, base) in bases) {
            val r = AccessToolsWorld().call(tool, """{"profile":"${jwt.value}"$base}""")
            assertTrue(r.isError, tool)
            assertEquals("Profile 'hidden' not found", r.text, tool)
            assertFalse(r.text.contains(jwt.fragment), "$tool echoed the JWT: ${r.text}")
        }
    }

    @Test
    fun `a secret that sits across character 200 of an unknown profile name is caught because the name is redacted before it is cut (M10-08c)`() {
        val jwt = HostileValues.JWT
        val name = "x".repeat(195) + jwt.value // the JWT starts at 195, the cut at 200 would keep only "eyJhb"
        for ((tool, base) in listOf(S to "", C to ""","action":"publish"""", L to "")) {
            val r = AccessToolsWorld().call(tool, """{"profile":"$name"$base}""")
            assertTrue(r.isError, tool)
            assertEquals("Profile 'hidden' not found", r.text, tool)
            assertFalse(r.text.contains("eyJ"), "$tool echoed a piece of the JWT: ${r.text}")
        }
    }

    @Test
    fun `an echoed check field longer than 255 characters is rejected as bad input, so the output cap can never be reached by input (M10-08c)`() {
        // Finding for the brief item 2: Hit.checked echoes name/routingKey, but validateCheck rejects every echoed field above AccessLimits.MAX_NAME (255) before any connection.
        // The too-large branch in McpAccessTools.capped was therefore unreachable and is deleted (the trim of lists stays).
        for (field in listOf("name", "routingKey", "vhost", "user")) {
            val world = checkWorld()
            val args = """{"profile":"prod-eu","action":"publish","name":"ex.orders","$field":"${"r".repeat(150_000)}"}"""
            val r = world.call(C, args)
            assertTrue(r.isError, field)
            assertTrue(r.text.contains("'$field' is longer than 255 characters"), "$field: ${r.text.take(200)}")
            assertFalse(r.text.contains("too large"), field)
            assertTrue(r.text.length < 300, "the input is not echoed: ${r.text.length} characters")
            assertEquals(emptyList(), world.providerCalls, "no connection for $field")
        }
    }

    @Test
    fun `check rejects an unknown or missing action with the allowed ones, before any connection`() {
        for (args in listOf("""{"profile":"prod-eu","action":"purge"}""", """{"profile":"prod-eu"}""", """{"profile":"prod-eu","action":""}""", """{"profile":"prod-eu","action":7}""")) {
            val world = AccessToolsWorld()
            val r = world.call(C, args)
            assertTrue(r.isError, args)
            assertTrue(r.text.startsWith("Unknown action '"), "${r.text} for $args")
            assertTrue(r.text.endsWith("Allowed: publish, read, configure."), r.text)
            assertEquals(emptyList(), world.providerCalls, "no connection for $args")
            assertEquals(emptyList(), world.requests(), "nothing sent for $args")
        }
        val purge = AccessToolsWorld().call(C, """{"profile":"prod-eu","action":"purge"}""")
        assertEquals("Unknown action 'purge'. Allowed: publish, read, configure.", purge.text)
    }

    @Test
    fun `check rejects an over long name, routing key, vhost or user before any connection`() {
        val long = "n".repeat(AccessLimits.MAX_NAME + 1)
        for (field in listOf("name", "routingKey", "vhost", "user")) {
            val world = AccessToolsWorld()
            val r = world.call(C, """{"profile":"prod-eu","action":"publish","$field":"$long"}""")
            assertTrue(r.isError, field)
            assertEquals(emptyList(), world.providerCalls, field)
            assertFalse(r.text.contains(long), "the long input is not echoed back whole: $field")
        }
    }

    @Test
    fun `check needs a name for read and configure, and allows the default exchange for publish`() {
        for (action in listOf("read", "configure")) {
            val world = AccessToolsWorld()
            assertTrue(world.call(C, """{"profile":"prod-eu","action":"$action"}""").isError, action)
            assertEquals(emptyList(), world.providerCalls)
        }
        val world = AccessToolsWorld().apply { fake.tags = listOf("administrator"); fake.setPermissions("svc-orders", "/", ".*", ".*", ".*") }
        assertFalse(world.call(C, """{"profile":"prod-eu","action":"publish"}""").isError)
    }

    @Test
    fun `clients rejects a queue and a stream together before any connection`() {
        val world = AccessToolsWorld()
        val r = world.call(L, """{"profile":"prod-eu","queue":"orders","stream":"events"}""")
        assertTrue(r.isError)
        assertEquals("Give either 'queue' or 'stream', not both.", r.text)
        assertEquals(emptyList(), world.providerCalls)
        assertEquals(emptyList(), world.requests())
    }

    @Test
    fun `unknown input fields are ignored`() {
        val r = AccessToolsWorld().call(S, """{"profile":"prod-eu","colour":"blue","password":"x"}""")
        assertFalse(r.isError, r.text)
    }

    // ================================================================ every output: profile, encrypted, hidden

    @Test
    fun `every output says the profile and that the connection is encrypted, with no note`() {
        for ((tool, args) in listOf(S to """{"profile":"prod-eu"}""", C to """{"profile":"prod-eu","action":"publish","name":"ex"}""", L to """{"profile":"prod-eu"}""")) {
            val world = AccessToolsWorld().apply { fake.tags = listOf("administrator"); fake.setPermissions("svc-orders", "/", ".*", ".*", ".*") }
            val j = world.call(tool, args).json
            assertEquals("prod-eu", j.str("profile"), tool)
            assertEquals(true, j.bool("encrypted"), tool)
            assertFalse(j.containsKey("encryptionNote"), "$tool: no note on a TLS profile")
            assertEquals(0, j.int("hiddenValues"), tool)
            assertFalse(j.containsKey("hiddenNote"), tool)
        }
    }

    @Test
    fun `a profile without TLS is used as saved and the output says not encrypted, in every tool`() {
        for ((tool, args) in listOf(S to """{"profile":"prod-plain"}""", C to """{"profile":"prod-plain","action":"publish","name":"ex"}""", L to """{"profile":"prod-plain"}""")) {
            val world = AccessToolsWorld().apply { fake.tags = listOf("administrator"); fake.setPermissions("svc-orders", "/", ".*", ".*", ".*") }
            val j = world.call(tool, args).json
            assertEquals(false, j.bool("encrypted"), tool)
            assertEquals(ConnectionNotes.NOT_ENCRYPTED, j.str("encryptionNote"), tool)
            assertEquals(listOf(false), world.providerCalls.map { it.tls }, "$tool: the profile's own TLS setting reached the held connection, no fallback")
        }
        val tls = AccessToolsWorld().apply { call(S, """{"profile":"prod-eu"}""") }
        assertEquals(listOf(true), tls.providerCalls.map { it.tls })
    }

    @Test
    fun `hidden values are counted and the screen's sentence is added`() {
        val world = AccessToolsWorld()
        world.fake.addConnection("svc-orders", clientProperties = mapOf("connection_name" to HostileValues.JWT.value))
        world.fake.addConnection("svc-orders", clientProperties = mapOf("connection_name" to HostileValues.URI_WITH_CREDENTIALS.value))
        val j = world.call(L, """{"profile":"prod-eu"}""").json
        assertEquals(2, j.int("hiddenValues"))
        assertEquals(ClientsTexts.hidden(2), j.str("hiddenNote"))
    }

    // ================================================================ summary

    @Test
    fun `the summary names the user, the tags, the virtual hosts and the sign-in method, and says what it shows`() {
        val world = AccessToolsWorld()
        val j = world.call(S, """{"profile":"prod-eu"}""").json
        val user = j.obj("user")
        assertEquals("svc-orders", user.str("name"))
        assertEquals(listOf("monitoring"), user.arr("tags").map { it.toString().trim('"') })
        assertEquals(false, user.bool("tokenUser"))
        assertEquals(setOf("/", "/orders"), j.arr("virtualHosts").map { it.toString().trim('"') }.toSet())
        assertEquals(0, j.int("omittedVirtualHosts"))
        assertEquals(SignInTexts.HONESTY_SHOWS, j.str("note"))
        val signIn = j.obj("signIn")
        assertEquals(false, signIn.bool("tokenUser"))
        assertEquals(JsonPrimitive(false), signIn["oauth2PluginLoaded"], "monitoring may read the node list: the plugin is not loaded, as a JSON boolean")
        assertEquals(SignInTexts.PLUGIN_NOT_LOADED, signIn.str("note"))
        assertFalse(j.containsKey("permissions"), "not asked for: absent")
    }

    @Test
    fun `oauth2PluginLoaded is true, false or the string unknown`() {
        val loaded = AccessToolsWorld().apply { fake.plugins = OAuthPlugin.Loaded }.call(S, """{"profile":"prod-eu"}""").json
        assertEquals(JsonPrimitive(true), loaded.obj("signIn")["oauth2PluginLoaded"])
        val management = AccessToolsWorld().apply { fake.tags = listOf("management") }
        val unknown = management.call(S, """{"profile":"prod-eu"}""").json
        assertEquals(JsonPrimitive("unknown"), unknown.obj("signIn")["oauth2PluginLoaded"])
        assertTrue("plugins" !in management.requests(), "the tag does not allow the node list: not asked")
        assertFalse(unknown.toString().contains("backend in use", ignoreCase = true))
    }

    @Test
    fun `permissions are returned only with includePermissions and only when readable`() {
        val monitoring = AccessToolsWorld()
        val p = monitoring.call(S, """{"profile":"prod-eu","includePermissions":true}""").json.obj("permissions")
        assertEquals(false, p.bool("readable"))
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, p.str("reason"))
        assertFalse(p.containsKey("rows"))
        assertTrue(monitoring.requests().none { it.startsWith("permissions") }, "no permission call: ${monitoring.requests()}")
    }

    @Test
    fun `an administrator's permissions are returned with their source and the empty pattern by its flag`() {
        val world = AccessToolsWorld().apply {
            fake.user = "ops-admin"; fake.tags = listOf("administrator")
            fake.setPermissions("svc-orders", "/orders", "", "^ex\\..*", ".*")
            fake.setTopicPermissions("svc-orders", "/orders", "amq.topic", "^a\\..*", "")
        }
        val p = world.call(S, """{"profile":"prod-eu","includePermissions":true,"user":"svc-orders"}""").json.obj("permissions")
        assertEquals(true, p.bool("readable"))
        assertEquals("broker", p.str("source"))
        assertEquals("svc-orders", p.str("user"))
        val row = p.arr("rows").single().o()
        assertEquals("/orders", row.str("vhost"))
        assertEquals("^ex\\..*", row.obj("write").str("text"))
        assertEquals(false, row.obj("write").bool("noPermission"))
        assertEquals(true, row.obj("configure").bool("noPermission"), "the empty pattern is shown by the flag")
        val topic = p.arr("topicRows").single().o()
        assertEquals("amq.topic", topic.str("exchange"))
        assertEquals(true, topic.obj("read").bool("noPermission"))
        assertEquals(0, p.int("omittedRows"))
    }

    @Test
    fun `a token user's permissions come from the token, no permission call, and the sign-in says token`() {
        val world = AccessToolsWorld().apply { fake.internalUser = false }
        val j = world.call(S, """{"profile":"prod-eu","includePermissions":true}""").json
        assertEquals(true, j.obj("user").bool("tokenUser"))
        assertEquals(true, j.obj("signIn").bool("tokenUser"))
        assertTrue(j.toString().contains(SignInTexts.TOKEN_STATEMENT), "the token statement is in the result")
        val p = j.obj("permissions")
        assertEquals(false, p.bool("readable"))
        assertEquals(AccessToolTexts.TOKEN_USER_PERMISSIONS, p.str("reason"))
        assertTrue(world.requests().none { it.startsWith("permissions") })
    }

    @Test
    fun `an unknown user is not readable with its own words, not an error`() {
        val world = AccessToolsWorld().apply { fake.tags = listOf("administrator") }
        val r = world.call(S, """{"profile":"prod-eu","includePermissions":true,"user":"nobody"}""")
        assertFalse(r.isError)
        assertEquals(AccessToolTexts.NO_SUCH_USER, r.json.obj("permissions").str("reason"))
    }

    @Test
    fun `the summary is cut at 200 virtual hosts and 200 permission rows and says how many were left out`() {
        val world = AccessToolsWorld().apply {
            fake.user = "ops-admin"; fake.tags = listOf("administrator")
            fake.listedVhosts = (1..260).map { "/vh-$it" }
            repeat(230) { fake.setPermissions("ops-admin", "/vh-$it", ".*", ".*", ".*") }
        }
        val j = world.call(S, """{"profile":"prod-eu","includePermissions":true}""").json
        assertEquals(200, j.arr("virtualHosts").size)
        assertEquals(60, j.int("omittedVirtualHosts"))
        val p = j.obj("permissions")
        assertEquals(200, p.arr("rows").size + p.arr("topicRows").size)
        assertEquals(30, p.int("omittedRows"))
    }

    // ================================================================ the shared states, same words in all three tools

    private fun everyTool() = listOf(S to """{"profile":"prod-eu"}""", C to """{"profile":"prod-eu","action":"publish","name":"ex"}""", L to """{"profile":"prod-eu"}""", L to """{"profile":"prod-eu","queue":"orders"}""", L to """{"profile":"prod-eu","stream":"events"}""")

    @Test
    fun `a 3_x connection is not available, a normal answer, and nothing but the first call goes out`() {
        for ((tool, args) in everyTool()) {
            val world = AccessToolsWorld().apply { fake.notOffered = true }
            val r = world.call(tool, args)
            assertFalse(r.isError, "$tool $args")
            assertEquals(false, r.json.bool("available"), tool)
            assertEquals(AccessToolTexts.NOT_OFFERED, r.json.str("reason"))
            assertTrue(world.requests().size <= 1, "$tool asked ${world.requests()}")
        }
    }

    @Test
    fun `no management tag is not readable with the management tag reason`() {
        for ((tool, args) in everyTool()) {
            for (configure in listOf<(AccessToolsWorld) -> Unit>({ it.fake.hasManagementTag = false }, { it.fake.tags = listOf("policymaker") })) {
                val world = AccessToolsWorld().also(configure)
                val r = world.call(tool, args)
                assertFalse(r.isError, "$tool $args")
                assertEquals(false, r.json.bool("readable"), tool)
                assertEquals(SecretGuard.REASON_NO_MANAGEMENT_TAG, r.json.str("reason"))
            }
        }
    }

    @Test
    fun `a refused sign-in is not readable with the refusal reason and no other credential is tried`() {
        for ((tool, args) in everyTool()) {
            val world = AccessToolsWorld().apply { fake.refusesSignIn = true }
            val r = world.call(tool, args)
            assertFalse(r.isError, "$tool")
            assertEquals(false, r.json.bool("readable"))
            assertEquals(SecretGuard.REASON_REFUSED, r.json.str("reason"))
            assertEquals(1, world.providerCalls.size, "$tool: one connection, the held one")
            assertEquals(listOf("whoami"), world.requests())
        }
    }

    @Test
    fun `an unreachable or unreadable broker is an error with one fixed text and no body, no reason`() {
        for ((tool, args) in everyTool()) {
            val body = "HTTP 500 {\"error\":\"password=hunter2 for amqps://svc:hunter2@broker.internal\"}"
            for (configure in listOf<(AccessToolsWorld) -> Unit>({ it.fake.unreachable = true }, { it.fake.whoamiFailure = AccessResult.Unexpected(body) })) {
                val r = AccessToolsWorld().also(configure).call(tool, args)
                assertTrue(r.isError, "$tool $args")
                assertEquals("The broker could not be read.", r.text)
            }
        }
    }

    @Test
    fun `a broker error text that carries the profile's password is not passed on`() {
        val world = AccessToolsWorld().apply { fake.heldSecret = HostileValues.HELD_JWT; fake.whoamiFailure = AccessResult.Unexpected("HTTP 400 ${HostileValues.HELD_JWT}") }
        val r = world.call(S, """{"profile":"prod-eu"}""")
        assertTrue(r.isError)
        assertEquals(AccessToolTexts.UNREADABLE, r.text)
        assertFalse(r.text.contains(HostileValues.HELD_JWT_PART))
    }

    @Test
    fun `a connection that cannot be opened is a fixed text, never the exception text`() {
        for ((tool, args) in everyTool()) {
            val world = AccessToolsWorld(providerFails = IllegalStateException("Failed to connect to 'prod-eu': bad credentials password=hunter2 amqps://svc:hunter2@broker.internal"))
            val r = world.call(tool, args)
            assertTrue(r.isError, tool)
            assertEquals(AccessToolTexts.CONNECT_FAILED, r.text)
            assertFalse(r.text.contains("hunter2"))
        }
    }

    // ================================================================ check

    private fun checkWorld(extra: AccessToolsWorld.() -> Unit = {}) = AccessToolsWorld().apply {
        fake.user = "ops-admin"; fake.tags = listOf("administrator")
        fake.setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", "^q\\..*")
        extra()
    }

    private val publishArgs = """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"ex.orders"}"""

    @Test
    fun `check answers would_match as a prediction with the hit, and sends only reads`() {
        val world = checkWorld()
        val j = world.call(C, publishArgs).json
        assertEquals("would_match", j.str("result"))
        assertEquals(true, j.bool("prediction"))
        assertEquals(AccessToolTexts.CHECK_NOTE, j.str("note"))
        assertEquals("svc-orders", j.str("user")); assertEquals("/orders", j.str("vhost")); assertEquals("publish", j.str("action"))
        val hit = j.arr("hits").single().o()
        assertEquals("write", hit.str("kind")?.lowercase())
        assertEquals("^ex\\..*", hit.obj("pattern").str("text"))
        assertEquals(false, hit.obj("pattern").bool("noPermission"))
        assertEquals("ex.orders", hit.str("checked"))
        assertEquals(listOf("whoami", "permissions:svc-orders"), world.requests())
    }

    @Test
    fun `check answers no_match with the deciding cell and the no row flag`() {
        val no = checkWorld().call(C, """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"other"}""").json
        assertEquals("no_match", no.str("result")); assertEquals(true, no.bool("prediction"))
        assertEquals("other", no.obj("deciding").str("checked"))
        val row = checkWorld().call(C, """{"profile":"prod-eu","action":"read","user":"svc-orders","vhost":"/missing","name":"q"}""").json
        assertEquals("no_match", row.str("result"))
        assertEquals(true, row.bool("noRowForVhost"))
    }

    @Test
    fun `check maps read and configure and defaults the vhost to the profile's and the user to the connection user`() {
        val world = AccessToolsWorld().apply { fake.user = "svc-orders"; fake.tags = listOf("administrator"); fake.setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", "^q\\..*") }
        val j = world.call(C, """{"profile":"orders-eu","action":"read","name":"q.orders"}""").json
        assertEquals("would_match", j.str("result"))
        assertEquals("/orders", j.str("vhost"), "the profile's virtual host")
        assertEquals("svc-orders", j.str("user"), "the connection user")
        assertEquals("read", j.arr("hits").single().o().str("kind")?.lowercase())
        val configure = world.call(C, """{"profile":"orders-eu","action":"configure","name":"x"}""").json
        assertEquals("configure", configure.arr("hits").single().o().str("kind")?.lowercase())
    }

    @Test
    fun `check reports an empty pattern by its flag and a real pattern spelled no permission without it`() {
        val empty = checkWorld { fake.setPermissions("svc-orders", "/orders", ".*", "", ".*") }.call(C, publishArgs).json
        assertEquals("no_match", empty.str("result"))
        assertEquals(true, empty.obj("deciding").obj("pattern").bool("noPermission"))
        val spelled = checkWorld { fake.setPermissions("svc-orders", "/orders", ".*", "no permission", ".*") }
            .call(C, """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"no permission"}""").json
        assertEquals("would_match", spelled.str("result"))
        val pattern = spelled.arr("hits").single().o().obj("pattern")
        assertEquals("no permission", pattern.str("text"))
        assertNotNull(pattern["noPermission"]).let { assertNotEquals(JsonPrimitive(true), pattern["noPermission"], "the words are a pattern, not the empty pattern") }
    }

    @Test
    fun `check says unreadable_pattern when the guard hid a pattern`() {
        val j = checkWorld { fake.setPermissions("svc-orders", "/orders", ".*", HostileValues.JWT.value, ".*") }.call(C, publishArgs).json
        assertEquals("unreadable_pattern", j.str("result"))
        assertEquals(true, j.bool("prediction"))
        assertTrue(j.str("unreadableKind").orEmpty().isNotBlank())
        assertFalse(j.toString().contains(HostileValues.JWT.fragment))
    }

    @Test
    fun `check for a token user or a user without the administrator tag says permissions_not_readable, still a prediction, and no permission call`() {
        val token = AccessToolsWorld().apply { fake.internalUser = false }
        val t = token.call(C, """{"profile":"prod-eu","action":"publish","vhost":"/orders","name":"ex.orders"}""").json
        assertEquals("permissions_not_readable", t.str("result"))
        assertEquals(true, t.bool("prediction"))
        assertEquals("token_user", t.str("reason"))
        assertEquals(AccessToolTexts.TOKEN_USER_PERMISSIONS, t.str("reasonText"))
        assertTrue(token.requests().none { it.startsWith("permissions") })
        val locked = AccessToolsWorld()
        val l = locked.call(C, """{"profile":"prod-eu","action":"publish","vhost":"/orders","name":"ex.orders"}""").json
        assertEquals("permissions_not_readable", l.str("result"))
        assertEquals("locked", l.str("reason"))
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, l.str("reasonText"))
        assertEquals(listOf("whoami"), locked.requests())
    }

    @Test
    fun `check says no_such_user for an unknown user, with its sentence, and a token administrator reads another user`() {
        val world = checkWorld()
        val j = world.call(C, """{"profile":"prod-eu","action":"publish","user":"nobody","vhost":"/orders","name":"ex"}""").json
        assertEquals("permissions_not_readable", j.str("result"))
        assertEquals("no_such_user", j.str("reason"))
        assertEquals(AccessToolTexts.NO_SUCH_USER, j.str("reasonText"))
        assertFalse(j.toString().contains("not_loaded"))
        val token = checkWorld { fake.internalUser = false }
        assertEquals("would_match", token.call(C, publishArgs).json.str("result"), "a token administrator reads ANOTHER user")
    }

    @Test
    fun `check echoes the input through the guard and matches on the real input`() {
        for (h in HostileValues.ALL) {
            val world = checkWorld { fake.setPermissions("svc-orders", "/orders", ".*", ".*", ".*") }
            val r = world.call(C, """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"${h.value}","routingKey":"${h.value}"}""")
            assertFalse(r.isError, r.text)
            assertEquals("would_match", r.json.str("result"))
            assertEquals(SecretGuard.HIDDEN, r.json.arr("hits").single().o().str("checked"))
            assertFalse(r.text.contains(h.fragment), "${h.value} leaked: ${r.text}")
        }
    }

    // ================================================================ clients by user

    @Test
    fun `2300 connections are grouped by user with exact counts, bounded to the default limit, and read as 5 pages`() {
        val world = AccessToolsWorld()
        world.fake.addConnections("svc-a", 1200); world.fake.addConnections("svc-b", 800); world.fake.addConnections("svc-c", 300)
        val j = world.call(L, """{"profile":"prod-eu"}""").json
        assertEquals(listOf("connections:1", "connections:2", "connections:3", "connections:4", "connections:5"), world.requests().filter { it.startsWith("connections:") })
        assertEquals(AccessToolLimits.DEFAULT_LIMIT, j.int("limit"))
        assertEquals(2300, j.int("totalConnections")); assertEquals(2300, j.int("readConnections")); assertEquals(false, j.bool("readCut"))
        assertEquals("all connections", j.str("visibility")); assertFalse(j.containsKey("visibilityNote"))
        val groups = j.arr("groups").map { it.o() }
        assertEquals(listOf("svc-a", "svc-b", "svc-c"), groups.map { it.str("user") })
        assertEquals(listOf(1200, 800, 300), groups.map { it.int("connections") })
        assertEquals(0, j.int("omittedGroups"))
        assertEquals(AccessToolLimits.DEFAULT_LIMIT, j.arr("rows").size)
        assertEquals(2300 - AccessToolLimits.DEFAULT_LIMIT, j.int("omittedRows"))
        assertEquals(mapOf("AMQP 0-9-1" to 1200), groups[0].obj("protocols").mapValues { it.value.toString().toInt() })
        assertEquals(false, j.bool("consumersCut"))
        assertEquals(0, groups[0].int("consumers"), "the consumer count per user is in the group")
    }

    @Test
    fun `a group has no consumers key when the consumer call failed, and the tool still answers`() {
        val world = AccessToolsWorld().apply { fake.consumersFailure = AccessResult.NotAuthorised }
        world.fake.addConnection("svc-orders")
        val r = world.call(L, """{"profile":"prod-eu"}""")
        assertFalse(r.isError, r.text)
        assertFalse(r.json.arr("groups").single().o().containsKey("consumers"), "null counts are omitted")
        assertEquals(1, r.json.arr("rows").size)
    }

    @Test
    fun `consumersCut is true when the broker cut its consumer list`() {
        val world = AccessToolsWorld()
        val c = world.fake.addConnection("svc")
        repeat(ClientsLimits.MAX_CONSUMERS + 1) { world.fake.addConsumer("q", "/", tag = "t-$it", user = "svc", connection = c) }
        val j = world.call(L, """{"profile":"prod-eu"}""").json
        assertEquals(true, j.bool("consumersCut"))
        assertEquals(ClientsLimits.MAX_CONSUMERS, j.arr("groups").single().o().int("consumers"))
    }

    @Test
    fun `stream rows are bounded by the limit with omittedPublishers and omittedConsumers`() {
        val world = AccessToolsWorld()
        repeat(5) { world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("p-$it", published = 1, user = "svc", publisherId = it)) }
        repeat(4) { world.fake.addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("c-$it", offset = 1, lastOffset = 2, user = "svc", subscriptionId = it)) }
        val j = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders","limit":2}""").json
        assertEquals(2, j.arr("publishers").size); assertEquals(3, j.int("omittedPublishers"))
        assertEquals(2, j.arr("consumers").size); assertEquals(2, j.int("omittedConsumers"))
    }

    @Test
    fun `the user filter applies to the consumers and publishers of a queue and to the stream rows`() {
        val world = AccessToolsWorld().apply { fake.detailedRates = true }
        val c = world.fake.addConnection("svc-a")
        world.fake.addConsumer("orders", "/orders", tag = "mine", user = "svc-a", connection = c); world.fake.addConsumer("orders", "/orders", tag = "theirs", user = "other", connection = c)
        world.fake.bind("ex", "orders", "/orders"); world.fake.publishesTo("ex", "svc-a", "/orders"); world.fake.publishesTo("ex", "other", "/orders")
        world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("a", published = 1, user = "svc-a"))
        world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("b", published = 1, user = "other", publisherId = 1))
        val q = world.call(L, """{"profile":"prod-eu","queue":"orders","vhost":"/orders","user":"svc"}""").json
        assertEquals(listOf("mine"), q.arr("consumers").map { it.o().str("consumerTag") })
        assertEquals(listOf("svc-a"), q.arr("publishers").map { it.o().str("user") })
        val s = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders","user":"svc"}""").json
        assertEquals(listOf("a"), s.arr("publishers").map { it.o().str("reference") })
    }

    @Test
    fun `a failed publisher read of a queue is an unavailable publisher list, not an error`() {
        val world = AccessToolsWorld().apply { fake.publishersFailure = AccessResult.Unexpected("HTTP 500 hunter2") }
        val c = world.fake.addConnection("svc"); world.fake.addConsumer("orders", "/orders", tag = "t", user = "svc", connection = c)
        val r = world.call(L, """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""")
        assertFalse(r.isError, r.text)
        assertEquals(false, r.json.bool("publishersAvailable"))
        assertEquals(1, r.json.arr("consumers").size)
        assertFalse(r.text.contains("hunter2"))
    }

    @Test
    fun `a row holds the allow-listed fields and nothing else, and the client id only for MQTT`() {
        val world = AccessToolsWorld()
        world.fake.addConnection("svc-orders", name = "10.0.0.1:1 -> x", clientProperties = mapOf("product" to "Java client", "version" to "5.20", "platform" to "Linux", "connection_name" to "orders-1", "password" to "p", "client_id" to "no"))
        val row = world.call(L, """{"profile":"prod-eu"}""").json.arr("rows").single().o()
        val allowed = setOf("user", "name", "vhost", "peer", "protocol", "tls", "state", "channels", "connectedAt", "product", "version", "platform", "connectionName", "clientId")
        assertTrue(row.keys.all { it in allowed }, "unexpected fields: ${row.keys - allowed}")
        assertEquals("orders-1", row.str("connectionName")); assertEquals("Java client", row.str("product"))
        assertFalse(row.containsKey("clientId"), "not an MQTT connection")
        assertFalse(row.toString().contains("password"))
        assertTrue(Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ""").matches(row.str("connectedAt").orEmpty()), "connectedAt is an ISO instant: ${row["connectedAt"]}")
    }

    @Test
    fun `MQTT clients are listed with the client id and no subscription`() {
        val world = AccessToolsWorld()
        world.fake.addConnection("svc-orders", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to "sensor-7"))
        val j = world.call(L, """{"profile":"prod-eu"}""").json
        val mqtt = j.arr("mqtt").single().o()
        assertEquals("sensor-7", mqtt.str("label")); assertEquals("svc-orders", mqtt.str("user")); assertEquals("MQTT 5-0", mqtt.str("protocol"))
        assertEquals(0, j.int("omittedMqtt"))
        assertEquals("sensor-7", j.arr("rows").single().o().str("clientId"))
        assertFalse(j.toString().contains("subscription", ignoreCase = true))
        assertFalse(j.toString().contains("binding", ignoreCase = true))
    }

    @Test
    fun `the limit is clamped and the response says the limit used`() {
        for ((asked, used) in listOf("0" to 1, "-3" to 1, "1" to 1, "37" to 37, "400" to 400)) {
            val world = AccessToolsWorld()
            world.fake.addConnections("svc", 700)
            val r = world.call(L, """{"profile":"prod-eu","limit":$asked}""")
            assertFalse(r.isError, "limit $asked: ${r.text}")
            assertEquals(used, r.json.int("limit"), "asked $asked")
            assertEquals(used, r.json.arr("rows").size)
            assertEquals(700 - used, r.json.int("omittedRows"))
        }
    }

    @Test
    fun `a limit above the maximum is clamped to 500 and the output cap may return fewer rows, counted in omittedRows`() {
        for (asked in listOf("9999", "500")) {
            val world = AccessToolsWorld()
            world.fake.addConnections("svc", 700)
            val r = world.call(L, """{"profile":"prod-eu","limit":$asked}""")
            assertFalse(r.isError, r.text)
            assertEquals(AccessToolLimits.MAX_LIMIT, r.json.int("limit"), "asked $asked")
            val rows = r.json.arr("rows").size
            assertTrue(rows in 1..AccessToolLimits.MAX_LIMIT, "rows $rows")
            assertEquals(700, rows + r.json.int("omittedRows")!!, "every matching row is returned or counted")
            assertTrue(r.text.length <= AccessToolLimits.MAX_OUTPUT_CHARS, "${r.text.length} characters")
        }
    }

    @Test
    fun `the user filter selects rows, and a management-only user is told it sees its own connections only`() {
        val world = AccessToolsWorld().apply { fake.tags = listOf("management") }
        world.fake.addConnections("svc-orders", 2); world.fake.addConnections("other", 5)
        val j = world.call(L, """{"profile":"prod-eu","user":"ORDERS"}""").json
        assertEquals("own connections only", j.str("visibility"))
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, j.str("visibilityNote"))
        assertEquals(2, j.arr("rows").size)
        assertTrue(j.arr("rows").all { it.o().str("user") == "svc-orders" })
    }

    @Test
    fun `a cut read says so and gives the note`() {
        val world = AccessToolsWorld()
        world.fake.addConnections("svc-bulk", 500); world.fake.reportedPageCount = 100_000; world.fake.reportedTotal = 50_000_000
        val j = world.call(L, """{"profile":"prod-eu"}""").json
        assertEquals(true, j.bool("readCut"))
        assertEquals(50_000_000, j.int("totalConnections"))
        assertEquals(ClientsLimits.MAX_PAGES * ClientsLimits.PAGE_SIZE, j.int("readConnections"))
        assertEquals(AccessToolTexts.readNote(j.int("readConnections")!!), j.str("readNote"))
    }

    @Test
    fun `a shared user name carries the warning`() {
        val world = AccessToolsWorld()
        world.fake.addConnection("unknown")
        assertEquals(ClientsTexts.SHARED_NAME_NOTICE, world.call(L, """{"profile":"prod-eu"}""").json.str("sharedNameWarning"))
    }

    // ================================================================ clients of a queue

    @Test
    fun `a queue shows its consumers and its publishers as far as the broker tells`() {
        val world = AccessToolsWorld().apply { fake.detailedRates = true }
        val c = world.fake.addConnection("svc-orders")
        world.fake.addConsumer("orders", "/orders", tag = "ctag-1", user = "svc-orders", connection = c, channel = 3, prefetch = 20)
        world.fake.bind("ex.orders", "orders", "/orders"); world.fake.publishesTo("ex.orders", "svc-producer", "/orders")
        val j = world.call(L, """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""").json
        assertEquals(true, j.bool("found"))
        val consumer = j.arr("consumers").single().o()
        assertEquals("ctag-1", consumer.str("consumerTag")); assertEquals("3", consumer.str("channel")); assertEquals("svc-orders", consumer.str("user")); assertEquals(true, consumer.bool("active")); assertEquals(20, consumer.int("prefetch"))
        assertEquals(c, consumer.str("connection"))
        assertEquals(0, j.int("omittedConsumers")); assertEquals(false, j.bool("consumersCut"))
        assertEquals(true, j.bool("publishersAvailable"))
        val publisher = j.arr("publishers").single().o()
        assertEquals("ex.orders", publisher.str("exchange")); assertEquals("svc-producer", publisher.str("user"))
        assertFalse(publisher.containsKey("routesTo"))
    }

    @Test
    fun `publishers without detailed rates are an empty list that says so`() {
        val j = AccessToolsWorld().call(L, """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""").json
        assertEquals(false, j.bool("publishersAvailable"))
        assertEquals(0, j.arr("publishers").size)
        assertEquals(ClientsTexts.PUBLISHERS_UNKNOWN, j.str("publishersNote"))
    }

    @Test
    fun `a queue that does not exist is found false and a queue vhost defaults to the profile's`() {
        val world = AccessToolsWorld().apply { fake.publishersFailure = AccessResult.NotFound }
        val j = world.call(L, """{"profile":"orders-eu","queue":"gone"}""").json
        assertEquals(false, j.bool("found"))
        assertTrue("queue-publishers:/orders/gone" in world.requests(), "the profile's virtual host: ${world.requests()}")
    }

    // ================================================================ clients of a stream

    @Test
    fun `a stream shows its publishers and consumers`() {
        val world = AccessToolsWorld()
        world.fake.addConnection("svc-orders")
        world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", published = 1234, user = "svc-orders"))
        world.fake.addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("audit", offset = 40, lastOffset = 50, user = "svc-orders"))
        val j = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""").json
        val pub = j.arr("publishers").single().o()
        assertEquals("ingest", pub.str("reference")); assertEquals("svc-orders", pub.str("user")); assertTrue(pub.str("connection").orEmpty().isNotBlank())
        val con = j.arr("consumers").single().o()
        assertEquals("audit", con.str("name")); assertEquals("svc-orders", con.str("user"))
        assertEquals("40", con["offset"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a settling stream row says updating, flagged settling, and never zero or empty`() {
        val world = AccessToolsWorld()
        world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", connectionName = "", user = null))
        world.fake.addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer("audit", offset = 0, lastOffset = 9, offsetLag = null, connectionName = "", user = null))
        val j = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""").json
        val pub = j.arr("publishers").single().o()
        assertEquals(true, pub.bool("settling"))
        assertEquals(StreamClientsTexts.UPDATING, pub["published"]!!.jsonPrimitive.content)
        assertEquals("unknown", pub.str("connection"))
        val con = j.arr("consumers").single().o()
        assertEquals(true, con.bool("settling"))
        assertEquals(StreamClientsTexts.UPDATING, con["offset"]!!.jsonPrimitive.content)
        for (row in listOf(pub, con)) for ((k, v) in row) if (k != "settling" && k != "userMissing") assertTrue(v.toString().trim('"').let { it.isNotEmpty() && it != "0" }, "$k reads '$v'")
    }

    @Test
    fun `a settled stream row without a user has user null and userMissing true`() {
        val world = AccessToolsWorld()
        world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher("ingest", published = 5, user = null))
        val pub = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""").json.arr("publishers").single().o()
        assertEquals(kotlinx.serialization.json.JsonNull, pub["user"])
        assertEquals(true, pub.bool("userMissing"))
    }

    @Test
    fun `no stream management plugin is a normal answer, not an error, and names the plugin`() {
        val world = AccessToolsWorld().apply { fake.streamPluginMissing = true }
        val r = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""")
        assertFalse(r.isError)
        assertEquals(false, r.json.bool("streamClientsAvailable"))
        assertEquals(StreamClientsTexts.PLUGIN_MISSING, r.json.str("reason"))
    }

    @Test
    fun `a stream that is gone is found false with its note, not an error`() {
        val world = AccessToolsWorld().apply { fake.streamClientsFailure = AccessResult.NotFound }
        val r = world.call(L, """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""")
        assertFalse(r.isError)
        assertEquals(false, r.json.bool("found"))
        assertEquals(StreamClientsTexts.STREAM_GONE, r.json.str("note"))
    }

    @Test
    fun `a management-only user's stream and queue answers say they show its own connections only`() {
        val world = AccessToolsWorld().apply { fake.tags = listOf("management") }
        for (args in listOf("""{"profile":"prod-eu","stream":"events","vhost":"/orders"}""", """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""")) {
            val j = world.call(L, args).json
            assertEquals("own connections only", j.str("visibility"), args)
            assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, j.str("visibilityNote"))
        }
    }

    // ================================================================ output cap

    @Test
    fun `the output is capped at 100000 characters, rows are dropped from the end and omittedRows grows by exactly those`() {
        val world = AccessToolsWorld()
        val huge = "x".repeat(2_000)
        repeat(500) { world.fake.addConnection("svc-orders", clientProperties = mapOf("product" to huge, "version" to huge, "platform" to huge, "connection_name" to "c-$it")) }
        val r = world.call(L, """{"profile":"prod-eu","limit":500}""")
        assertFalse(r.isError)
        assertTrue(r.text.length <= AccessToolLimits.MAX_OUTPUT_CHARS, "the output is ${r.text.length} characters")
        val rows = r.json.arr("rows").size
        assertTrue(rows in 1 until 500, "rows were dropped to fit, some stay: $rows")
        assertEquals(500 - rows, r.json.int("omittedRows"), "exactly the dropped rows are counted, on top of the 0 the limit left out")
        assertEquals(1, r.json.arr("groups").size, "the counts are over everything read")
        assertEquals(500, r.json.arr("groups").single().o().int("connections"))
    }

    @Test
    fun `a limit that left rows out and a cap that dropped more add up`() {
        val world = AccessToolsWorld()
        val huge = "y".repeat(2_000)
        repeat(600) { world.fake.addConnection("svc-orders", clientProperties = mapOf("product" to huge, "version" to huge, "platform" to huge)) }
        val r = world.call(L, """{"profile":"prod-eu","limit":500}""")
        assertTrue(r.text.length <= AccessToolLimits.MAX_OUTPUT_CHARS)
        assertEquals(600 - r.json.arr("rows").size, r.json.int("omittedRows"), "matching rows not returned, whatever the reason")
    }

    // ================================================================ no secret in any output

    private fun hostileWorld(): AccessToolsWorld {
        val world = AccessToolsWorld().apply {
            fake.heldSecret = HostileValues.HELD_JWT; fake.user = "ops-admin"; fake.tags = listOf("administrator")
        }
        for (h in HostileValues.ALL) {
            val c = world.fake.addConnection("svc-orders", clientProperties = mapOf("connection_name" to h.value, "product" to h.value, "version" to HostileValues.HELD_JWT_PART))
            world.fake.addConnection("svc-mqtt", protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to h.value))
            world.fake.addConsumer("orders", "/orders", tag = h.value, user = "svc-orders", connection = c)
            world.fake.addStreamPublisher("/orders", "events", FakeStreamCatalog.publisher(h.value, published = 1, user = "svc-orders", publisherId = 1))
            world.fake.addStreamConsumer("/orders", "events", FakeStreamCatalog.consumer(h.value, offset = 1, lastOffset = 2, user = "svc-orders", subscriptionId = 1))
        }
        world.fake.setPermissions("svc-orders", "/orders", ".*", HostileValues.JWT.value, ".*")
        return world
    }

    private fun assertNoSecret(text: String, what: String) {
        for (h in HostileValues.ALL) assertFalse(text.contains(h.fragment), "$what leaked ${h.value}: $text")
        for (word in listOf("hunter2", HostileValues.HELD_JWT, HostileValues.HELD_JWT_PART, "eyJ", "amqps://", "Bearer ", "token=")) assertFalse(text.contains(word), "$what leaked '$word': $text")
    }

    @Test
    fun `no tool output holds a token, the held password, a URI with credentials or a secret-looking value`() {
        val calls = listOf(
            S to """{"profile":"prod-eu","includePermissions":true,"user":"svc-orders"}""",
            C to """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"${HostileValues.JWT.value}"}""",
            L to """{"profile":"prod-eu"}""",
            L to """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""",
            L to """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""",
        )
        for ((tool, args) in calls) {
            val r = hostileWorld().call(tool, args)
            assertNoSecret(r.text, "$tool $args")
        }
    }

    @Test
    fun `the hidden sentence never names the hidden value`() {
        val r = hostileWorld().call(L, """{"profile":"prod-eu"}""")
        assertTrue(r.json.int("hiddenValues")!! >= HostileValues.ALL.size)
        assertEquals(ClientsTexts.hidden(r.json.int("hiddenValues")!!), r.json.str("hiddenNote"))
    }

    // ================================================================ reads only

    @Test
    fun `every call a tool makes is one of the Access reads, and none touches a queue message or a shovel`() {
        val allowed = mapOf(
            S to Regex("""whoami|vhosts|plugins|permissions:[^:]+"""),
            C to Regex("""whoami|permissions:[^:]+"""),
            L to Regex("""whoami|connections:\d+|consumers|queue-publishers:.+|stream-clients:.+"""),
        )
        val calls = listOf(
            S to """{"profile":"prod-eu","includePermissions":true,"user":"svc-orders"}""", S to """{"profile":"prod-eu"}""",
            C to """{"profile":"prod-eu","action":"publish","user":"svc-orders","vhost":"/orders","name":"ex.orders"}""",
            L to """{"profile":"prod-eu"}""", L to """{"profile":"prod-eu","queue":"orders","vhost":"/orders"}""", L to """{"profile":"prod-eu","stream":"events","vhost":"/orders"}""",
        )
        for ((tool, args) in calls) {
            val world = hostileWorld()
            world.call(tool, args)
            val asked = world.requests()
            assertTrue(asked.isNotEmpty(), "$tool: nothing was asked")
            assertTrue(asked.all { allowed.getValue(tool).matches(it) }, "$tool asked $asked")
            assertTrue(asked.none { it == "users" || it.contains("shovel", ignoreCase = true) || it.contains("/get") }, "$tool asked $asked")
        }
    }

    // ================================================================ step 4 gaps

    @Test
    fun `a gateway that throws is a fixed text, never the exception text, in every tool`() {
        val fake = dev.caerbannog.core.access.fakes.FakeAccessGateway()
        val throwing = object : dev.caerbannog.core.access.AccessGateway by fake {
            override suspend fun whoAmI(): AccessResult<dev.caerbannog.core.access.WhoAmI> = throw IllegalStateException("password=hunter2 amqps://svc:hunter2@broker.internal ${HostileValues.JWT.value}")
        }
        for ((tool, args) in listOf(S to """{"profile":"prod-eu"}""", C to """{"profile":"prod-eu","action":"publish"}""", L to """{"profile":"prod-eu"}""")) {
            val r = AccessToolsWorld(fake = fake, gateway = throwing).call(tool, args)
            assertTrue(r.isError, tool)
            assertEquals(AccessToolTexts.UNREADABLE, r.text)
        }
    }

    @Test
    fun `a 3_x connection sends nothing at all in any tool`() {
        for ((tool, args) in listOf(S to """{"profile":"prod-eu","includePermissions":true}""", C to """{"profile":"prod-eu","action":"publish"}""", L to """{"profile":"prod-eu"}""", L to """{"profile":"prod-eu","queue":"q"}""", L to """{"profile":"prod-eu","stream":"s"}""")) {
            val world = AccessToolsWorld().apply { fake.notOffered = true }
            world.call(tool, args)
            assertEquals(emptyList(), world.requests(), "$tool sent something to a 3.x broker")
        }
    }

    @Test
    fun `a cancellation from the connection is not turned into a tool result`() {
        val world = AccessToolsWorld(providerFails = kotlinx.coroutines.CancellationException("cancelled"))
        // M10-08c item 3: handleRequest rethrows the cancellation; it is neither a tool result nor a JSON-RPC "Internal error" answer.
        val request = """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"$S","arguments":{"profile":"prod-eu"}}}"""
        val thrown = kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> { world.server.handleRequest(request) }
        assertEquals("cancelled", thrown.message)
    }

    @Test
    fun `the plain profile note is also on a not offered, not readable and refused answer`() {
        for (configure in listOf<(AccessToolsWorld) -> Unit>({ it.fake.notOffered = true }, { it.fake.hasManagementTag = false }, { it.fake.refusesSignIn = true })) {
            val world = AccessToolsWorld().also(configure)
            val j = world.call(S, """{"profile":"prod-plain"}""").json
            assertEquals(false, j.bool("encrypted"))
            assertEquals(ConnectionNotes.NOT_ENCRYPTED, j.str("encryptionNote"))
        }
    }
}
