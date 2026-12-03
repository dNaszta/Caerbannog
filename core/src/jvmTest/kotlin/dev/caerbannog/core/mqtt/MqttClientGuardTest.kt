package dev.caerbannog.core.mqtt

import dev.caerbannog.core.access.SecretGuard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-07c step 2 (test developer): the pure guard of the MQTT client list. Red until step 3 (the stub returns the rows unguarded).
 * Decisions: brief `docs/tasks/M10-07c-guard-mqtt-tab-and-tool.md` 3 (guarded fields), 4 (`hiddenValues`), 6 (`rowKey`). Fixtures are invented, never a real token.
 */
class MqttClientGuardTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val held = "correct-horse-battery"
    private val hidden = SecretGuard.HIDDEN

    private fun row(
        id: String = "sensor-01",
        connectionName: String? = "10.0.0.1:50000 -> 10.0.0.5:8883",
        user: String = "svc-iot",
        subs: List<MqttSubscription> = emptyList(),
        connected: Boolean = true,
    ) = MqttClientRow(
        clientId = id, connectionName = connectionName, vhost = "/", username = user, peerHost = "10.0.0.1", peerPort = 50000, protocol = "MQTT 5-0",
        connectedAt = 1_700_000_000_000L, ssl = true, cleanSession = true, subscriptions = subs, connected = connected,
    )

    private fun guard(vararg rows: MqttClientRow, secret: String? = held) = MqttClientGuard.guard(rows.toList(), secret)

    @Test
    fun `defaults of the two new fields keep every old constructor call as it was`() {
        val plain = row()
        assertEquals(0, plain.hiddenValues)
        assertEquals("sensor-01", plain.rowKey, "the key of an ordinary row is its client id, so tags such as mqttRow:sensor-01 stay")
    }

    @Test
    fun `an ordinary row comes back equal to the input`() {
        val ordinary = row(subs = listOf(MqttSubscription("sensors/temp", 1), MqttSubscription("devices/+/status", 0)))
        assertEquals(listOf(ordinary), guard(ordinary))
        assertEquals(0, guard(ordinary).single().hiddenValues)
    }

    @Test
    fun `an empty list and a missing held secret are fine`() {
        assertEquals(emptyList(), MqttClientGuard.guard(emptyList(), held))
        assertEquals(listOf(row()), MqttClientGuard.guard(listOf(row()), null))
    }

    @Test
    fun `a client id of a secret shape is hidden whole, counted, and the row keeps the rest`() {
        val shapes = listOf(jwt, "Bearer abc123", "BEARER abc123", "mqtts://dev:hunter2pw@broker.example.com", "id-token=abc", "PASSWORD=x", "my-secret=1")
        for (id in shapes) {
            val out = guard(row(id = id, subs = listOf(MqttSubscription("sensors/temp", 1)))).single()
            assertEquals(hidden, out.clientId, id)
            assertEquals(1, out.hiddenValues, id)
            assertEquals("hidden-1", out.rowKey, id)
            assertEquals(listOf(MqttSubscription("sensors/temp", 1)), out.subscriptions, "$id: the subscriptions stay")
            assertEquals("svc-iot", out.username)
            assertTrue(out.connected)
        }
    }

    @Test
    fun `a client id that holds the held password or any 7 character window of it is hidden`() {
        for (id in listOf(held, "dev-$held-01", "x${held.substring(3, 10)}y", "ab" + held.substring(14, 21))) {
            assertEquals(hidden, guard(row(id = id)).single().clientId, id)
        }
        // 6 characters of it are not enough (spec rule 1).
        assertEquals("horse-", guard(row(id = "horse-")).single().clientId)
    }

    @Test
    fun `a short held password hides only an equal value`() {
        assertEquals(hidden, guard(row(id = "pw12"), secret = "pw12").single().clientId)
        assertEquals("pw12-device", guard(row(id = "pw12-device"), secret = "pw12").single().clientId)
    }

    @Test
    fun `the connection name, the user and every subscription topic are guarded too and every replaced value is counted`() {
        val out = guard(
            row(
                id = "sensor-01", connectionName = "Bearer abcdef", user = "token=zzz",
                subs = listOf(MqttSubscription("sensors/$jwt", 1), MqttSubscription("sensors/temp", 0), MqttSubscription("secret=a/b", 2)),
            ),
        ).single()
        assertEquals("sensor-01", out.clientId)
        assertEquals("sensor-01", out.rowKey, "the id was not hidden, so the key stays")
        assertEquals(hidden, out.connectionName)
        assertEquals(hidden, out.username)
        assertEquals(listOf(MqttSubscription(hidden, 1, hidden = true), MqttSubscription("sensors/temp", 0), MqttSubscription(hidden, 2, hidden = true)), out.subscriptions, "qos stays")
        assertEquals(4, out.hiddenValues, "connection name, user and two topics")
    }

    @Test
    fun `a subscription the parser already hid counts once, and a translated hit counts once, in the same row`() {
        val out = guard(
            row(subs = listOf(MqttSubscription(hidden, 1, hidden = true), MqttSubscription("t/token=abc", 0), MqttSubscription("ok/t", 0))),
        ).single()
        assertEquals(2, out.hiddenValues, "one from the parser flag, one from the guard's own scan; never 3")
        assertEquals(listOf(hidden, hidden, "ok/t"), out.subscriptions.map { it.topic })
        assertEquals(listOf(true, true, false), out.subscriptions.map { it.hidden }, "the flag says the topic was hidden, whoever hid it")
        assertEquals(listOf(1, 0, 0), out.subscriptions.map { it.qos })
    }

    @Test
    fun `a hidden flag with a topic that is not a secret still counts once and is kept`() {
        val out = guard(row(subs = listOf(MqttSubscription(hidden, 2, hidden = true)))).single()
        assertEquals(1, out.hiddenValues)
        assertEquals(MqttSubscription(hidden, 2, hidden = true), out.subscriptions.single())
    }

    @Test
    fun `a null held secret still hides a JWT-shaped client id`() {
        val out = guard(row(id = jwt), secret = null).single()
        assertEquals(hidden, out.clientId)
        assertEquals(1, out.hiddenValues)
    }

    @Test
    fun `a null connection name stays null and counts nothing`() {
        val out = guard(row(connectionName = null)).single()
        assertEquals(null, out.connectionName)
        assertEquals(0, out.hiddenValues)
    }

    @Test
    fun `a user or a topic that holds the held password is hidden`() {
        val out = guard(row(user = "u-$held", subs = listOf(MqttSubscription("t/$held/x", 1)))).single()
        assertEquals(hidden, out.username)
        assertEquals(hidden, out.subscriptions.single().topic)
        assertEquals(2, out.hiddenValues)
    }

    @Test
    fun `fields the broker reports are not guarded`() {
        val odd = row().copy(vhost = "token=vh", peerHost = "Bearer host", protocol = "password=MQTT")
        val out = guard(odd).single()
        assertEquals(odd, out, "vhost, peer, protocol, connectedAt, ssl, cleanSession, connected are the broker's, kept as it says")
        assertEquals(0, out.hiddenValues)
    }

    @Test
    fun `two hidden ids get distinct row keys in input order, each with its own subscriptions`() {
        val out = guard(
            row(id = jwt, subs = listOf(MqttSubscription("sensors/a", 1))),
            row(id = "ordinary"),
            row(id = "Bearer other", subs = listOf(MqttSubscription("sensors/b", 0))),
        )
        assertEquals(listOf(hidden, "ordinary", hidden), out.map { it.clientId })
        assertEquals(listOf("hidden-1", "ordinary", "hidden-2"), out.map { it.rowKey })
        assertEquals("sensors/a", out[0].subscriptions.single().topic)
        assertEquals("sensors/b", out[2].subscriptions.single().topic)
    }

    @Test
    fun `row keys stay unique when an ordinary client id is called hidden-1`() {
        val out = guard(row(id = jwt), row(id = "hidden-1"), row(id = "Bearer other"))
        assertEquals(3, out.map { it.rowKey }.toSet().size, "keys: ${out.map { it.rowKey }}")
        assertEquals("hidden-1", out[1].rowKey, "an ordinary row keeps its id as the key")
        assertTrue(out[0].rowKey.startsWith("hidden-") && out[2].rowKey.startsWith("hidden-"))
    }

    @Test
    fun `a row key never holds client text`() {
        val out = guard(row(id = "token=abc123def"), row(id = jwt)).map { it.rowKey }
        out.forEach { assertFalse(it.contains("abc123def") || it.contains("eyJ"), it) }
    }

    @Test
    fun `an offline row is guarded like an active one and the order of the rows is kept`() {
        val offline = row(id = "Bearer offline1", user = "", connectionName = null, connected = false)
        val out = guard(row(id = "a"), offline, row(id = "b"))
        assertEquals(listOf("a", hidden, "b"), out.map { it.clientId })
        assertFalse(out[1].connected)
        assertEquals(1, out[1].hiddenValues)
    }

    @Test
    fun `the held password and the token are nowhere in the string of the result`() {
        val out = guard(row(id = jwt, user = "u-$held", connectionName = "Bearer zzzz", subs = listOf(MqttSubscription("t/$held", 1), MqttSubscription("token=q", 1))))
        val text = out.toString()
        for (secret in listOf(jwt, held, held.substring(0, 7), "zzzz", "token=q")) assertFalse(text.contains(secret), "$secret in $text")
    }
}
