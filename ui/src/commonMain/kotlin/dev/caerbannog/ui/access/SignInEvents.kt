package dev.caerbannog.ui.access

/**
 * M10-05: events out of the Sign-in tab (contract by the test developer). Asynchronous in the view model; read the result from the state. There is no method that
 * changes anything on the broker, on purpose. [setShown] is true when the tab enters the composition (it is selected) and false when it leaves (another tab is
 * selected or the screen is left): the view model reads only while the tab is shown (D3).
 */
interface SignInEvents {
    fun setShown(shown: Boolean)

    fun refreshNow()

    fun retry()
}

/** The events of a screen that has no Sign-in view model (the default; a test of another tab). */
object NoSignInEvents : SignInEvents {
    override fun setShown(shown: Boolean) = Unit

    override fun refreshNow() = Unit

    override fun retry() = Unit
}
