package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsViewModel
import dev.caerbannog.core.access.ClientsQueueLoader
import dev.caerbannog.ui.access.ClientsEvents

/**
 * Maps the Clients tab's events onto the [ClientsViewModel] (the screen itself knows no view model). The view model hops onto its own scope, so every call is safe from the UI thread.
 * No event closes a connection or touches a queue message: the interface has no such method.
 */
class ClientsEventsAdapter(private val viewModel: ClientsViewModel, @Suppress("unused") private val queues: ClientsQueueLoader) : ClientsEvents {
    override fun setShown(shown: Boolean) = viewModel.setShown(shown)
    override fun refreshNow() = viewModel.refreshNow()
    override fun retry() = viewModel.retry()
    override fun setUserFilter(text: String) = viewModel.setUserFilter(text)
    override fun toggleUser(user: String) = viewModel.toggleUser(user)
    override fun openConnection(name: String?) = viewModel.openConnection(name)
    override fun chooseQueue(vhost: String, queue: String) = viewModel.chooseQueue(vhost, queue)
    override fun showUsers() = viewModel.showUsers()

    // COMPILE-ONLY STUB (M10-06 part B step 2): step 3 calls queues.open() here, queues.stop() in showUsers and setShown(false), queues.refreshNow() in refreshNow.
    override fun queueModeChosen() = Unit
}

