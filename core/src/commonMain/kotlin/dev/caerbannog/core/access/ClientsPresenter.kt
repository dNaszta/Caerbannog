package dev.caerbannog.core.access

/**
 * The pure mapping of the read lists to what the Clients tab shows (no coroutines, no gateway). Rules are in the brief and `ClientsPresenterTest`.
 * Every text it handles has already passed `SecretGuard` at the gateway boundary; the presenter only arranges and counts.
 */
object ClientsPresenter {
    /**
     * Groups [connections] by the user the broker reports (the name is never made from anything else). Order: more connections first, equal counts by user name
     * (case-insensitive, then as written). [userFilter]: case-insensitive substring of the user name; blank keeps all. A group is [UserGroupView.expanded] when its user is in
     * [expanded] and then carries its rows in the broker's order; [opened] (a connection name) gets its [ConnectionRowView.details]. Counts: connections, the sum of `channels`,
     * and the consumers of the user in [consumers]. Nothing is dropped by the filter except whole groups.
     */
    fun groups(connections: List<ClientConnection>, consumers: List<QueueConsumer>, userFilter: String, expanded: Set<String>, opened: String?): List<UserGroupView> {
        val consumersOf: Map<String, Int> = consumers.groupingBy { it.user }.eachCount()
        return connections.groupBy { it.user }
            .filterKeys { matches(it, userFilter) }
            .map { (user, own) ->
                val isOpen = user in expanded
                UserGroupView(
                    user = user,
                    connections = own.size,
                    channels = own.sumOf { it.channels },
                    consumers = consumersOf[user] ?: 0,
                    expanded = isOpen,
                    rows = if (isOpen) own.map { row(it, opened) } else emptyList(),
                )
            }
            .sortedWith(compareByDescending<UserGroupView> { it.connections }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.user }.thenBy { it.user })
    }

    /** The consumers of the queue [queue] in the virtual host [vhost] (both must match), user filter as in [groups], broker order kept, with [ClientsTexts.ACTIVE] / [ClientsTexts.NOT_ACTIVE]. */
    fun consumerRows(consumers: List<QueueConsumer>, vhost: String, queue: String, userFilter: String): List<ConsumerRowView> =
        consumers
            .filter { it.vhost == vhost && it.queue == queue && matches(it.user, userFilter) }
            .map {
                ConsumerRowView(
                    consumerTag = it.consumerTag, user = it.user, connection = it.connection, channel = it.channel, active = it.active,
                    status = if (it.active) ClientsTexts.ACTIVE else ClientsTexts.NOT_ACTIVE,
                )
            }

    /** The details of one connection: `product`, `version`, `platform`, `connection_name` in that order, only those that exist. */
    fun details(connection: ClientConnection): List<DetailLine> = listOfNotNull(
        connection.product?.let { DetailLine("product", it) },
        connection.version?.let { DetailLine("version", it) },
        connection.platform?.let { DetailLine("platform", it) },
        connection.connectionName?.let { DetailLine("connection_name", it) },
    )

    /** "Java client 5.20 (Linux)": product, then version, then (platform); only the parts that exist; [ClientsTexts.UNKNOWN_CLIENT] without a product. */
    fun clientText(connection: ClientConnection): String {
        val product = connection.product ?: return ClientsTexts.UNKNOWN_CLIENT
        return listOfNotNull(product, connection.version, connection.platform?.let { "($it)" }).joinToString(" ")
    }

    /** The publishers of a queue: [QueuePublishers.Told] becomes rows with the indirect note, [QueuePublishers.PublishersUnknown] the unknown text. The user filter applies to the rows. A [QueuePublishers.Told.cut] adds [ClientsTexts.PUBLISHERS_CUT] as `cutNote`. */
    fun publishers(answer: QueuePublishers, userFilter: String): PublishersView = when (answer) {
        QueuePublishers.PublishersUnknown -> PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN)
        is QueuePublishers.Told -> PublishersView.Told(
            rows = answer.rows.filter { matches(it.user, userFilter) }.map { PublisherRowView(it.user, it.exchange, it.routesTo) },
            note = ClientsTexts.PUBLISHERS_INDIRECT_NOTE,
            cutNote = if (answer.cut) ClientsTexts.PUBLISHERS_CUT else null,
        )
    }

    /**
     * M10-07 (STUB): the MQTT clients among [connections] (protocol starts with `MQTT`, case-insensitive), the user filter applied (case-insensitive substring of the user, blank keeps all),
     * sorted by user then label (case-insensitive, then as written). Label: the client id, else the socket name.
     */
    fun mqttClients(connections: List<ClientConnection>, userFilter: String): List<MqttClientView> = emptyList()

    /**
     * M10-07 (STUB): the rows of a stream as display text. Rows keep the broker's order. The user filter (case-insensitive substring of the RAW user) applies to publishers and consumers;
     * a SETTLED row without a user is dropped by a non-blank filter (it cannot match); a SETTLING row stays (its user is not known yet, it is shown as updating, no extra text). Settling rows use the shared `isSettling()` of the stream screen.
     */
    fun streamRows(read: StreamClientsRead.Rows, userFilter: String): StreamClientsView.Rows = StreamClientsView.Rows(emptyList(), emptyList())

    private fun row(connection: ClientConnection, opened: String?): ConnectionRowView = ConnectionRowView(
        connection = connection,
        label = connection.connectionName ?: ClientsTexts.NO_NAME,
        client = clientText(connection),
        details = if (connection.name == opened) details(connection) else null,
    )

    private fun matches(user: String, filter: String): Boolean = filter.isBlank() || user.contains(filter.trim(), ignoreCase = true)
}
