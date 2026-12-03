package dev.caerbannog.core.connections.fakes

import dev.caerbannog.core.mqtt.MqttCatalog
import dev.caerbannog.core.mqtt.MqttClientGuard
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.streams.CatalogResult
import java.util.Collections

class FakeMqttCatalog : MqttCatalog {
    val clients: MutableList<MqttClientRow> = Collections.synchronizedList(ArrayList())
    /**
     * M10-07c: models the gateway boundary. Null (default): rows come back as given, like before. Set: the rows pass the SAME pure function the real catalog calls
     * ([MqttClientGuard.guard]) with this held secret, so a scenario tests the real rule and not a copy.
     */
    @Volatile var guardWithHeldSecret: (() -> String?)? = null
    @Volatile var result: CatalogResult<List<MqttClientRow>>? = null

    override suspend fun listClients(vhost: String?): CatalogResult<List<MqttClientRow>> {
        result?.let { return it }
        val filtered = if (vhost.isNullOrEmpty()) {
            clients.toList()
        } else {
            clients.filter { it.vhost == vhost }
        }
        val guard = guardWithHeldSecret
        return CatalogResult.Success(if (guard == null) filtered else MqttClientGuard.guard(filtered, guard()))
    }
}
