package dev.caerbannog.core.access

import dev.caerbannog.core.connections.Harness
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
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
 * M10-07 part A step 2 (test developer): the picker offers streams too (brief finding 3). Same rules as the queues of [ClientsQueueLoaderTest]: lazy, once on `open()`, again on `refreshNow()`,
 * never polled, own virtual host, at most 10 pages, any failure gives an empty list. Streams are read with the existing read-only `src.catalog.listStreams(...)` (page size 500); queues with
 * `src.topology.queues(...)` as before. Red until step 3 (today the loader reads queues only).
 *
 * Contract decided here: one list, sorted TOGETHER by name (case-sensitive, as the broker sorts); [ClientsQueueChoice.kind] says Queue or Stream; a super stream partition is an ordinary stream
 * and is its own entry, the super stream name itself is not an entry (it is not a stream); a failed page of EITHER read makes the whole list empty (no half list).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClientsQueueLoaderStreamsTest {
    private class World(val test: TestScope, vhost: String = "/orders") {
        val h = Harness()
        val topology = h.gateway.topologyOf("prod-eu")
        val streams = h.gateway.catalogOf("prod-eu")
        val profile = h.prod.copy(virtualHost = vhost)

        // The topology fake answers NotFound for a virtual host nobody declared (a real broker answers an empty list), which would empty a streams-only picker. Fixture only, no assertion changes.
        init {
            topology.declareVhost(vhost)
        }
        val loader = ClientsQueueLoader(h.active, test.backgroundScope)
        val options: List<ClientsQueueChoice> get() = loader.options.value

        fun queue(name: String, vhost: String = profile.virtualHost) {
            topology.addQueue(QueueRow(name, vhost, "quorum", 0, 0, 0, null, emptyList(), emptyList(), null, "running"))
        }

        fun stream(name: String, vhost: String = profile.virtualHost) {
            streams.addStream(FakeStreamCatalog.stream(name, vhost))
        }

        suspend fun connect() {
            h.active.connect(profile)
            settle()
        }

        fun settle() = test.runCurrent()

        fun streamCalls(): Int = streams.calls.count { it == "listStreams" }
    }

    @Test
    fun `open offers the streams of the own virtual host next to the queues, each with its kind, sorted together by name`() = runTest {
        val w = World(this)
        w.queue("orders"); w.queue("billing"); w.stream("events"); w.stream("Audit"); w.stream("elsewhere", vhost = "/billing")
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(
            listOf(
                ClientsQueueChoice("/orders", "Audit", ClientsTargetKind.Stream),
                ClientsQueueChoice("/orders", "billing", ClientsTargetKind.Queue),
                ClientsQueueChoice("/orders", "events", ClientsTargetKind.Stream),
                ClientsQueueChoice("/orders", "orders", ClientsTargetKind.Queue),
            ),
            w.options,
        )
    }

    @Test
    fun `every partition of a super stream is its own entry and the super stream name is none`() = runTest {
        val w = World(this)
        w.stream("regions-0"); w.stream("regions-1"); w.stream("regions-2")
        w.streams.superStream("regions", listOf("regions-0", "regions-1", "regions-2"), vhost = "/orders")
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(listOf("regions-0", "regions-1", "regions-2"), w.options.map { it.name })
        assertTrue(w.options.all { it.kind == ClientsTargetKind.Stream })
    }

    @Test
    fun `the default kind is Queue so existing call sites compile and mean what they did`() {
        assertEquals(ClientsTargetKind.Queue, ClientsQueueChoice("/", "q").kind)
    }

    @Test
    fun `nothing is read before open, the manual refresh re-reads the streams, stop ends it, and time reads nothing`() = runTest {
        val w = World(this)
        w.stream("events")
        w.connect()
        advanceTimeBy(600_000)
        w.settle()
        assertEquals(0, w.streamCalls(), "lazy, never polled")
        w.loader.open()
        w.settle()
        assertEquals(1, w.streamCalls())
        w.stream("fresh")
        w.loader.refreshNow()
        w.settle()
        assertEquals(2, w.streamCalls())
        assertEquals(listOf("events", "fresh"), w.options.map { it.name })
        w.loader.stop()
        w.settle()
        w.loader.refreshNow()
        advanceTimeBy(600_000)
        w.settle()
        assertEquals(2, w.streamCalls(), "after stop the refresh does nothing")
    }

    @Test
    fun `at most 10 pages of streams are read`() = runTest {
        val w = World(this)
        repeat(5_500) { w.stream("s-%05d".format(it)) }
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(ClientsQueueLoader.MAX_PAGES, w.streamCalls())
        assertEquals(5_000, w.options.size)
    }

    @Test
    fun `a failed stream page makes the whole list empty, queues included, and no text`() = runTest {
        val w = World(this)
        w.queue("orders"); w.stream("events")
        w.streams.failListPage(1, CatalogResult.Unexpected)
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(emptyList(), w.options, "no half list")
    }

    @Test
    fun `a different connection clears the streams too`() = runTest {
        val w = World(this)
        w.stream("events")
        w.connect()
        w.loader.open()
        w.settle()
        assertEquals(1, w.options.size)
        w.h.active.disconnect()
        w.settle()
        assertEquals(emptyList(), w.options)
    }
}
