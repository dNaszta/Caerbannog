package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.access.fakes.HostileValues
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * M10-08 part B step 2: `readConnections`, the small core copy of the page loop of `ClientsViewModel` (brief "Scope": copied, pinned by a test to the SAME constants and rules).
 * Red until it is built (NotImplementedError). The parity tests run the real view model on the same fake and compare the page reads.
 */
class ReadConnectionsTest {
    private fun FakeAccessGateway.pages(): List<String> = synchronized(requests) { requests.filter { it.startsWith("connections:") } }

    private fun loaded(r: AccessResult<ConnectionsRead>): ConnectionsRead = (r as? AccessResult.Loaded)?.value ?: throw AssertionError("expected Loaded but got $r")

    @Test
    fun `2300 connections are exactly 5 page reads, pages 1 to 5 in order, nothing else`() = runTest {
        val fake = FakeAccessGateway()
        fake.addConnections("svc-a", 1200); fake.addConnections("svc-b", 800); fake.addConnections("svc-c", 300)
        val read = loaded(readConnections(fake))
        assertEquals(listOf("connections:1", "connections:2", "connections:3", "connections:4", "connections:5"), synchronized(fake.requests) { fake.requests.toList() })
        assertEquals(2300, read.items.size)
        assertEquals(2300, read.total)
        assertFalse(read.cut)
        assertEquals(0, read.hidden)
        assertEquals(1200, read.items.count { it.user == "svc-a" })
    }

    @Test
    fun `an empty broker is one read and an empty list, not a cut`() = runTest {
        val fake = FakeAccessGateway()
        val read = loaded(readConnections(fake))
        assertEquals(listOf("connections:1"), fake.pages())
        assertEquals(0, read.items.size)
        assertEquals(0, read.total)
        assertFalse(read.cut)
    }

    @Test
    fun `exactly 500 connections are one page, 501 are two`() = runTest {
        val one = FakeAccessGateway().apply { addConnections("svc", ClientsLimits.PAGE_SIZE) }
        assertEquals(500, loaded(readConnections(one)).items.size)
        assertEquals(1, one.pages().size)
        val two = FakeAccessGateway().apply { addConnections("svc", ClientsLimits.PAGE_SIZE + 1) }
        assertEquals(501, loaded(readConnections(two)).items.size)
        assertEquals(2, two.pages().size)
    }

    @Test
    fun `a broker that reports 100000 pages is read for MAX_PAGES pages and the read says it was cut`() = runTest {
        val fake = FakeAccessGateway().apply { addConnections("svc-bulk", 500); reportedPageCount = 100_000; reportedTotal = 50_000_000 }
        val read = loaded(readConnections(fake))
        assertEquals(ClientsLimits.MAX_PAGES, fake.pages().size, "the loop is bounded by MAX_PAGES")
        assertTrue(read.cut)
        assertEquals(50_000_000, read.total, "the total is the broker's, the cut flag says it was not all read")
        assertEquals(ClientsLimits.MAX_PAGES * ClientsLimits.PAGE_SIZE, read.items.size)
    }

    @Test
    fun `an empty page ends the read before the announced page count and is a cut`() = runTest {
        val fake = FakeAccessGateway().apply { addConnections("svc-bulk", 500); reportedPageCount = 5; reportedTotal = 2_500; emptyFromPage = 3 }
        val read = loaded(readConnections(fake))
        assertEquals(listOf("connections:1", "connections:2", "connections:3"), fake.pages(), "page 3 was empty: no page 4")
        assertEquals(1_000, read.items.size)
        assertTrue(read.cut)
    }

    @Test
    fun `a page that fails makes the whole read that result, never a half list`() = runTest {
        val gone = FakeAccessGateway().apply { addConnections("svc", 1200); unreachableAtConnectionsPage = 3 }
        assertIs<AccessResult.Unreachable>(readConnections(gone))
        assertEquals(listOf("connections:1", "connections:2", "connections:3"), gone.pages(), "no page after the failed one")
        val broken = FakeAccessGateway().apply { addConnections("svc", 3); connectionsFailure = AccessResult.Unexpected("HTTP 500") }
        assertEquals(AccessResult.Unexpected("HTTP 500"), readConnections(broken))
        val refused = FakeAccessGateway().apply { addConnections("svc", 3); refusesSignIn = true }
        assertIs<AccessResult.NotAuthorised>(readConnections(refused))
        val locked = FakeAccessGateway().apply { addConnections("svc", 3); hasManagementTag = false }
        assertIs<AccessResult.NoManagementTag>(readConnections(locked))
        val threeX = FakeAccessGateway().apply { notOffered = true }
        assertIs<AccessResult.NotOffered>(readConnections(threeX))
        assertEquals(0, threeX.pages().size, "a 3.x broker is sent nothing (the fake logs requests sent, as the real gateway)")
    }

    @Test
    fun `the hidden counts of every page are summed`() = runTest {
        val fake = FakeAccessGateway()
        fake.addConnections("svc", 600)
        fake.addConnection("svc", clientProperties = mapOf("connection_name" to HostileValues.JWT.value))
        fake.addConnection("svc", clientProperties = mapOf("connection_name" to HostileValues.URI_WITH_CREDENTIALS.value))
        val read = loaded(readConnections(fake))
        assertEquals(2, read.hidden)
        assertTrue(read.items.none { it.connectionName?.contains(HostileValues.JWT.fragment) == true || it.connectionName?.contains("hunter2") == true })
    }

    @Test
    fun `it reads like the Clients view model on a lying broker (same MAX_PAGES, same stop on an empty page)`() = runTest {
        val rig = ClientsHarness(this)
        rig.access.addConnections("svc-bulk", 500)
        rig.access.reportedPageCount = 100_000
        rig.access.reportedTotal = 50_000_000
        rig.open()
        val vmPages = rig.count("connections")

        val mine = FakeAccessGateway().apply { addConnections("svc-bulk", 500); reportedPageCount = 100_000; reportedTotal = 50_000_000 }
        readConnections(mine)
        assertEquals(vmPages, mine.pages().size, "the tool read and the tab read must stop at the same page")
        assertEquals(ClientsLimits.MAX_PAGES, vmPages)
    }

    @Test
    fun `it reads like the Clients view model on a broker whose page count is wrong`() = runTest {
        val rig = ClientsHarness(this)
        rig.access.addConnections("svc-bulk", 500)
        rig.access.reportedPageCount = 5; rig.access.reportedTotal = 2_500; rig.access.emptyFromPage = 3
        rig.open()
        val vmPages = rig.requests().filter { it.startsWith("connections:") }

        val mine = FakeAccessGateway().apply { addConnections("svc-bulk", 500); reportedPageCount = 5; reportedTotal = 2_500; emptyFromPage = 3 }
        readConnections(mine)
        assertEquals(vmPages, mine.pages())
    }

    @Test
    fun `it reads like the Clients view model on an honest 2300 connection broker`() = runTest {
        val rig = ClientsHarness(this)
        rig.access.addConnections("svc-a", 2300)
        rig.open()
        val vmPages = rig.requests().filter { it.startsWith("connections:") }
        val mine = FakeAccessGateway().apply { addConnections("svc-a", 2300) }
        readConnections(mine)
        assertEquals(vmPages, mine.pages())
        assertEquals(5, vmPages.size)
    }
}
