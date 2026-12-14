package com.smartmarket.kiosk.data.uwb

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UwbPositioningRepositoryTest {
    private var mapCode = 200
    private var position: String? = null
    private var query: String? = null

    /** Answers like the server, without a network. */
    private val fakeServer = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val (code, body) = when (url.encodedPath) {
            "/api/v1/navigation/map" ->
                mapCode to """{"frame_id":"smart_market_map","width_m":6.0,"height_m":9.0}"""
            "/api/v1/navigation/position" -> {
                query = url.query
                (if (position == null) 404 else 200) to (position ?: """{"ok":false}""")
            }
            else -> 401 to ""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(code).message("test").body(body.toResponseBody()).build()
    }.build()

    private fun poll() =
        UwbPositioningRepository("https://uwb.test/", client = fakeServer).apply { pollOnce() }.state.value

    @Test
    fun validPositionIsShown() {
        position = """{"position":{"x_m":1.5,"y_m":7.25},"quality":0.9,"valid":true}"""
        val state = poll()
        assertTrue(state.connected && state.tagOnline)
        assertEquals(1.5f, state.x!!, 0f)
        assertEquals(7.25f, state.y!!, 0f)
        assertEquals(6f, state.roomWidthM, 0f)
        assertEquals(9f, state.roomHeightM, 0f)
        assertEquals("tag=tag-1", query)
    }

    @Test
    fun oldPositionIsNotShownAsLive() {
        position = """{"position":{"x_m":1.5,"y_m":7.25},"quality":0.9,"valid":false}"""
        val state = poll()
        assertTrue(state.connected)
        assertFalse(state.tagOnline)
        assertNull(state.x)
    }

    @Test
    fun missingTagStillMeansServerIsConnected() {
        val state = poll()
        assertTrue(state.connected)
        assertFalse(state.tagOnline)
        assertEquals(6f, state.roomWidthM, 0f)
    }

    @Test
    fun loginOrServerErrorIsDisconnected() {
        mapCode = 401
        assertFalse(poll().connected)
    }

    /** Runs only with the environment variable UWB_TEST_URL set to a real server. */
    @Test
    fun realServerAnswersTheSameContract() {
        val url = System.getenv("UWB_TEST_URL")
        assumeTrue(!url.isNullOrBlank())
        val state = UwbPositioningRepository(url!!).apply { pollOnce() }.state.value
        println("UWB_TEST_URL $state")
        assertTrue(state.error ?: "", state.connected)
        assertTrue(state.roomWidthM > 0f)
    }
}
