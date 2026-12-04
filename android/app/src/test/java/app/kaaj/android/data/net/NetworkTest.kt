package app.kaaj.android.data.net

import app.kaaj.android.data.AuthRepository
import app.kaaj.android.data.EmployerRepository
import app.kaaj.android.data.JobRepository
import app.kaaj.android.data.model.JobStatus
import app.kaaj.android.data.model.Role
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The HTTP layer against a fake backend (MockWebServer): CSRF, cookies, errors and session expiry. */
class NetworkTest {

    private val server = MockWebServer()
    private val cookies = KaajCookieJar(MemoryCookieStorage())
    private var expired = 0
    private lateinit var api: KaajApi

    private val meJson = """{"id":"u-1","email":"karim@demo.kaaj","role":"EMPLOYER","locale":"bn"}"""

    @Before
    fun setUp() {
        server.start()
        val address = server.url("/").toString().trimEnd('/')
        api = Network.api(
            Network.client(cookies, serverUrl = { address }, language = { "bn" }, onSessionExpired = { expired++ }, debug = false),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun answer(block: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = block(request)
        }
    }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `a change fetches the CSRF token first and sends it back in a header`() = runTest {
        answer { request ->
            when (request.path) {
                "/api/v1/auth/csrf" -> MockResponse().setResponseCode(204).addHeader("Set-Cookie", "XSRF-TOKEN=t1; Path=/")
                "/api/v1/auth/login" ->
                    if (request.getHeader("X-XSRF-TOKEN") == "t1") {
                        json(meJson).addHeader("Set-Cookie", "JSESSIONID=s1; Path=/; HttpOnly")
                    } else {
                        MockResponse().setResponseCode(403)
                    }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val me = AuthRepository(api, cookies).signIn("karim@demo.kaaj", "Kaaj@12345")

        assertEquals(Role.EMPLOYER, me.role)
        assertEquals("/api/v1/auth/csrf", server.takeRequest().path)
        val login = server.takeRequest()
        assertEquals("t1", login.getHeader("X-XSRF-TOKEN"))
        assertEquals("bn", login.getHeader("Accept-Language"))
        // The session cookie is kept and sent with the next request.
        assertTrue(cookies.loadForRequest(server.url("/api/v1/me")).any { it.name == "JSESSIONID" && it.value == "s1" })
    }

    @Test
    fun `an old token gets a 403, then one retry with a fresh token`() = runTest {
        cookies.saveFromResponse(server.url("/"), listOf(Cookie.parse(server.url("/"), "XSRF-TOKEN=old; Path=/")!!))
        answer { request ->
            when {
                request.path == "/api/v1/auth/csrf" -> MockResponse().setResponseCode(204).addHeader("Set-Cookie", "XSRF-TOKEN=new; Path=/")
                request.getHeader("X-XSRF-TOKEN") == "new" -> MockResponse().setResponseCode(204)
                else -> MockResponse().setResponseCode(403)
            }
        }

        AuthRepository(api, cookies).signOut()

        assertEquals("old", server.takeRequest().getHeader("X-XSRF-TOKEN"))
        assertEquals("/api/v1/auth/csrf", server.takeRequest().path)
        assertEquals("new", server.takeRequest().getHeader("X-XSRF-TOKEN"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `a ProblemDetail answer becomes an ApiException with the field errors`() = runTest {
        answer {
            MockResponse().setResponseCode(400)
                .setHeader("Content-Type", "application/problem+json")
                .setBody("""{"status":400,"code":"error.validation","detail":"ফর্মটি ঠিক করুন","errors":{"titleBn":"শিরোনাম দিন"}}""")
        }
        try {
            JobRepository(api).get("job-1")
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(400, e.status)
            assertEquals("error.validation", e.code)
            assertEquals("ফর্মটি ঠিক করুন", e.message)
            assertEquals("শিরোনাম দিন", e.fieldErrors["titleBn"])
            assertFalse(e.isNetwork)
        }
    }

    @Test
    fun `no business profile yet is null, not an error`() = runTest {
        answer { MockResponse().setResponseCode(404).setHeader("Content-Type", "application/problem+json").setBody("""{"code":"employer.profile.missing"}""") }
        assertNull(EmployerRepository(api).profile())
    }

    @Test
    fun `job counts keep only the statuses this app knows`() = runTest {
        answer { json("""{"PUBLISHED":4,"DRAFT":1,"SOMETHING_NEW":9}""") }
        val counts = JobRepository(api).counts()
        assertEquals(4L, counts[JobStatus.PUBLISHED])
        assertEquals(2, counts.size)
    }

    @Test
    fun `a 401 ends the session, except when asking who is signed in`() = runTest {
        answer { json("""{"code":"auth.required"}""", code = 401) }

        assertNull(AuthRepository(api, cookies).currentUser())
        assertEquals(0, expired)

        try {
            JobRepository(api).get("job-1")
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(401, e.status)
        }
        assertEquals(1, expired)
    }

    @Test
    fun `a server that can't be reached is a network error`() = runTest {
        server.shutdown()
        try {
            JobRepository(api).get("job-1")
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertTrue(e.isNetwork)
        }
    }
}
