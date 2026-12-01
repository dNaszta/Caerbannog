package dev.caerbannog.desktopapp

import dev.caerbannog.core.access.SignInViewModel
import dev.caerbannog.ui.access.SignInEvents

/**
 * M10-05 part 2 (COMPILE-ONLY STUB by the test developer: does nothing; the senior developer maps the three events onto the view model, like `PermissionsEventsAdapter`).
 */
class SignInEventsAdapter(private val viewModel: SignInViewModel) : SignInEvents {
    override fun setShown(shown: Boolean) = Unit
    override fun refreshNow() = Unit
    override fun retry() = Unit
}
