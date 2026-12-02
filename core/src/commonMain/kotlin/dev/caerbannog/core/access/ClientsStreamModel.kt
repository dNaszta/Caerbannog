package dev.caerbannog.core.access

/**
 * M10-07 contract (test developer, COMPILE-ONLY STUB: the types are final, the presenter and the view model behind them are not built).
 * What the Clients tab shows for a chosen stream and for MQTT clients, as display text (what is shown is what is copied). Mockup: `docs/ux/Access.dc.html`, frames `cl-stream`, `cl-mqtt`, `cl-noplugin`.
 * Every text has passed `SecretGuard` in the gateway (`AccessGateway.streamClients`, `connections`).
 */
enum class ClientsTargetKind { Queue, Stream }

/**
 * One publisher row of a stream. [connection] is the broker's connection name, or `StreamClientsTexts.UNKNOWN` while [settling]. [user] is the broker's user, `StreamClientsTexts.UPDATING` while
 * settling, `StreamClientsTexts.NO_USER` (an em dash) when the row is settled and the broker reports none ([userMissing] true: the UI gives it the accessible label "no user").
 * [reference] is the publisher reference, `StreamClientsTexts.UNNAMED` when none. [published] is the grouped count, `StreamClientsTexts.UPDATING` while settling (never 0).
 */
data class StreamPublisherView(
    val reference: String,
    val connection: String,
    val user: String,
    val published: String,
    val settling: Boolean,
    val userMissing: Boolean,
)

/** One consumer row of a stream; same rules as [StreamPublisherView]. [name] is `StreamClientsTexts.UNNAMED` when none. [offset] is the plain number, `StreamClientsTexts.UPDATING` while settling. */
data class StreamConsumerView(
    val name: String,
    val connection: String,
    val user: String,
    val offset: String,
    val settling: Boolean,
    val userMissing: Boolean,
)

sealed interface StreamClientsView {
    /** The stream was chosen and its first read is not in yet. */
    data object Loading : StreamClientsView

    data class Rows(val publishers: List<StreamPublisherView>, val consumers: List<StreamConsumerView>) : StreamClientsView

    /** [text] is `StreamClientsTexts.PLUGIN_MISSING`; replaces the two tables only. */
    data class PluginMissing(val text: String) : StreamClientsView

    /** COMPILE-ONLY STUB (round 2): [text] is `StreamClientsTexts.STREAM_GONE`; the chosen stream no longer exists (NotFound). Neither a banner nor a failure; the target stays chosen and is asked again on the next load. */
    data class Gone(val text: String) : StreamClientsView
}

/** The chosen stream: [vhost] and [name] as chosen, [clients] what is known of it. Set in [ClientsMode.Queue] when a stream (not a queue) is the target; [ClientsState.queue] is then null. */
data class StreamTargetView(val vhost: String, val name: String, val clients: StreamClientsView)

/**
 * One MQTT client of the by-user view: a [ClientConnection] whose protocol starts with `MQTT` (case-insensitive). [label] is the MQTT client id (guarded; "hidden" when it looked like a secret),
 * else the broker's socket name `ip:port -> ip:port`. [peer] is `peer_host:peer_port` (null when the broker sent none), [protocol] the broker's protocol text as reported, [tls] the connection's `ssl` flag.
 */
data class MqttClientView(val user: String, val label: String, val peer: String?, val protocol: String, val tls: Boolean)
