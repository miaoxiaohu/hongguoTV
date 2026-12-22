// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class PlaybackResilienceTest {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun okResponse(chain: Interceptor.Chain, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody(jsonType))
            .build()

    private fun registerJson(deviceId: String = "100001", iid: String = "200001"): String =
        JSONObject()
            .put("device_id_str", deviceId)
            .put("install_id_str", iid)
            .toString()

    private fun v5ModelJson(episodeId: String, vararg items: JSONObject): String {
        val model = JSONObject().put("video_list", JSONArray().apply { items.forEach(::put) })
        val item = JSONObject().put("video_model", model.toString())
        val map = JSONObject().put(episodeId, item)
        return JSONObject().put("code", 0).put("data", JSONObject().put("1004", map)).toString()
    }

    private fun rendition(definition: String, width: Int, height: Int, mainUrl: String, backupUrl: String = "", codec: String = "bytevc1"): JSONObject =
        JSONObject()
            .put("definition", definition)
            .put("codec_type", codec)
            .put("main_url", mainUrl)
            .put("backup_url", backupUrl)
            .put("vwidth", width)
            .put("vheight", height)

    @Test fun `all renditions are cached per episode so quality switches and downgrades cost zero network calls`() {
        val v5Calls = AtomicInteger(0)
        val regCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.contains("device_register") -> {
                    regCalls.incrementAndGet()
                    okResponse(chain, registerJson())
                }
                path.contains("/novel/player/multi_video_model/player/v1") -> {
                    val n = v5Calls.incrementAndGet()
                    okResponse(chain, v5ModelJson(
                        "123456",
                        rendition("1080p", 1080, 1920, "https://cdn-main.example/1080-$n.mp4", "https://cdn-bak.example/1080-$n.mp4"),
                        rendition("720p", 720, 1280, "https://cdn-main.example/720-$n.mp4", "https://cdn-bak.example/720-$n.mp4"),
                        rendition("480p", 480, 854, "https://cdn-main.example/480-$n.mp4", "", codec = "h264"),
                    ))
                }
                else -> okResponse(chain, "")
            }
        }.build()

        val repo = ContentRepository(client)
        val s1080 = repo.stream("999", "123456", 1080)
        assertEquals("https://cdn-main.example/1080-1.mp4", s1080.url)
        assertEquals("https://cdn-bak.example/1080-1.mp4", s1080.backupUrl)
        assertEquals("1080P", s1080.quality)
        assertEquals(1, v5Calls.get())

        // Switching to 720P and 480P hits the per-episode rendition cache with zero network requests.
        val s720 = repo.stream("999", "123456", 720)
        assertEquals("https://cdn-main.example/720-1.mp4", s720.url)
        assertEquals("https://cdn-bak.example/720-1.mp4", s720.backupUrl)
        assertEquals("720P", s720.quality)

        val s480 = repo.stream("999", "123456", 480)
        assertEquals("https://cdn-main.example/480-1.mp4", s480.url)
        assertEquals("", s480.backupUrl)
        assertEquals(1, v5Calls.get())

        // Invalidating the episode address forces a fresh v5 fetch while keeping the same registration identity.
        repo.invalidateAddress("123456")
        val refreshed = repo.stream("999", "123456", 1080)
        assertEquals("https://cdn-main.example/1080-2.mp4", refreshed.url)
        assertEquals(2, v5Calls.get())
        assertEquals(1, regCalls.get())
    }

    @Test fun `nextLowerQuality returns null when a single-rendition episode already failed`() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.contains("device_register") -> okResponse(chain, registerJson())
                path.contains("/novel/player/multi_video_model/player/v1") -> okResponse(chain, v5ModelJson(
                    "222222",
                    rendition("720p", 720, 1280, "https://cdn.example/only-720.mp4"),
                ))
                else -> okResponse(chain, "")
            }
        }.build()

        val repo = ContentRepository(client)
        val stream = repo.stream("999", "222222", 1080)
        assertEquals("https://cdn.example/only-720.mp4", stream.url)
        // Once the sole rendition failed decoding, no bogus 540P/480P downgrade target is suggested.
        assertNull(repo.nextLowerQuality("222222", 720, setOf(stream.url)))
    }

    @Test fun `cancelling a prefetch registration does not poison the 5-second retry window`() {
        val regAttempts = AtomicInteger(0)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.contains("device_register") -> {
                    if (regAttempts.incrementAndGet() == 1) throw CancelledException()
                    okResponse(chain, registerJson())
                }
                path.contains("/novel/player/multi_video_model/player/v1") -> okResponse(chain, v5ModelJson(
                    "333333",
                    rendition("1080p", 1080, 1920, "https://cdn.example/ok.mp4"),
                ))
                else -> okResponse(chain, "")
            }
        }.build()

        var now = 1_000_000L
        val repo = ContentRepository(client, clock = { now })
        // Prefetch cancelled mid-registration.
        assertThrows(CancelledException::class.java) { repo.stream("999", "333333", 1080) }
        // 1ms later, foreground playback must immediately register and succeed without hitting RegistrationUnavailableException.
        now += 1L
        val stream = repo.stream("999", "333333", 1080)
        assertEquals("https://cdn.example/ok.mp4", stream.url)
        assertEquals(2, regAttempts.get())
    }

    @Test fun `network reset stops v5 retry loop immediately without sleeping or falling back to tab door`() {
        val hits = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            hits += path
            when {
                path.contains("device_register") -> okResponse(chain, registerJson())
                path.contains("/novel/player/multi_video_model/player/v1") -> throw SocketException("Connection reset")
                else -> okResponse(chain, "")
            }
        }.build()

        val repo = ContentRepository(client)
        assertThrows(AddressLookupException::class.java) { repo.stream("999", "444444", 1080) }
        // Only 1 registration + 1 v5 attempt; never retried v5 a second time and never fell back to tab/legacy doors.
        assertEquals(1, hits.count { it.contains("/novel/player/multi_video_model/player/v1") })
        assertEquals(0, hits.count { it.contains("video_tab") })
    }

    @Test fun `tab gate tries current v5 signature across all hosts before falling back to legacy shapes`() {
        val tabRequests = CopyOnWriteArrayList<String>()
        val hosts = PlaybackProfiles.active.v5.tabGate.hosts
        val targetHost = hosts.last()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val path = url.encodedPath
            when {
                path.contains("device_register") -> okResponse(chain, registerJson())
                path.contains("/novel/player/multi_video_model/player/v1") -> okResponse(chain, "")
                path.contains("video_tab") -> {
                    val hasV5 = chain.request().header("x-medusa") != null && chain.request().header("x-argus") == null
                    tabRequests += "${url.host}:${if (hasV5) "v5" else "legacy"}"
                    if (url.host == targetHost && hasV5) {
                        val model = JSONObject().put("video_list", JSONArray().put(
                            rendition("1080p", 1080, 1920, "https://cdn.example/tab-v5.mp4")
                        ))
                        val payload = JSONObject().put("code", 0).put(
                            "data",
                            JSONObject().put("video_model_data", JSONObject().put("555555", JSONObject().put("video_model", model.toString())))
                        )
                        okResponse(chain, payload.toString())
                    } else {
                        okResponse(chain, "")
                    }
                }
                else -> okResponse(chain, "")
            }
        }.build()

        val repo = ContentRepository(client)
        val stream = repo.stream("999", "555555", 1080)
        assertEquals("https://cdn.example/tab-v5.mp4", stream.url)
        // Every tab request sent before succeeding must have used the current v5 signature shape.
        assertTrue(tabRequests.isNotEmpty())
        assertTrue("expected only v5 tab requests before hitting $targetHost, got $tabRequests", tabRequests.all { it.endsWith(":v5") })
    }
}
