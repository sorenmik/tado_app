package dk.somi.radiators

import dk.somi.radiators.data.ApiException
import dk.somi.radiators.data.NotLoggedInException
import dk.somi.radiators.data.RateLimitException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuthTest {
    @get:Rule val folder = TemporaryFolder()
    private val tado = FakeTado()
    private lateinit var phone: Phone

    @Before fun setUp() { phone = Phone(folder.root, tado) }
    @After fun tearDown() = tado.server.shutdown()

    @Test fun `an expired login is refreshed once, however many ask`() = runBlocking {
        phone.time += 3_600_000
        List(8) { async(kotlinx.coroutines.Dispatchers.IO) { phone.api.me() } }.awaitAll()
        assertEquals(1, tado.refreshes)
    }

    @Test fun `the rotated token survives a restart`() = runBlocking {
        repeat(3) {
            phone.time += 3_600_000
            phone.api.me()
            phone.restart()
        }
        assertEquals(3, tado.refreshes)
        assertTrue(phone.auth.loggedIn.value)
    }

    @Test fun `a token tado turns down early is replaced and the request repeated`() = runBlocking {
        tado.accessToken = "revoked"
        assertEquals(1, phone.api.me().homes.size)
        assertEquals(1, tado.refreshes)
    }

    @Test fun `a dead refresh token means logging in again`() {
        tado.refreshToken = "another phone used it"
        phone.time += 3_600_000
        assertThrows(NotLoggedInException::class.java) { runBlocking { phone.api.me() } }
        assertFalse(phone.auth.loggedIn.value)
    }

    @Test fun `trouble at tado doesn't log the user out`() {
        tado.refreshAnswer = MockResponse().setResponseCode(503)
        phone.time += 3_600_000
        assertThrows(ApiException::class.java) { runBlocking { phone.api.me() } }
        assertTrue(phone.auth.loggedIn.value)
        tado.refreshAnswer = null
        runBlocking { phone.api.me() }
    }

    @Test fun `running out of requests says when they come back`() {
        tado.remaining = 0
        val e = assertThrows(RateLimitException::class.java) { runBlocking { phone.api.me() } }
        assertEquals(phone.time + 60_000, e.resetAt)
    }
}
