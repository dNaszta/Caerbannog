package dev.caerbannog.datarabbit

import dev.caerbannog.core.streams.CatalogResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * M2-03 part 2 (no Docker): every recorded error body maps to its typed error, and the two 401 bodies of the
 * connection probe are told apart (M2-03a: `Not management user` is NOT a failure, any other 401 is). Contract,
 * `internal object ManagementErrors` in package `dev.caerbannog.datarabbit`:
 *   map(status: Int, body: String, on404: CatalogResult.Failure): CatalogResult.Failure     (M2-04 F1 dropped the unused `body`; M10-10 part 2 brings it back ON PURPOSE: a 401 with reason exactly `Not_Authorized` is SignInRefused, see ManagementSignInRefusedTest)
 *     400 -> BadPaging, 401 (any other reason) and 403 -> NotAuthorised, 404 -> [on404] (PluginMissing for the plugin and publishers
 *     paths, NotFound for a single stream), anything else -> Unexpected; since M10-10 part 2 the body decides ONE case (the 401 `Not_Authorized`)
 *   isNotManagementUser(body: String): Boolean   (true only for reason exactly `Not management user`; anything else, empty or malformed included, false)
 */
class ManagementErrorsTest {

    private fun mapRecorded(path: String, on404: CatalogResult.Failure = CatalogResult.NotFound): CatalogResult.Failure {
        val (status, body) = FixtureFiles.errorBody(path)
        return ManagementErrors.map(status, body, on404)
    }

    @Test
    fun `plugin missing 404 maps to PluginMissing on the plugin path`() =
        assertEquals(CatalogResult.PluginMissing, mapRecorded("m2-02/plugin-missing-404.json", on404 = CatalogResult.PluginMissing))

    @Test
    fun `the same 404 on a single stream is NotFound, not PluginMissing`() =
        assertEquals(CatalogResult.NotFound, mapRecorded("m2-02/plugin-missing-404.json", on404 = CatalogResult.NotFound))

    @Test
    fun `no management tag 401 maps to NotAuthorised`() =
        assertEquals(CatalogResult.NotAuthorised, mapRecorded("m2-02/non-admin-no-tag-401.json"))

    // M10-10 part 2 (changed ON PURPOSE): "wrong password 401 also maps to NotAuthorised on a data call" moved to the bottom of this class, now expecting SignInRefused
    // (the recorded wrong-password body is the `Not_Authorized` one, byte-equal to an expired token, spike S-L2).

    @Test
    fun `page size 501 maps to BadPaging`() = assertEquals(CatalogResult.BadPaging, mapRecorded("m2-02/queues-page-size-501-error.json"))

    @Test
    fun `a 400 with an empty body is BadPaging`() = assertEquals(CatalogResult.BadPaging, ManagementErrors.map(400, "", CatalogResult.NotFound))

    @Test
    fun `403 is NotAuthorised and server errors are Unexpected`() {
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(403, "", CatalogResult.NotFound))
        for (status in listOf(500, 502, 503, 504, 418, 302)) {
            assertEquals(CatalogResult.Unexpected, ManagementErrors.map(status, "", CatalogResult.NotFound), "status $status")
        }
    }

    @Test
    fun `an unparseable error body does not change the mapping`() {
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(401, "not json", CatalogResult.NotFound))
        assertEquals(CatalogResult.BadPaging, ManagementErrors.map(400, "", CatalogResult.NotFound))
    }

    // --- the connection probe: which 401 is a failed Connect ------------------------------------

    @Test
    fun `the no-tag 401 is recognised as not a management user`() {
        val (_, body) = FixtureFiles.errorBody("m2-03a/not-management-user-401.json")
        assertTrue(ManagementErrors.isNotManagementUser(body), body)
    }

    @Test
    fun `the wrong-password 401 is not the no-tag case`() {
        val (_, body) = FixtureFiles.errorBody("m2-03a/wrong-password-401.json")
        assertFalse(ManagementErrors.isNotManagementUser(body), body)
    }

    @Test
    fun `anything else defaults to credentials refused`() {
        for (body in listOf("", "not json", "{}", """{"reason":"not management user"}""", """{"reason":"Not management user "}""", """{"reason":null}""", """{"reason":5}""", "[]")) {
            assertFalse(ManagementErrors.isNotManagementUser(body), "body <$body>")
        }
    }

    // --- M2-04 F1 pins, changed ON PURPOSE by M10-10 part 2 -------------------------------------------------
    // "map takes the status and the meaning of a 404 only" is gone: the body parameter is back (the 401 `Not_Authorized` is the typed SignInRefused). The new signature pin is
    // `ManagementSignInRefusedTest.map takes the status, the body and the meaning of a 404, in that order`.

    @Test
    fun `the recorded wrong-password 401 of m2-03a IS the refusal body, so it is SignInRefused on a data call (part 1 pin changed ON PURPOSE)`() =
        assertEquals(CatalogResult.SignInRefused, mapRecorded("m2-03a/wrong-password-401.json"))
}
