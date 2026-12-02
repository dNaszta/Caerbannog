package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsQueueLoader
import dev.caerbannog.core.access.ClientsViewModel
import dev.caerbannog.ui.access.ClientsEvents

/**
 * Maps the Clients tab's events onto the [ClientsViewModel] and the [ClientsQueueLoader] (the screen itself knows neither). Both hop onto their own scope, so every call is safe from the UI
 * thread. The loader is triggered here, not by the view model: it reads queue NAMES for the picker only while "One queue or stream" is wanted. No event closes a connection or touches a
 * queue message: the interface has no such method.
 */
class ClientsEventsAdapter(private val viewModel: ClientsViewModel, private val queueLoader: ClientsQueueLoader) : ClientsEvents {
    override fun setShown(shown: Boolean) {
        viewModel.setShown(shown)
        if (!shown) queueLoader.stop()
    }

    override fun refreshNow() {
        viewModel.refreshNow()
        queueLoader.refreshNow()
    }

    override fun retry() = viewModel.retry()
    override fun setUserFilter(text: String) = viewModel.setUserFilter(text)
    override fun toggleUser(user: String) = viewModel.toggleUser(user)
    override fun openConnection(name: String?) = viewModel.openConnection(name)
    override fun queueModeChosen() = queueLoader.open()
    override fun chooseQueue(vhost: String, queue: String) = viewModel.chooseQueue(vhost, queue)

    // COMPILE-ONLY STUB (M10-07 part B step 2): step 3 calls viewModel.chooseStream(vhost, stream).
    override fun chooseStream(vhost: String, stream: String) = Unit

    override fun showUsers() {
        viewModel.showUsers()
        queueLoader.stop()
    }
}
