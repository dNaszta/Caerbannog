package dev.caerbannog.core.access

import dev.caerbannog.core.connections.Harness
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.topology.QueueRow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M10-06 part B step 2 (test developer): the loader of the queue picker (ruling of the architect: the Clients tab reads the queue names itself through `src.topology.queues(vhost, page)`).
 * Fake topology catalog of core-testing, virtual time. Red until [ClientsQueueLoader] is built (today a stub that reads nothing). The contract is the class comment of the loader.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClientsQueueLoaderTest {
    private class World(val test: TestScope, vhost: String = "/orders") {
        val h = Harness()
        val catalog = h.gateway.topologyOf("prod-eu")
        val profile = h.prod.copy(virtualHost = vhost)
        val loader = ClientsQueueLoader(h.active, test.backgroundScope)
        val options: List<ClientsQueueChoice> get() = loader.options.value

        fun queue(name: String, vhost: String = profile.virtualHost) {
            catalog.addQueue(QueueRow(name, vhost, "quorum", 0, 0, 0, null, emptyList(), emptyList(), null, "running"))
        }

        suspend fun connect() {
            h.active.connect(profile)
            settle()
        }

        fun settle() = test.runCurrent()

        fun queueCalls(): List<String> = synchronized(catalog.requests) { catalog.requests.filter { it.startsWith("queues") } }
    }

    @Test
    fun `nothing is read before it is asked, not at connect and not with time`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        advanceTimeBy(600_000)
        w.settle()
        assertEquals(emptyList(), w.queueCalls())
        assertEquals(emptyList(), w.options)
    }

    @Test
    fun `open reads the queues of the connection's own virtual host, sorted by name, streams left out, other virtual hosts left out`() = runTest {
        val w = World(this)
        w.queue("orders"); w.queue("billing"); w.queue("Zed"); w.queue("other-host", vhost = "/billing")
        w.catalog.addStream("events", vhost = "/orders")
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(listOf("Zed", "billing", "orders"), w.options.map { it.name }, "sorted by name as the broker sorts, no stream, no other virtual host")
        assertTrue(w.options.all { it.vhost == "/orders" })
        assertEquals(listOf("queues /orders|1"), w.queueCalls(), "the vhost of the held connection, page 1")
    }

    @Test
    fun `pages are read until the broker's page count and joined in order`() = runTest {
        val w = World(this)
        repeat(1200) { w.queue("q-%04d".format(it)) } // 3 pages of 500
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(listOf("queues /orders|1", "queues /orders|2", "queues /orders|3"), w.queueCalls())
        assertEquals(1200, w.options.size)
        assertEquals((0 until 1200).map { "q-%04d".format(it) }, w.options.map { it.name })
    }

    @Test
    fun `at most 10 pages are read, 5000 queues`() = runTest {
        val w = World(this)
        repeat(5_500) { w.queue("q-%05d".format(it)) } // 11 pages
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(ClientsQueueLoader.MAX_PAGES, 10)
        assertEquals((1..10).map { "queues /orders|$it" }, w.queueCalls(), "page 11 is not asked")
        assertEquals(5_000, w.options.size)
    }

    @Test
    fun `a failed read gives an empty list, never a partial one, and nothing else is told`() = runTest {
        val w = World(this)
        repeat(1200) { w.queue("q-%04d".format(it)) }
        w.catalog.failQueuePage(2, CatalogResult.Unexpected)
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(listOf("queues /orders|1", "queues /orders|2"), w.queueCalls(), "the read went as far as the failing page")
        assertEquals(emptyList(), w.options)
        for (answer in listOf(CatalogResult.NotAuthorised, CatalogResult.Unreachable, CatalogResult.NotFound)) {
            val x = World(this)
            x.queue("orders")
            x.catalog.failQueuePage(1, answer)
            x.connect()
            x.loader.open()
            x.settle()
            assertEquals(1, x.queueCalls().size, "answer $answer was asked")
            assertEquals(emptyList(), x.options, "answer $answer")
        }
    }

    @Test
    fun `refresh re-reads only after open, and never after stop`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        w.loader.refreshNow()
        w.settle()
        assertEquals(emptyList(), w.queueCalls(), "refresh before the mode was chosen reads nothing")
        w.loader.open()
        w.settle()
        assertEquals(1, w.queueCalls().size)
        w.queue("billing")
        w.loader.refreshNow()
        w.settle()
        assertEquals(2, w.queueCalls().size, "refresh re-reads once the picker was wanted")
        assertEquals(listOf("billing", "orders"), w.options.map { it.name })
        w.loader.stop()
        w.loader.refreshNow()
        w.settle()
        assertEquals(2, w.queueCalls().size, "after stop a refresh reads nothing")
        assertEquals(2, w.options.size, "the options already read stay")
        w.loader.open()
        w.settle()
        assertEquals(3, w.queueCalls().size, "open wants it again")
    }

    @Test
    fun `it is never polled, whatever time passes`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        w.loader.open()
        w.settle()
        advanceTimeBy(3_600_000)
        w.settle()
        assertEquals(1, w.queueCalls().size)
    }

    @Test
    fun `stop cancels a read that is still running and its late answer is dropped`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        val gate = w.catalog.holdNext("queues")
        w.loader.open()
        w.settle()
        w.loader.stop()
        w.settle()
        gate.release()
        w.settle()
        assertEquals(emptyList(), w.options)
    }

    @Test
    fun `open without a connection reads nothing, and a disconnect clears the options`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.loader.open()
        w.settle()
        assertEquals(emptyList(), w.queueCalls())
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(1, w.options.size)
        w.h.active.disconnect()
        w.settle()
        assertEquals(emptyList(), w.options, "the picker never offers the queues of a broker that is no longer held")
    }

    @Test
    fun `a disconnect while a read is running drops its late answer, the picker stays empty`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        val gate = w.catalog.holdNext("queues")
        w.loader.open()
        w.settle()
        w.h.active.disconnect()
        w.settle()
        gate.release()
        w.settle()
        assertEquals(emptyList(), w.options, "a late answer of a broker that is no longer held must not fill the picker")
        w.loader.refreshNow()
        w.settle()
        assertEquals(emptyList(), w.options, "the wish ends with the connection: a refresh without a new choice reads nothing")
    }

    @Test
    fun `after close nothing is read`() = runTest {
        val w = World(this)
        w.queue("orders")
        w.connect()
        w.loader.close()
        w.loader.open()
        w.loader.refreshNow()
        w.settle()
        assertEquals(emptyList(), w.queueCalls())
    }
}
