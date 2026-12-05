package dev.caerbannog.datarabbit

import com.rabbitmq.stream.AuthenticationFailureException
import com.rabbitmq.stream.Environment
import com.rabbitmq.stream.StreamException
import dev.caerbannog.core.browser.BrowseResult
import dev.caerbannog.core.browser.BrowseStart
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.FirstOffset
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.lang.reflect.Proxy
import javax.net.ssl.TrustManagerFactory

/**
 * M10-10 part 2 step 2b (test developer), brief (c): P3 (stream close) is NOT built. Spike S-L2 measured that the stream client never sees an expiry reason: an existing Environment
 * fails with `LocatorNotAvailableException` ("Locator not available", code -1), a fresh one with `AuthenticationFailureException` code 8 (the same as a wrong password). Neither may
 * become a typed expiry. Where they map today: `RabbitMqStreamMessageReader.readPage` gives `BrowseResult.Failed(<exception message>)` (never AccessDenied for these), the first-offset
 * path (`FirstOffsetMapper`) gives `FirstOffset.Unavailable`; no `core` type carries an expiry for the stream side. Pinned here, no Docker: they must stay that way.
 */
class StreamPathNeverTokenExpiredTest {
    private val profile = ConnectionProfile(name = "uat-eu", host = "rabbit.example.com", virtualHost = "/", username = "svc")
    private val trust: TrustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }

    private val code8 = AuthenticationFailureException("Unexpected response code during authentication: 8 (AUTHENTICATION_FAILURE)", 8.toShort())
    private val locatorGone = StreamException("Locator not available", (-1).toShort())

    // An Environment whose every stream call fails with [failure], like the locator connection the broker closed at the end of a token's life.
    private fun brokenEnvironment(failure: RuntimeException): Environment =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Environment::class.java)) { _, method, _ ->
            if (method.name == "close") null else throw failure
        } as Environment

    private fun reader(factory: (String) -> Environment): RabbitMqStreamMessageReader {
        val environments = StreamEnvironments(profile, "not-a-real-secret", BrokerTransport.Tls(trust), factory)
        val http = ManagementHttp(HttpClient(MockEngine { respond("", HttpStatusCode.InternalServerError) }), "svc", "pw")
        return RabbitMqStreamMessageReader(environments, ManagementStreamCatalog(http, ManagementRequests.forProfile(profile)))
    }

    private fun browse(reader: RabbitMqStreamMessageReader): BrowseResult = runBlocking { reader.readPage("/", "s", BrowseStart.First, 10) }

    @Test
    fun `a fresh Environment refused with code 8 is a generic Failed browse, never AccessDenied and never a word about expiry`() {
        val result = browse(reader { throw code8 })

        val failed = assertInstanceOf(BrowseResult.Failed::class.java, result, "got $result")
        assertFalse(failed.reason.contains("expire", ignoreCase = true), failed.reason)
        assertFalse(result is BrowseResult.AccessDenied)
    }

    @Test
    fun `an existing Environment whose locator is gone is the generic Failed with the Locator not available text`() {
        val result = browse(reader { brokenEnvironment(locatorGone) })

        val failed = assertInstanceOf(BrowseResult.Failed::class.java, result, "got $result")
        assertEquals("Locator not available", failed.reason)
    }

    @Test
    fun `the first offset of a stream is Unavailable for code 8 and for a gone locator, nothing else`() {
        assertEquals(FirstOffset.Unavailable, FirstOffsetMapper.map { throw code8 })
        assertEquals(FirstOffset.Unavailable, FirstOffsetMapper.map { throw locatorGone })
    }

    @Test
    fun `the stream path has no typed expiry, and nothing in data-rabbit main creates TokenExpired`() {
        val dir = File("src/main/kotlin/dev/caerbannog/datarabbit")
        val offenders = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "ManagementAccessGateway.kt" }
            .filter { it.readText().contains("TokenExpired") || it.readText().contains("TOKEN_EXPIRED") }
            .map { it.name }.toList()
        assertTrue(offenders.isEmpty(), "only the gateway's pass-through may name TokenExpired; found in $offenders")

        val gateway = File(dir, "ManagementAccessGateway.kt").readLines().filter { it.contains("TokenExpired") }
        assertTrue(gateway.all { it.contains("->") && it.trim().startsWith(Regex("(Catalog|Access)Result\\.TokenExpired").find(it)!!.value) }, "only pass-through branches, found: $gateway")
    }
}
