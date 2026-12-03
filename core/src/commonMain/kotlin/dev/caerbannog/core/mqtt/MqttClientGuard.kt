package dev.caerbannog.core.mqtt

import dev.caerbannog.core.access.SecretGuard

/**
 * M10-07c.
 *
 * The one place the MQTT client list passes the Access view's redaction rules (spec "Redaction rules", `SecretGuard`): it replaces WHOLE by `SecretGuard.HIDDEN` the client id,
 * the connection name, the user and every subscription topic that looks like a secret or holds [heldSecret]. Called by `ManagementMqttCatalog` (data-rabbit) after the subscription
 * join and the connected/offline merge, and by the fake catalog of the tests, so the tab, the Bindings graph and the MCP tool all get guarded rows.
 * Not guarded: vhost, peer host and port, protocol, connectedAt, ssl, cleanSession, qos, connected.
 * Per row: `hiddenValues` = the number of replaced values; `rowKey` = `hidden-1`, `hidden-2`, ... (in input order, skipping a key another row already uses) when the id was hidden,
 * else unchanged. A row nothing was hidden in comes back equal to the input. Pure: prints and logs nothing, keeps nothing.
 */
object MqttClientGuard {
    fun guard(rows: List<MqttClientRow>, heldSecret: String? = null): List<MqttClientRow> {
        // A key an ordinary row already uses (a client really called "hidden-1") is never handed out again.
        val taken = rows.filter { SecretGuard.redact(it.clientId, heldSecret).hidden.not() }.map { it.rowKey }.toMutableSet()
        var next = 1
        return rows.map { row ->
            val id = SecretGuard.redact(row.clientId, heldSecret)
            val name = row.connectionName?.let { SecretGuard.redact(it, heldSecret) }
            val user = SecretGuard.redact(row.username, heldSecret)
            val topics = row.subscriptions.map { sub ->
                val topic = SecretGuard.redact(sub.topic, heldSecret)
                // Once per topic, whether the parser or this scan hid it.
                if (topic.hidden || sub.hidden) sub.copy(topic = SecretGuard.HIDDEN, hidden = true) else sub
            }
            val hiddenCount = listOf(id.hidden, name?.hidden == true, user.hidden).count { it } + topics.count { it.hidden }
            if (hiddenCount == 0) {
                row
            } else {
                val key = if (id.hidden) {
                    while ("hidden-$next" in taken) next++
                    "hidden-${next++}".also { taken += it }
                } else {
                    row.rowKey
                }
                row.copy(
                    clientId = id.text, connectionName = name?.text, username = user.text, subscriptions = topics,
                    hiddenValues = hiddenCount, rowKey = key,
                )
            }
        }
    }
}
