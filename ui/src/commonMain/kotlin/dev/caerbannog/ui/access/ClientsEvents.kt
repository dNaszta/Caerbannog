package dev.caerbannog.ui.access

import dev.caerbannog.core.access.ClientsTargetKind

/**
 * M10-06 part B contract (test developer; compile-only stubs, behaviour in step 3): events out of the Clients tab. Asynchronous in the view model; read the result from the state.
 * There is no method that closes a connection, reads a queue message or changes anything on the broker, on purpose (`ClientsTabUiTest` and the scenario "No control closes a connection
 * or reads a queue message" check the interface). [setShown] is true when the tab enters the composition (it is selected) and false when it leaves (D3).
 */
interface ClientsEvents {
    fun setShown(shown: Boolean)

    fun refreshNow()

    fun retry()

    /** The text of the filter field (local, case-insensitive substring of the user name). */
    fun setUserFilter(text: String)

    /** A user row was clicked: expand or collapse it. */
    fun toggleUser(user: String)

    /** A connection row was clicked: open its details (the broker name of the connection); null closes. */
    fun openConnection(name: String?)

    /** A queue was chosen in the picker of the "One queue or stream" mode. */
    fun chooseQueue(vhost: String, queue: String)

    /** M10-07 part B: a STREAM was chosen in the picker (the host calls `ClientsViewModel.chooseStream`). The only new event; nothing closes, gets, consumes, acknowledges or purges. */
    fun chooseStream(vhost: String, stream: String)

    /** The "By user" mode was chosen. */
    fun showUsers()

    /** The "One queue or stream" mode was chosen (the chip was clicked, before any queue is): the host reads the queue names for the picker now (ruling M10-06 part B: the Clients tab reads them itself). */
    fun queueModeChosen()
}

/** The events of a screen that has no Clients view model (the default; a test of another tab). */
object NoClientsEvents : ClientsEvents {
    override fun setShown(shown: Boolean) = Unit

    override fun refreshNow() = Unit

    override fun retry() = Unit

    override fun setUserFilter(text: String) = Unit

    override fun toggleUser(user: String) = Unit

    override fun openConnection(name: String?) = Unit

    override fun chooseQueue(vhost: String, queue: String) = Unit

    override fun chooseStream(vhost: String, stream: String) = Unit

    override fun showUsers() = Unit

    override fun queueModeChosen() = Unit
}

/**
 * One queue or stream the picker of the Clients tab offers (the host fills the list from what the Clients queue loader read; the Clients view model does not list them). M10-07 part B: [kind]
 * says queue or stream (a stream entry also carries the tag `clientsOptionStream:<vhost>:<name>` and the stream icon); the default Queue keeps every call site.
 */
data class ClientsQueueOption(val vhost: String, val name: String, val kind: ClientsTargetKind = ClientsTargetKind.Queue)
