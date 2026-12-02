package dev.caerbannog.core.access

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-08b step 2 (test developer): `readConnectionPages` on its own, with a plain `fetch` lambda (no gateway, no view model). Red until built (NotImplementedError).
 * The behaviour of the two callers is pinned by the unchanged `ReadConnectionsTest` and `ClientsViewModel*Test`; this file pins the reader's own rules and the order of `onPage` against the stop decision.
 */
class ConnectionPageReaderTest {
    private fun conn(i: Int) = ClientConnection(user = "svc", name = "c$i", vhost = "/")
    private fun page(n: Int, pageCount: Int, total: Int, size: Int = 2, hidden: Int = 0) =
        AccessResult.Loaded(ConnectionPage(items = List(size) { conn(n * 1000 + it) }, page = n, pageCount = pageCount, totalCount = total, hidden = hidden))

    private fun read(r: ConnectionPages): ConnectionsRead = (r as? ConnectionPages.Read)?.read ?: throw AssertionError("expected Read but got $r")

    private class Recorder {
        val asked = mutableListOf<Int>()
        val steps = mutableListOf<List<Int>>() // page, pageCount, itemsSoFar, total, hidden, empty(1/0)
    }

    private suspend fun run(rec: Recorder, fetch: (Int) -> AccessResult<ConnectionPage>?): ConnectionPages =
        readConnectionPages(
            fetch = { p -> rec.asked += p; fetch(p) },
            onPage = { s -> rec.steps += listOf(s.page, s.pageCount, s.items.size, s.total, s.hidden, if (s.pageWasEmpty) 1 else 0) },
        )

    @Test
    fun `page_count comes from page 1 only, later pages cannot change it`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> page(p, pageCount = if (p == 1) 3 else 99, total = 6) })
        assertEquals(listOf(1, 2, 3), rec.asked, "three pages, the pageCount of pages 2 and 3 is ignored")
        assertEquals(6, r.items.size)
        assertFalse(r.cut)
    }

    @Test
    fun `an honest read is not cut and the totals are the broker's`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> page(p, pageCount = 2, total = 4, hidden = p) })
        assertEquals(4, r.total)
        assertEquals(3, r.hidden, "hidden counts of every page are summed (1 + 2)")
        assertFalse(r.cut)
        assertEquals(listOf(1, 2), rec.asked)
    }

    @Test
    fun `an empty broker is one fetch, an empty read, not a cut`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> page(p, pageCount = 1, total = 0, size = 0) })
        assertEquals(listOf(1), rec.asked)
        assertEquals(0, r.items.size)
        assertFalse(r.cut, "page 1 of 1 was empty: nothing was announced beyond it")
    }

    @Test
    fun `an empty page stops the read before the announced page count and is a cut, and onPage still saw that page`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> if (p < 3) page(p, pageCount = 5, total = 10) else page(p, pageCount = 5, total = 10, size = 0) })
        assertEquals(listOf(1, 2, 3), rec.asked, "no page 4")
        assertEquals(4, r.items.size)
        assertTrue(r.cut)
        assertEquals(listOf(3, 5, 4, 10, 0, 1), rec.steps.last(), "onPage ran for the empty page, before the stop: page 3 of 5, 4 items so far, empty")
        assertEquals(3, rec.steps.size)
    }

    @Test
    fun `a broker that announces 100000 pages is read for MAX_PAGES pages, is cut, and onPage ran for the last one`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> page(p, pageCount = 100_000, total = 50_000_000) })
        assertEquals((1..ClientsLimits.MAX_PAGES).toList(), rec.asked)
        assertTrue(r.cut)
        assertEquals(50_000_000, r.total)
        assertEquals(ClientsLimits.MAX_PAGES, rec.steps.size)
        assertEquals(ClientsLimits.MAX_PAGES, rec.steps.last()[0], "onPage ran at page MAX_PAGES before the stop")
    }

    @Test
    fun `exactly MAX_PAGES announced pages are read whole and are not a cut`() = runTest {
        val rec = Recorder()
        val r = read(run(rec) { p -> page(p, pageCount = ClientsLimits.MAX_PAGES, total = 99) })
        assertEquals(ClientsLimits.MAX_PAGES, rec.asked.size)
        assertFalse(r.cut)
    }

    @Test
    fun `a fetch that returns null stops silently and reports Stopped, no half read`() = runTest {
        val rec = Recorder()
        val r = run(rec) { p -> if (p == 2) null else page(p, pageCount = 4, total = 8) }
        assertEquals(ConnectionPages.Stopped, r)
        assertEquals(listOf(1, 2), rec.asked, "nothing after the page that returned null")
        assertEquals(1, rec.steps.size, "onPage did not run for the page that returned null")
    }

    @Test
    fun `the first page that is not Loaded is Failed with that answer, no later page, no onPage for it`() = runTest {
        val rec = Recorder()
        val r = run(rec) { p -> if (p == 3) AccessResult.Unreachable else page(p, pageCount = 5, total = 10) }
        assertEquals(ConnectionPages.Failed(AccessResult.Unreachable), r)
        assertEquals(listOf(1, 2, 3), rec.asked)
        assertEquals(2, rec.steps.size)
    }

    @Test
    fun `every kind of non-Loaded answer comes back unchanged on page 1`() = runTest {
        val answers = listOf(
            AccessResult.NoManagementTag, AccessResult.NotAuthorised, AccessResult.Unreachable, AccessResult.NotFound, AccessResult.NotOffered, AccessResult.Unexpected("HTTP 500"),
        )
        for (answer in answers) {
            val rec = Recorder()
            assertEquals(ConnectionPages.Failed(answer), run(rec) { answer }, "$answer")
            assertEquals(listOf(1), rec.asked)
            assertTrue(rec.steps.isEmpty())
        }
    }

    @Test
    fun `onPage sees the pages as they arrive, in order, with the running totals`() = runTest {
        val rec = Recorder()
        read(run(rec) { p -> page(p, pageCount = 3, total = 6, hidden = 1) })
        assertEquals(listOf(listOf(1, 3, 2, 6, 1, 0), listOf(2, 3, 4, 6, 2, 0), listOf(3, 3, 6, 6, 3, 0)), rec.steps)
    }

    @Test
    fun `the Read carries the items in the broker's order`() = runTest {
        val r = read(run(Recorder()) { p -> page(p, pageCount = 2, total = 4) })
        assertEquals(listOf("c1000", "c1001", "c2000", "c2001"), r.items.map { it.name })
    }

    @Test
    fun `cancellation inside onPage or fetch is not caught by the reader`() = runTest {
        assertFailsWith<CancellationException> {
            readConnectionPages(fetch = { p -> page(p, pageCount = 3, total = 6) }, onPage = { throw CancellationException("cancelled between pages") })
        }
        var asked = 0
        assertFailsWith<CancellationException> {
            readConnectionPages(fetch = { p -> asked++; if (p == 2) throw CancellationException("cancelled") else page(p, pageCount = 3, total = 6) })
        }
        assertEquals(2, asked)
    }
}
