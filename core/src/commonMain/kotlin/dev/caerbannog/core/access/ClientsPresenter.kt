package dev.caerbannog.core.access

/**
 * M10-06 contract (test developer, COMPILE-ONLY STUB: every function throws until step 3). The pure mapping of the read lists to what the Clients tab shows
 * (no coroutines, no gateway). Rules are in the brief and `ClientsPresenterTest`.
 */
object ClientsPresenter {
    /**
     * Groups [connections] by the user the broker reports (the name is never made from anything else). Order: more connections first, equal counts by user name
     * (case-insensitive, then as written). [userFilter]: case-insensitive substring of the user name; blank keeps all. A group is [UserGroupView.expanded] when its user is in
     * [expanded] and then carries its rows in the broker's order; [opened] (a connection name) gets its [ConnectionRowView.details]. Counts: connections, the sum of `channels`,
     * and the consumers of the user in [consumers]. Nothing is dropped by the filter except whole groups.
     */
    fun groups(connections: List<ClientConnection>, consumers: List<QueueConsumer>, userFilter: String, expanded: Set<String>, opened: String?): List<UserGroupView> =
        TODO("M10-06 step 3")

    /** The consumers of the queue [queue] in the virtual host [vhost] (both must match), user filter as in [groups], broker order kept, with [ClientsTexts.ACTIVE] / [ClientsTexts.NOT_ACTIVE]. */
    fun consumerRows(consumers: List<QueueConsumer>, vhost: String, queue: String, userFilter: String): List<ConsumerRowView> = TODO("M10-06 step 3")

    /** The details of one connection: `product`, `version`, `platform`, `connection_name` in that order, only those that exist. */
    fun details(connection: ClientConnection): List<DetailLine> = TODO("M10-06 step 3")

    /** "Java client 5.20 (Linux)": product, then version, then (platform); only the parts that exist; [ClientsTexts.UNKNOWN_CLIENT] without a product. */
    fun clientText(connection: ClientConnection): String = TODO("M10-06 step 3")

    /** The publishers of a queue: [QueuePublishers.Told] becomes rows with the indirect note, [QueuePublishers.PublishersUnknown] the unknown text. The user filter applies to the rows. A [QueuePublishers.Told.cut] adds [ClientsTexts.PUBLISHERS_CUT] as `cutNote`. */
    fun publishers(answer: QueuePublishers, userFilter: String): PublishersView = TODO("M10-06 step 3")
}
