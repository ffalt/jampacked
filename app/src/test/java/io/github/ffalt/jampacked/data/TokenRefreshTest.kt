package io.github.ffalt.jampacked.data

import io.github.ffalt.jampacked.data.auth.ApolloCurrentUserSource
import io.github.ffalt.jampacked.data.auth.AuthRepository
import io.github.ffalt.jampacked.data.auth.AuthState
import io.github.ffalt.jampacked.data.auth.FakeAuthStore
import io.github.ffalt.jampacked.data.auth.LastLogin
import io.github.ffalt.jampacked.di.AppModule
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TokenRefreshTest {
    private val server = MockWebServer()
    private val store = FakeAuthStore()
    private val refreshes = AtomicInteger()
    private val requests = AtomicInteger()
    private lateinit var repo: AuthRepository
    private lateinit var http: OkHttpClient
    private lateinit var apollo: ApolloProvider

    @Volatile private var validToken = "token-2"

    @Volatile private var refreshResponse = refreshed("token-2", "refresh-2")

    @Before
    fun setUp() {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.url.encodedPath == "/jam/v1/auth/refresh") {
                        refreshes.incrementAndGet()
                        return refreshResponse
                    }
                    requests.incrementAndGet()
                    return when {
                        request.headers["Authorization"] != "Bearer $validToken" -> MockResponse(code = 401)
                        request.url.encodedPath == "/graphql" -> json(CURRENT_USER)
                        else -> MockResponse(body = "data")
                    }
                }
            }
        server.start()
        val plain = AppModule.plainHttpClient()
        repo = AuthRepository(JamApi(plain), store, ApolloCurrentUserSource { apollo })
        http = AppModule.authedHttpClient(plain, AuthInterceptor(repo), TokenAuthenticator(repo))
        apollo = ApolloProvider(repo, http)
        store.stored =
            JamSession(
                server = server.url("/").toString().trimEnd('/'),
                token = "token-1",
                userId = "u1",
                userName = "admin",
                refreshToken = "refresh-1"
            )
        repo.load()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `an expired token is renewed and the request repeated`() {
        assertEquals(200, get())
        assertEquals("token-2", store.stored?.token)
        assertEquals("refresh-2", store.stored?.refreshToken)
        assertEquals(AuthState.LoggedIn(store.stored!!), repo.state.value)
    }

    @Test
    fun `parallel requests share one refresh, since a refresh token works only once`() {
        val pool = Executors.newFixedThreadPool(8)
        val codes = pool.invokeAll(List(8) { Callable { get() } }).map { it.get() }
        pool.shutdown()

        assertEquals(List(8) { 200 }, codes)
        assertEquals(1, refreshes.get())
    }

    @Test
    fun `a refused refresh token logs out but keeps the server and username`() {
        val expired = store.stored!!
        refreshResponse = MockResponse(code = 401)

        assertEquals(401, get())
        assertEquals(AuthState.LoggedOut, repo.state.value)
        assertNull(store.stored)

        runBlocking { repo.check() }
        assertEquals(LastLogin(expired.server, "admin"), repo.lastLogin)
    }

    @Test
    fun `a refresh that fails for any other reason keeps the session`() {
        val before = store.stored
        for (response in listOf(MockResponse(code = 429), MockResponse(code = 502), MockResponse(body = "<html>"))) {
            refreshResponse = response
            assertTrue(runCatching { get() }.exceptionOrNull() is IOException)
            assertTrue(runBlocking { repo.check() }.isFailure)
            assertEquals(before, store.stored)
        }
    }

    @Test
    fun `a renewed token that is refused as well is not retried forever`() {
        validToken = "other"

        assertEquals(401, get())
        assertEquals(1, refreshes.get())
        assertEquals(2, requests.get())
    }

    @Test
    fun `a session from a server without refresh tokens does not try to refresh`() {
        store.stored = store.stored?.copy(refreshToken = null)
        repo.load()

        assertEquals(401, get())
        assertEquals(0, refreshes.get())
    }

    @Test
    fun `graphql renews the token too and keeps its client`() =
        runBlocking {
            val client = apollo.client()

            assertTrue(repo.check().isSuccess)

            assertEquals("token-2", store.stored?.token)
            assertEquals(true, store.stored?.roles?.stream)
            assertTrue(client === apollo.client())
        }

    @Test
    fun `closing the graphql client leaves the shared http client usable`() {
        runBlocking { repo.check() }
        apollo.close()

        assertEquals(200, get())
        assertTrue(runBlocking { repo.check() }.isSuccess)
    }

    @Test
    fun `login keeps the refresh token`() {
        val api = JamApi(AppModule.plainHttpClient())
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = refreshed("token-3", "refresh-3")
            }

        val session = runBlocking { api.login(store.stored!!.server, "admin", "admin") }

        assertEquals("token-3", session.token)
        assertEquals("refresh-3", session.refreshToken)
    }

    private fun get(): Int =
        http
            .newCall(Request.Builder().url(server.url("/jam/v1/stream/1.mp3")).build())
            .execute()
            .use { it.code }

    private fun refreshed(
        token: String,
        refreshToken: String
    ): MockResponse =
        json(
            """{"version":"1","jwt":"$token","refreshToken":"$refreshToken",""" +
                """"user":{"id":"u1","name":"admin","roles":{"stream":true}}}"""
        )

    private fun json(body: String): MockResponse =
        MockResponse
            .Builder()
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private companion object {
        const val CURRENT_USER =
            """{"data":{"currentUser":{"__typename":"User","id":"u1","name":"admin","roles":["stream"]}}}"""
    }
}
