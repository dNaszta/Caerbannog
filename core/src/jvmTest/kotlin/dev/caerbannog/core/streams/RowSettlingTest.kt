package dev.caerbannog.core.streams

import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * M10-07 part A step 2 (test developer): the settling rule of a stream row is ONE function, shared by the stream screen and the Clients tab (brief finding 5). `isSettling()` is `internal`
 * (it was `private`): this test only compiles from this module and pins the rule. Green on the promotion; the Clients tab using it is pinned by `ClientsViewModelStreamTest` and `ClientsPresenterStreamTest`.
 */
class RowSettlingTest {
    @Test
    fun `a publisher is settling exactly when its connection name is empty`() {
        assertEquals(true, FakeStreamCatalog.publisher("p", connectionName = "").isSettling())
        assertEquals(false, FakeStreamCatalog.publisher("p", connectionName = "10.0.4.21:51234 -> 10.0.0.1:5552", user = null).isSettling(), "a missing user is not settling")
    }

    @Test
    fun `a consumer is settling when its connection name is empty or the broker sent no lag`() {
        assertEquals(true, FakeStreamCatalog.consumer("c", offset = 1, lastOffset = 2, connectionName = "").isSettling())
        assertEquals(true, FakeStreamCatalog.consumer("c", offset = 1, lastOffset = 2, offsetLag = null).isSettling())
        assertEquals(false, FakeStreamCatalog.consumer("c", offset = 1, lastOffset = 2, user = null).isSettling())
    }
}
