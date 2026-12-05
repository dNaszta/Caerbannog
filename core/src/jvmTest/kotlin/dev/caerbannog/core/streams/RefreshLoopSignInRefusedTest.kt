package dev.caerbannog.core.streams

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.connections.Harness
import dev.caerbannog.core.connections.LinkState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * M10-10 part 2 step 2b, p2-2: the two choke points. `RefreshLoop.ask` (stream, topology) and `askAccess` (the Access tabs) hand a typed SignInRefused to
 * `ActiveConnection.signInRefused` and drop the result (null), exactly like Unreachable and TokenExpired. Every other failure still returns to the caller.
 */
class RefreshLoopSignInRefusedTest {
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    private fun loop(h: Harness, scope: kotlinx.coroutines.CoroutineScope) =
        RefreshLoop(scope, h.active, { src -> h.active.source === src }, { RefreshInterval.Off }, { })

    @Test
    fun `ask with CatalogResult SignInRefused moves the link to Failed Sign-in refused and returns null`() = runTest {
        val h = Harness()
        h.gateway.setHeldSecret("uat-eu", token)
        h.active.connect(h.uat)
        val src = h.active.source!!

        val answer = loop(h, backgroundScope).ask(src) { CatalogResult.SignInRefused }

        assertNull(answer, "the result is dropped, the link carries the news")
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
        assertEquals(1, h.gateway.everOpened.single().closeCalls)
    }

    @Test
    fun `ask with CatalogResult SignInRefused and a plain held secret says Credentials were refused`() = runTest {
        val h = Harness()
        h.active.connect(h.uat)

        loop(h, backgroundScope).ask(h.active.source!!) { CatalogResult.SignInRefused }

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), h.active.state.value)
    }

    @Test
    fun `ask still hands NotAuthorised back to the caller and leaves the link alone`() = runTest {
        val h = Harness()
        h.active.connect(h.uat)

        val answer = loop(h, backgroundScope).ask(h.active.source!!) { CatalogResult.NotAuthorised }

        assertEquals(CatalogResult.NotAuthorised, answer)
        assertEquals(LinkState.Connected("uat-eu"), h.active.state.value)
    }

    @Test
    fun `ask from a superseded source changes nothing`() = runTest {
        val h = Harness()
        h.active.connect(h.uat)
        val old = h.active.source!!
        h.active.connect(h.prod)

        assertNull(loop(h, backgroundScope).ask(old) { CatalogResult.SignInRefused })

        assertEquals(LinkState.Connected("prod-eu"), h.active.state.value)
    }

    @Test
    fun `askAccess with AccessResult SignInRefused moves the link to Failed and returns null`() = runTest {
        val h = Harness()
        h.gateway.setHeldSecret("uat-eu", token)
        h.active.connect(h.uat)
        val src = h.active.source!!
        var notOffered = 0

        val answer = dev.caerbannog.core.access.askAccess(loop(h, backgroundScope), h.active, src, { notOffered++ }) { AccessResult.SignInRefused }

        assertNull(answer)
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
        assertEquals(0, notOffered)
    }

    @Test
    fun `askAccess keeps NotAuthorised, NoManagementTag and NotFound as answers of the tab`() = runTest {
        val h = Harness()
        h.active.connect(h.uat)
        val src = h.active.source!!
        val l = loop(h, backgroundScope)

        listOf(AccessResult.NotAuthorised, AccessResult.NoManagementTag, AccessResult.NotFound).forEach { given ->
            assertEquals(given, dev.caerbannog.core.access.askAccess(l, h.active, src, { }) { given })
        }
        assertEquals(LinkState.Connected("uat-eu"), h.active.state.value, "a missing permission is not a refused sign-in")
    }
}
