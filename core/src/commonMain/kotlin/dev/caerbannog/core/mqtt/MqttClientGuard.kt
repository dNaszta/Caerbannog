package dev.caerbannog.core.mqtt

/**
 * M10-07c contract (test developer, COMPILE-ONLY STUB: the signature is final, the body returns the rows unguarded so the red tests fail on their assertions).
 *
 * The one place the MQTT client list passes the Access view's redaction rules (spec "Redaction rules", `SecretGuard`): it replaces WHOLE by `SecretGuard.HIDDEN` the client id,
 * the connection name, the user and every subscription topic that looks like a secret or holds [heldSecret]. Called by `ManagementMqttCatalog` (data-rabbit) after the subscription
 * join and the connected/offline merge, and by the fake catalog of the tests, so the tab, the Bindings graph and the MCP tool all get guarded rows.
 * Not guarded: vhost, peer host and port, protocol, connectedAt, ssl, cleanSession, qos, connected.
 * Per row: `hiddenValues` = the number of replaced values; `rowKey` = `hidden-1`, `hidden-2`, ... (in input order, skipping a key another row already uses) when the id was hidden,
 * else unchanged. A row nothing was hidden in comes back equal to the input. Pure: prints and logs nothing, keeps nothing.
 */
object MqttClientGuard {
    fun guard(rows: List<MqttClientRow>, heldSecret: String? = null): List<MqttClientRow> = rows
}
