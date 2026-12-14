package com.smartmarket.kiosk.data.uwb

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Whether the position origin is real UWB hardware or none (offline/demo). */
enum class UwbSource { NONE, REAL }

/**
 * Snapshot of the configured trolley tag's position and connection quality, as
 * reported by the positioning server (`GET /api/v1/navigation/position`). Coordinates are
 * metres in the room frame (origin bottom-left, +X right, +Y up — as per the
 * positioning server contract). `NONE` means "no real position yet".
 */
data class UwbState(
    val connected: Boolean = false,
    val tagOnline: Boolean = false,
    val x: Float? = null,
    val y: Float? = null,
    val confidence: Float? = null,
    val ambiguous: Boolean = false,
    val lastSeenM: Long = 0L,
    val source: UwbSource = UwbSource.NONE,
    val stale: Boolean = false,
    val error: String? = null,
    /** Room planar width (X span) in metres, from `/api/v1/navigation/map` → `width_m`. */
    val roomWidthM: Float = 0f,
    /** Room planar depth/Y span in metres, from `height_m` of the same 2D map. */
    val roomHeightM: Float = 0f,
)

/**
 * Polls the UWB positioning server at a fixed interval and exposes the latest
 * tag state. It never invents coordinates: when the server/tag is unavailable,
 * [UwbState] reports disconnected/offline with a clear error label and existing
 * positions are marked stale instead of being presented as live.
 *
 * Polling is lifecycle-managed by the host ([start]/[pause]/[stop]) so it stops
 * when the screen is not visible and resumes afterwards.
 */
class UwbPositioningRepository(
    private val baseUrl: String,
    private val tagId: String = "tag-1",
    private val staleAfterMs: Long = 3_000L,
    private val pollIntervalMs: Long = 1_000L,
    client: OkHttpClient = defaultClient(),
) {

    private val client: OkHttpClient = client

    private val _state = MutableStateFlow(UwbState())
    val state: StateFlow<UwbState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    /** Monotonic timestamp of the last VALID position; used for staleness only. */
    @Volatile
    private var lastGoodElapsedMs: Long = 0L

    fun start() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                pollOnce()
                delay(pollIntervalMs)
            }
        }
    }

    /** Stops the poll loop but keeps the last state (for app backgrounding). */
    fun pause() {
        pollJob?.cancel()
        pollJob = null
    }

    /** Stops polling and clears any previously shown position. */
    fun stop() {
        pause()
        _state.value = UwbState()
    }

    /** Performs a single poll; idempotent and safe to call repeatedly. */
    fun pollOnce() {
        val base = baseUrl.trimEnd('/') + "/api/v1/navigation"
        try {
            val (mapCode, mapBody) = fetch("$base/map")
            if (mapCode !in 200..299) {
                updateDisconnected("Server UWB: HTTP $mapCode")
                return
            }
            // 404 = server reachable, but the tag has no position yet.
            val (posCode, posBody) = fetch("$base/position?tag=" + URLEncoder.encode(tagId, "UTF-8"))
            if (posCode !in 200..299 && posCode != 404) {
                updateDisconnected("Server UWB: HTTP $posCode")
                return
            }
            applyNavigationJson(JSONObject(mapBody), if (posCode == 404) null else JSONObject(posBody))
        } catch (e: IOException) {
            updateDisconnected("Tidak terhubung ke server UWB")
        } catch (e: Exception) {
            updateDisconnected("Respons UWB tidak valid")
        }
    }

    private fun fetch(url: String): Pair<Int, String> =
        client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            resp.code to (resp.body?.string() ?: "")
        }

    private fun applyNavigationJson(map: JSONObject, sample: JSONObject?) {
        // `height_m` is the planar Y span of the 2D map, not the ceiling height.
        val roomW = map.getDouble("width_m").toFloat()
        val roomH = map.getDouble("height_m").toFloat()
        val position = sample?.optJSONObject("position")
        val x = position?.let { optFloat(it, "x_m") }
        val y = position?.let { optFloat(it, "y_m") }
        // The server sets `valid` to false when the sample is old or out of range.
        val valid = sample?.optBoolean("valid", false) == true

        if (valid && x != null && y != null) {
            lastGoodElapsedMs = SystemClock.elapsedRealtime()
            _state.value = UwbState(
                connected = true,
                tagOnline = true,
                x = x,
                y = y,
                confidence = optFloat(sample!!, "quality"),
                source = UwbSource.REAL,
                roomWidthM = roomW,
                roomHeightM = roomH,
            )
            return
        }

        // Server reachable but this tag has no usable position now.
        val hadData = _state.value.x != null
        _state.value = UwbState(
            connected = true,
            tagOnline = false,
            source = if (hadData) UwbSource.REAL else UwbSource.NONE,
            stale = hadData && isStale(),
            error = if (sample == null) "Tag UWB offline" else "Posisi tag belum tersedia",
            roomWidthM = roomW,
            roomHeightM = roomH,
        )
    }

    private fun updateDisconnected(message: String) {
        val prev = _state.value
        val hadData = prev.x != null
        _state.value = prev.copy(
            connected = false,
            tagOnline = false,
            source = if (hadData) UwbSource.REAL else UwbSource.NONE,
            stale = hadData && isStale(),
            error = message,
        )
    }

    private fun isStale(): Boolean {
        if (lastGoodElapsedMs == 0L) return false
        return SystemClock.elapsedRealtime() - lastGoodElapsedMs > staleAfterMs
    }

    private fun optFloat(obj: JSONObject, key: String): Float? =
        if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).toFloat() else null

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
    }
}