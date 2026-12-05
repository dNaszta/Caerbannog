package dev.caerbannog.datarabbit

import dev.caerbannog.core.mqtt.MqttCatalog
import dev.caerbannog.core.mqtt.MqttClientGuard
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.streams.CatalogResult

/**
 * [MqttCatalog] implementation over the RabbitMQ management API.
 */
internal class ManagementMqttCatalog(
    private val http: ManagementHttp,
    private val requests: ManagementRequests,
    /** M10-07c: the held password for the guard, read per call and never stored (wired `{ password }` in `RabbitMqConnectionGateway`). */
    private val heldSecret: () -> String? = { null },
) : MqttCatalog {

    override suspend fun listClients(vhost: String?): CatalogResult<List<MqttClientRow>> {
        val connReply = http.get(requests.connections())
        val connBody = when (connReply) {
            is ManagementReply.Response -> if (connReply.status == 200) connReply.body else return ManagementErrors.map(connReply.status, connReply.body, CatalogResult.Unexpected)
            ManagementReply.Unreachable, ManagementReply.CertificateRejected, ManagementReply.NoTlsAnswer -> return CatalogResult.Unreachable
        }

        val bindingsBody = if (!vhost.isNullOrEmpty()) {
            when (val bindingsReply = http.get(requests.bindings(vhost))) {
                is ManagementReply.Response -> if (bindingsReply.status == 200) bindingsReply.body else null
                else -> null
            }
        } else null

        // One read of the held password per call; the guard runs after the subscription join, which needs the raw client id.
        val secret = heldSecret()
        return when (val parsed = ManagementJson.parseMqttClients(connBody, bindingsBody, vhost, secret)) {
            is CatalogResult.Success -> CatalogResult.Success(MqttClientGuard.guard(parsed.value, secret))
            else -> parsed
        }
    }
}
