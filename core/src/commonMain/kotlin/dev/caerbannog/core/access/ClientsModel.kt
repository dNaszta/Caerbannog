package dev.caerbannog.core.access

/**
 * M10-06 contract (test developer, COMPILE-ONLY STUB: the types are final, the behaviour behind them is not built).
 * The data of the Clients tab (spec "Access view (M10)", spike M10-00 S-D to S-H, S-N, S-O). Every text in these values has passed `SecretGuard` at the gateway boundary.
 */
object ClientsLimits {
    /** The broker's maximum page size (S-O: 1000 answers 400). */
    const val PAGE_SIZE: Int = 500

    /** Consumers are not paged by the broker (S-O): the one answer is bounded to this many on arrival. */
    const val MAX_CONSUMERS: Int = 500
}

/**
 * The `columns` the app asks for (rule 4 "Ask for less"; S-O: `columns` works on all three lists). Only allow-listed fields; `client_properties` is asked for on the
 * connection list ONLY because `product`, `version`, `platform` and `connection_name` live inside it (the allow-list still applies on arrival). The data-rabbit request
 * builders use these constants and a test pins the URL to them.
 */
object ClientsColumns {
    val CONNECTIONS: List<String> = listOf(
        "name", "user", "vhost", "node", "state", "protocol", "peer_host", "peer_port", "connected_at", "channels", "auth_mechanism", "ssl",
        "user_provided_name", "client_properties",
    )
    val CHANNELS: List<String> = listOf("name", "user", "vhost", "node", "state", "connection_details")
    val CONSUMERS: List<String> = listOf("consumer_tag", "active", "prefetch_count", "queue", "channel_details")
}

/** One client connection of `GET /api/connections`, allow-listed. [peer] is `peer_host:peer_port`; [connectionName] is `client_properties.connection_name`, else `user_provided_name`, else null. */
data class ClientConnection(
    val user: String,
    val name: String,
    val vhost: String,
    val node: String? = null,
    val peer: String? = null,
    val protocol: String? = null,
    val state: String? = null,
    val channels: Int = 0,
    val tls: Boolean = false,
    val authMechanism: String? = null,
    val connectedAtMillis: Long? = null,
    val product: String? = null,
    val version: String? = null,
    val platform: String? = null,
    val connectionName: String? = null,
)

/** One channel of `GET /api/channels` (S-E): the connection it belongs to is `connection_details.name` (the `ip:port -> ip:port` text; a channel has no client connection name). */
data class ClientChannel(
    val user: String,
    val name: String,
    val vhost: String? = null,
    val node: String? = null,
    val state: String? = null,
    val connection: String? = null,
    val peer: String? = null,
)

/** One consumer of `GET /api/consumers` (S-F). [channel] is `channel_details.number` as text, [connection] is `channel_details.connection_name` (`ip:port -> ip:port`). A stream consumer is in this list too (`consumer_tag` `stream.subid-N`). */
data class QueueConsumer(
    val queue: String,
    val vhost: String,
    val consumerTag: String,
    val channel: String,
    val connection: String,
    val user: String,
    val active: Boolean,
    val prefetch: Int? = null,
)

/** One page. [totalCount] is the broker's count of all items (`total_count`), [pageCount] its `page_count`; [hidden] counts the values the guard replaced on this page. */
data class ConnectionPage(val items: List<ClientConnection>, val page: Int, val pageCount: Int, val totalCount: Int, val hidden: Int = 0)

data class ChannelPage(val items: List<ClientChannel>, val page: Int, val pageCount: Int, val totalCount: Int, val hidden: Int = 0)

/** The one answer of `/api/consumers`, bounded: [items] holds at most [ClientsLimits.MAX_CONSUMERS], [total] is how many the broker listed, [cut] is true when items were left out. */
data class ConsumerList(val items: List<QueueConsumer>, val total: Int, val cut: Boolean, val hidden: Int = 0)

/** "User [user] publishes to exchange [exchange], which routes to the queue [routesTo]" (AQ10): never "publishes to the queue". */
data class PublishesTo(val user: String, val exchange: String, val routesTo: String)

sealed interface QueuePublishers {
    data class Told(val rows: List<PublishesTo>) : QueuePublishers

    /** The broker does not say (default rates mode, S-G): the screen says "could not be told" and guesses nothing. */
    data object PublishersUnknown : QueuePublishers
}
