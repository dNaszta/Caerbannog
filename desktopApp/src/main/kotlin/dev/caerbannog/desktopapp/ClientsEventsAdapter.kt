package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.ClientsViewModel
import dev.caerbannog.ui.access.ClientsEvents

/**
 * M10-06 part B contract (test developer, COMPILE-ONLY STUB: every method does nothing until step 3). Maps the Clients tab's events onto the [ClientsViewModel] (the screen itself knows no view
 * model). The view model hops onto its own scope, so every call is safe from the UI thread. No event changes anything on the broker.
 */
class ClientsEventsAdapter(@Suppress("unused") private val viewModel: ClientsViewModel) : ClientsEvents {
    override fun setShown(shown: Boolean) = Unit
    override fun refreshNow() = Unit
    override fun retry() = Unit
    override fun setUserFilter(text: String) = Unit
    override fun toggleUser(user: String) = Unit
    override fun openConnection(name: String?) = Unit
    override fun chooseQueue(vhost: String, queue: String) = Unit
    override fun showUsers() = Unit
}
