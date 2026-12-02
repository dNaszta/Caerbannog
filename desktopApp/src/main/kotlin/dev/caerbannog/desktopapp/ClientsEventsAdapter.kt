package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsViewModel
import dev.caerbannog.core.topology.TopologyState
import dev.caerbannog.ui.access.ClientsEvents
import dev.caerbannog.ui.access.ClientsQueueOption

/**
 * Maps the Clients tab's events onto the [ClientsViewModel] (the screen itself knows no view model). The view model hops onto its own scope, so every call is safe from the UI thread.
 * No event closes a connection or touches a queue message: the interface has no such method.
 */
class ClientsEventsAdapter(private val viewModel: ClientsViewModel) : ClientsEvents {
    override fun setShown(shown: Boolean) = viewModel.setShown(shown)
    override fun refreshNow() = viewModel.refreshNow()
    override fun retry() = viewModel.retry()
    override fun setUserFilter(text: String) = viewModel.setUserFilter(text)
    override fun toggleUser(user: String) = viewModel.toggleUser(user)
    override fun openConnection(name: String?) = viewModel.openConnection(name)
    override fun chooseQueue(vhost: String, queue: String) = viewModel.chooseQueue(vhost, queue)
    override fun showUsers() = viewModel.showUsers()
}

/**
 * The queues the Clients picker offers: the queues of the virtual host the Topology screen has chosen, from the rows it already loaded (no call of its own). Streams are left out (their
 * clients belong to M10-07). Empty until the Topology screen has read the queues; the picker then has no options.
 */
internal fun clientsQueueOptions(topology: TopologyState): List<ClientsQueueOption> =
    if (topology.vhost.isEmpty()) emptyList()
    else topology.queues.filterNot { it.type.contains("stream", ignoreCase = true) }.map { ClientsQueueOption(topology.vhost, it.name) }
