package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.SignInViewModel
import dev.caerbannog.ui.access.SignInEvents

/**
 * Maps the Sign-in tab's events onto the [SignInViewModel] (the screen itself knows no view model). The view model hops onto its own scope, so every call is
 * safe from the UI thread. No event changes anything on the broker.
 */
class SignInEventsAdapter(private val viewModel: SignInViewModel) : SignInEvents {
    override fun setShown(shown: Boolean) = viewModel.setShown(shown)
    override fun refreshNow() = viewModel.refreshNow()
    override fun retry() = viewModel.retry()
}
