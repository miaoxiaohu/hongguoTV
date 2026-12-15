package com.hongguotv.core

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ContentRepositoryTest {
    /** What the retired multi_video_model endpoint answers today. */
    private val REFUSED = """{"code":110001,"message":"未知异常"}"""

    // Captured from a live video_model response; the ciphertext only decrypts with this seed.
    private val KEY_SEED = "0CTOAF4mtdifakrNt5sx7ANxYgZhW1MmguzeJcs6D3E="
    private val SPADE_A = "krwc9VC5HcNjvy31ZLgsxma9HPRNjAbxV74b8Ve7KvRguCihoQ=="
    private val MAIN_URL = "qAABAPdNq0KM5TsIOWwt0Jv4s3l5HGqIhhtwB4AtzaAtPvdhR+ZSyjNbUuS61n6oqlcrcHe//qEIZ8P2tPlRsTuuaOgt1NTU/m9L+qJ2R7Bt5dbJ5Q9kRSJlwODf7Ri3QEGJx9B5JZirp+5HLWx+OkxNMSwoLrcSyBPGD6/GP7SgEtolefySfVfmhJMa7zOfXUOmmSctTz2QoESQLblos5WrvONT6JvxGyH+dlHDTrO3vgtGAHxxu/Y+F3tJpi3ihBhM0cd+XzRvk4YJAE4BzgObWi/jSnVQTlT9BQB3DW9kIujrbz9+x4VOUG2Syj0NTtbYP9obhRMavrzBNwY9IoZJrBHBUxQccYPGNc03D4nv4A4LNViNVKUd+T4XEK97XUhWG/HPTNHooboMfT2e1H5s0XNW6w24ZyLOgBzJQfPkusfmiqSIlqGVuXSP69lTiQ28SWoc0KSScZL86/RxqCWIbmpXdI/EB3YvBy+WdWO/pY76pto8Y/OzkB+CFevCZqP8pTBzqRR37AYDob/BLeYIpyZwc8OsxVObvOpuTXXr0zKioDstY84EPH9nU/j/+2qfpUrem5fq0xrtUv2p5zihPNYOKBk3JL/4u5VHUgXLzsIaH6iaFDbmcLghx3mfImOFJJOhQ6OuS90B/RXmgZstXhu1zOeZDROQj9mJ0RWJzYd5ugxqSWxgH4/wgTJh8Fe6aIKtOcvPQLZxfSND/KxHm9rRIVE0eczb9nT8qpCz06U6UGGPQiPFe1c4R+WsaqnbZF6yC4ri913PdcDOKfd/ZDH1Oe2NLNQHCFcIG0zc3UFi31vURjjH68VIa0q7YdFMRzh2yu+OnTPA52Yco/2B5hLxel6/bjQLhqpQ3YJAzT3CisTXx1IEb6gVBkmMAB8gwzY7bAaTQH6g7vEkkbwnGZJBlFSGEgUQwEF1q22rvIZLdM6iMwGXR1GgVas0a5Fi3g=="
    private val PLAIN_HOST = "https://v26-reading-videocdn302.qznovelvod.com"
    /**
     * The address as the registered path hands it over.
     *
     * The registered path answers with the address in the clear - there is no key seed to
     * decrypt it with - while the older shape encrypted the address and carried the seed
     * beside it.
     */
    private val PLAIN_URL = "$PLAIN_HOST/ff3c66a1/video.mp4?mime_type=video_mp4&dr=0"
    private val FALLBACK = "https://vas-lf-x.snssdk.com/video/fplay/1/x"
    private val MODEL_PATH = "/novel/player/video_model/v1/"

    /** The endpoint that answers today: a registered identity and no signature. */
    private val PLAYBACK_PATH = "/novel/player/multi_video_model/v1/"
    /**
     * The endpoint the official app itself uses, and the first door since 2026-11-10.
     *
     * The POST family above is gone - the site answers a signed request on it with HTTP 200 and
     * a zero-byte body - so the address now comes from this GET path: every parameter sits in
     * the query, the body is empty, and the model comes back inline.
     */
    private val TAB_PATH = "/reading/bookapi/video_tab/multi_video_model/v1/"
    /**
     * v5 取址门（2026-11-16 起站方现行的那条 POST 路）。
     *
     * 默认在 mock 里空答：这一族门与老门一样被站方软拦截时，程序要能退到下一道门，
     * 所以旧门的测试不受新门影响；v5 门自己的行为另有专项测试。
     */
    private val V5_PATH = "/novel/player/multi_video_model/player/v1"
    /** The registration the playback identity comes from. */
    private val REGISTER_PATH = "/service/2/device_register/"
    /** App v5 剧集搜索接口（默认在旧单测里空答，以覆盖官网降级路径；另有专项测试）。 */
    private val APP_SEARCH_PATH = "/reading/bookapi/search/tab/v/"
    /** The public player page, the last of the three doors. */
    private val PUBLIC_PATH = "/player/456/123"

    /**
     * 一波签名请求是同时发出去的，所以记录请求路径的集合必须是线程安全的。
     *
     * 2026-11-11：CI 上这条断言随机红（expected:<12> but was:<11>）。实测的根因不在产品代码
     * —— 探针跑了 200 轮，用线程安全的集合记录时每一轮都是 12 个签名请求，一次不缺；换成
     * 普通 ArrayList 记录时有 8 轮少记 1~2 条。ArrayList.add 不是线程安全的，12 个线程同时
     * 往里加就可能丢掉元素，于是「这一波问了 12 次」数出来是 11 次。
     *
     * 所以这里用 CopyOnWriteArrayList：并发写安全，元素顺序照旧（同一元素之间的先后无所谓），
     * 断言的强度一点没变。
     */
    private fun requestPaths() = java.util.concurrent.CopyOnWriteArrayList<String>()

    /**
     * What the registration answers.
     *
     * The live answer carries no status field at all - it is the identity itself, with a server
     * time and a device token beside it. A fixture that dressed the answer up with a `code` made
     * the test suite agree with a shape the server never sends, and the missing field was then
     * read as a refusal: every registration that had succeeded was thrown away, and the app fell
     * back to the signed endpoint and to the public page. The fixture therefore looks like the
     * answer that arrives.
     */
    private val REGISTERED =
        """{"server_time":1793148714,"device_id":3313301318833834,"install_id":3313301318833834,"new_user":1,""" +
            """"device_id_str":"3313301318833834","install_id_str":"3313301318833834","device_token":"AAAA"}"""

    /** The registration as a refusal looks: the answer says so and carries no identity. */
    private val REGISTER_REFUSED = """{"code":110001,"message":"未知异常"}"""

    /**
     * The playback answer as the endpoint gives it: the model hangs under the episode that was
     * asked for, and the renditions are inline in it.
     */
    private fun playbackAnswer(videoList: String) =
        """{"code":0,"data":{"123":{"video_model":"${videoList.replace("\"","\\\"")}"}}}"""

    /** One rendition as the endpoint describes it: the codec and the size live in the meta. */
    private fun inlineRendition(definition: String, codec: String, url: String = PLAIN_URL, spade: String = SPADE_A) =
        JSONObject().put("main_url",url)
            .put("video_meta",JSONObject().put("definition",definition).put("vheight",definition.trimEnd('p').toInt()).put("codec_type",codec))
            .put("encrypt_info",JSONObject().put("encrypt",true).put("spade_a",spade))

    /** The playback answer with the renditions inline, the way the endpoint sends it today. */
    private fun inlinePlaybackAnswer(vararg renditions: JSONObject) =
        JSONObject().put("code",0)
            .put("data",JSONObject().put("123",JSONObject().put("video_model",
                JSONObject().put("video_list",JSONArray().apply { renditions.forEach { put(it) } }).toString())))

    /**
     * 新门（官方 App 现在用的那条 GET 路）的回答。
     *
     * 模型挂在 video_model_data 下面这一集的位置上，档位内联在里面。
     */
    private fun tabAnswer(vararg renditions: JSONObject) =
        JSONObject().put("code",0).put("data",JSONObject().put("video_model_data",
            JSONObject().put("123",JSONObject().put("video_model",
                JSONObject().put("video_list",JSONArray().apply { renditions.forEach { put(it) } })))))
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun rendition(definition: String, codec: String, mainUrl: String = MAIN_URL, spade: String = SPADE_A) =
        """{"definition":"$definition","codec_type":"$codec","main_url":"$mainUrl","spade_a":"$spade"}"""

    /** Serves the signed endpoint end to end; anything else is a routing bug. */
    private fun signedPlayerRepository(videoList: String, seen: MutableList<String> = requestPaths()) = repository { request ->
        seen += request.url.encodedPath
        when (request.url.encodedPath) {
            // 新门（App 自己用的那条 GET 路）此刻不答，空答之后才轮到老门。
            TAB_PATH -> ""
            MODEL_PATH -> """{"code":0,"data":{"video_model":"{\"fallback_api\":\"$FALLBACK\"}"}}"""
            "/video/fplay/1/x" -> """{"video_info":{"data":{"key_seed":"$KEY_SEED","video_list":$videoList}}}"""
            V5_PATH -> ""
            else -> throw AssertionError("unexpected request ${request.url}")
        }
    }

    private fun playerRepository(page: String) = repository { request ->
        when (request.url.encodedPath) {
            TAB_PATH -> ""
            MODEL_PATH -> REFUSED
            PUBLIC_PATH -> page
            V5_PATH -> ""
            else -> throw AssertionError("unexpected request ${request.url}")
        }
    }

    @Test fun streamResolvesTheHevcRenditionFromTheSignedEndpoint() {
        val repo=signedPlayerRepository("""{"video_1":${rendition("360p","bytevc2")},"video_5":${rendition("1080p","bytevc1")}}""")
        val result=repo.stream("456","123")
        // bytevc2 is skipped, so the only survivor is the 1080p ByteVC1/HEVC rendition.
        assertEquals("1080P",result.quality)
        // The spade ciphertext must come back as a real CDN URL, not as base64 noise.
        assertTrue(result.url,result.url.startsWith(PLAIN_HOST))
        assertTrue(result.url,result.url.contains("mime_type=video_mp4"))
        assertArrayEquals(hex("33566cff73160f1ec29a3e884732d606"),result.key)
    }

    @Test fun streamAsksTheEndpointThatStillAnswersForATopLevelVideoId() {
        // The wave fires a dozen attempts at the same time, so the bodies are collected in a
        // thread-safe queue: an ordinary list loses entries when twelve threads append to it.
        val bodies=java.util.concurrent.ConcurrentLinkedQueue<String>()
        val repo=repository { request ->
            if(request.url.encodedPath==MODEL_PATH) {
                bodies+=Buffer().also { request.body?.writeTo(it) }.readUtf8()
                """{"code":0,"data":{"video_model":"{\"fallback_api\":\"$FALLBACK\"}"}}"""
            } else """{"video_info":{"data":{"key_seed":"$KEY_SEED","video_list":{"video_5":${rendition("1080p","bytevc1")}}}}}}"""
        }
        repo.stream("456","123")
        // One wave goes out together instead of one attempt after another - see SignedRetryPolicy.
        assertEquals(SignedRetryPolicy.WAVE_SIZE,bodies.size)
        assertTrue(bodies.all { it.contains(""""video_id":"123"""") })
        // The retired shape is what 110001 came from; it must not creep back in.
        assertFalse(bodies.any { it.contains("mixed_video_id_map") })
    }

    @Test fun streamRefusesRenditionsAndroidCannotExtractAVideoTrackFrom() {
        val list="""{"video_4":${rendition("720p","bytevc2")},"video_1":${rendition("360p","bytevc2")}}"""
        val model="""{"code":0,"data":{"video_model":"{\"fallback_api\":\"$FALLBACK\"}"}}"""
        val info="""{"video_info":{"data":{"key_seed":"$KEY_SEED","video_list":$list}}}"""
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val payload=when {
                path==REGISTER_PATH -> REGISTERED
                path==PLAYBACK_PATH -> REFUSED
                path==TAB_PATH -> ""
                path==MODEL_PATH -> model
                path=="/video/fplay/1/x" -> info
                else -> ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if(payload.isEmpty()) 404 else 200).message("r").body(payload.toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        // The signed attempt's own diagnosis is what must reject these, not the public page.
        assertTrue(e.suppressed.orEmpty().joinToString { it.message.orEmpty() },
            e.suppressed.orEmpty().any { it.message.orEmpty().contains("没有电视可播放的清晰度") })
    }

    /**
     * 备用地址带着站方的「vcube 改良」标记时，站方只给 ByteVC2（电视解不了）；
     * 把这两个参数去掉再问同一集，站方才改给 ByteVC1。
     *
     * 2026-11-15 实测（短剧《修仙满级回现代，我让全家横着走！》第 40 集
     * 7703417207283272728）：内联模型五个档位全是 ByteVC2，备用地址的 query 里带着
     * encode_user_tag=only_roi_vcube_improve_1 与 force_fids；去掉这两个参数后站方改回
     * 四个 ByteVC1 档位（360p~1080p），那一集就能播了。
     *
     * 只去掉其中一个不行，codec_type 换成什么也不行 —— 起作用的是「两个一起去掉」。
     */
    @Test fun theFallbackIsAskedAgainWithoutTheVcubeTagsWhenOnlyByteVC2ComesBack() {
        val tagged=FALLBACK+"?encode_user_tag=only_roi_vcube_improve_1&force_fids=abc123"
        val model=JSONObject().put("code",0).put("data",JSONObject().put("video_model_data",
            JSONObject().put("123",JSONObject().put("video_model",
                JSONObject()
                    .put("video_list",JSONArray().apply { put(inlineRendition("1080p","bytevc2")) })
                    .put("fallback_api",JSONObject().put("fallback_api",tagged))))))
        val seen=mutableListOf<String>()
        val repo=repository(tab=model.toString()) { request ->
            seen+=request.url.query.orEmpty()
            if(request.url.encodedPath=="/video/fplay/1/x") {
                val plain=request.url.queryParameter("encode_user_tag")==null &&
                    request.url.queryParameter("force_fids")==null
                val list=if(plain) """{"video_5":${rendition("1080p","bytevc1")}}"""
                         else """{"video_5":${rendition("1080p","bytevc2")}}"""
                """{"video_info":{"data":{"key_seed":"$KEY_SEED","video_list":$list}}}"""
            } else if(request.url.encodedPath==V5_PATH) "" else throw AssertionError("unexpected request ${request.url}")
        }
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        assertTrue(result.url,result.url.startsWith(PLAIN_HOST))
        // 带标记的那次问过了，去掉标记的那次也问过了。
        assertTrue(seen.toString(),seen.any { it.contains("encode_user_tag") })
        assertTrue(seen.toString(),seen.any { !it.contains("encode_user_tag") && !it.contains("force_fids") })
    }

    /**
     * 官方 App 现在用的那条 GET 路先问。
     *
     * 2026-11-10：站方把 POST /novel/player/multi_video_model/v1/ 这一族关掉了 —— 带签名的
     * 请求一律回 HTTP 200 + 0 字节。取址改走 App 自己在用的
     * GET /reading/bookapi/video_tab/multi_video_model/v1/：参数全在 query 上，模型内联在
     * 回答里。老的三道门（注册身份门、签名 POST 门、公开页）退成回退。
     *
     * 所以这里断言的是：新门答得出来的时候，老门一个都不问。
     */
    /**
     * v5 取址门先问（2026-11-16 站方改协议）。
     *
     * 站方把老的 GET /reading/bookapi/video_tab/... 与 POST /novel/player/multi_video_model/v1/
     * 都关掉了 —— 带签名的请求一律回 HTTP 200 + 0 字节（软拦截）。现在还在答的是
     * POST /novel/player/multi_video_model/player/v1：body 是 gzip 过的 JSON，头里只带
     * x-khronos / x-helios / x-medusa 三个 v5 签名头。
     *
     * 所以这里断言的是：v5 门第一个被问，答得出来的时候老门一个都不问。
     */
    @Test fun theV5DoorIsAskedFirstAndItsModelIsPlayed() {
        val paths=requestPaths()
        val model=JSONObject().put("video_list",JSONArray().apply { put(inlineRendition("1080p","bytevc1")) })
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            paths+=path
            val body=when(path) {
                REGISTER_PATH -> REGISTERED
                V5_PATH -> JSONObject().put("code",0).put("data",JSONObject().put("1004",
                    JSONObject().put("123",JSONObject().put("video_model",model)))).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        assertTrue(result.url,result.url.startsWith(PLAIN_HOST))
        // 先注册拿身份，再问 v5 门，老的几道门一个都没走。
        assertEquals(listOf(REGISTER_PATH,V5_PATH),paths)
        assertTrue(paths.toString(),paths.none {
            it==MODEL_PATH || it==PUBLIC_PATH || it==PLAYBACK_PATH || it==TAB_PATH
        })
    }

    /**
     * v5 取址门的回答：模型挂在 mixed_video_id_map 用的那个键（1004）下面。
     */
    private fun v5Answer(vararg renditions: JSONObject) = v5AnswerFor("123", *renditions)

    /** v5 取址门的回答，挂在被问的那一集上（v5 门按 id 精确匹配，不做兜底）。 */
    private fun v5AnswerFor(id: String, vararg renditions: JSONObject) =
        JSONObject().put("code",0).put("data",JSONObject().put("1004",
            JSONObject().put(id,JSONObject().put("video_model",
                JSONObject().put("video_list",JSONArray().apply { renditions.forEach { put(it) } })))))

    /**
     * v5 门空答之后要接着问同一个身份，不能一次空答就换号。
     *
     * 2026-11-20 实测：v5 门刚接进来的时候是**一次空答就判失败**。站方偶尔回的一次空体
     * （HTTP 200 + 0 字节）于是把这一集判死，降级链一路退到公开页，用户只看到 10 秒试看片段。
     * 现在跟 tab 门一样：同一个身份最多问两次，整轮都空才换身份。
     */
    @Test fun anEmptyV5AnswerIsFollowedByAnotherAskWithTheSameIdentity() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asks=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                // 第一次空答，第二次就答了。
                V5_PATH -> if(asks.incrementAndGet()<=1) "" else v5Answer(inlineRendition("1080p","bytevc1")).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        // 一次空答不换身份：整个过程只注册过一次。
        assertEquals("空答不该立刻换身份 —— 好号要留着跨集复用",1,registrations.get())
        assertEquals("空答之后要再问一次同一个身份",2,asks.get())
    }

    /**
     * v5 门空答不自己换号 —— 换号留给整条链。
     *
     * 2026-11-20 改：换号要花站方的发号配额。以前 v5 门一轮空答就换一个号，
     * 一次检测 16 集最多能换 128 次，配额打爆之后剩下的集数直接「注册被拒」+
     * 10 分钟退避 —— 表现从「有几集放不了」变成「十分钟都放不了」。
     * 现在换号由整条链统一决定：v5 门空答就往 tab 门走，两道门都空答才换号，
     * 而且换号有冷却。
     */
    @Test fun anEmptyV5DoorDoesNotBurnTheRegistrationQuotaByItself() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asks=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                // v5 门整轮两问都空答。
                V5_PATH -> { asks.incrementAndGet(); "" }
                // tab 门答得出来：说明这个身份是好的，只是 v5 门那一条路被站方拦了。
                TAB_PATH -> tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        // v5 门空答不换号：整个过程只注册过一次（配额不能白烧）。
        assertEquals("v5 门空答不该自己换身份",1,registrations.get())
        assertEquals("v5 门问了两轮",2,asks.get())
    }

    /**
     * tab 取址门现在要用 **v5 签名**（2026-11-23 实测，别改回去）。
     *
     * 站方在这一天改了要求：这条 GET 的头里只带 x-khronos / x-helios / x-medusa 三个，
     * 不再有 x-argus / x-gorgon，也没有 POST 才有的 x-ss-stub / Content-Type；
     * query 里的设备字段用 v5 那套（version_code 74332 / vivo_8662_64 / PGT-AN10）。
     * 用错签名（551 Argus 的 v3 形态、v4 signPlayback 形态）一律回 HTTP 200 + 0 字节 ——
     * 2026-11-23 实测：v5 签名这一套答出 21684 字节的完整模型，另外两套仍是 0 字节。
     */
    @Test fun theTabDoorAsksWithTheV5Signature() {
        var seen: okhttp3.Request?=null
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> REGISTERED
                TAB_PATH -> { seen=request; tabAnswer(inlineRendition("1080p","bytevc1")).toString() }
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        val ask=seen!!
        // 三个 v5 签名头在，v3 / v4 那套不在。
        assertTrue("x-khronos 缺失",ask.header("x-khronos")!=null)
        assertTrue("x-helios 缺失",ask.header("x-helios")!=null)
        assertTrue("x-medusa 缺失",ask.header("x-medusa")!=null)
        assertTrue("x-argus 不该在",ask.header("x-argus")==null)
        assertTrue("x-gorgon 不该在",ask.header("x-gorgon")==null)
        // POST 才有的头也不该在：空字节只是签名输入。
        assertTrue("x-ss-stub 不该在",ask.header("x-ss-stub")==null)
        assertTrue("Content-Type 不该在",ask.header("Content-Type")==null)
        assertTrue("Content-Encoding 不该在",ask.header("Content-Encoding")==null)
        // query 用 v5 那套设备字段。
        assertEquals("74332",ask.url.queryParameter("version_code"))
        assertEquals("vivo_8662_64",ask.url.queryParameter("channel"))
        assertEquals("PGT-AN10",ask.url.queryParameter("device_type"))
        assertEquals("123",ask.url.queryParameter("video_id"))
    }

    /**
     * 换号有冷却：冷却期内的集数不再换号。
     *
     * 2026-11-20：换号 = 一次注册 = 一次站方配额。配额很紧，换得太勤会把配额用光
     * （实测第 30 集起注册被拒 + 10 分钟退避），所以两次换号之间至少隔 30 秒
     * —— 与上游 0.16.10 同一个量级。
     */
    @Test fun theIdentityIsNotRotatedAgainWhileTheCooldownLasts() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH, V5_PATH, PLAYBACK_PATH, MODEL_PATH, PUBLIC_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        val afterFirst=registrations.get()
        // 同一集再来一次：公开页那条路的路径是按集号拼的，换集号会走到别的路径上。
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        // 第二集在冷却期内，不再注册新身份。
        assertEquals("冷却期内不该再换号",afterFirst,registrations.get())
    }

    /**
     * v5 取址请求里的 device_level 必须是 1，不能是 3。
     *
     * 站方按这个值决定发什么编码：3 只给 ByteVC2（电视解不了），0 和 1 给 ByteVC1（真 HEVC）。
     * 项目硬约定就是 1。2026-11-20 实测：v5 门刚接进来时这里照抄上游写死成了 3。
     */
    @Test fun theV5RequestAsksForTheLevelTheTelevisionCanDecode() {
        var sent=""
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> REGISTERED
                V5_PATH -> {
                    val buffer=okio.Buffer()
                    request.body?.writeTo(buffer)
                    sent=java.util.zip.GZIPInputStream(buffer.inputStream()).readBytes().toString(Charsets.UTF_8)
                    v5Answer(inlineRendition("1080p","bytevc1")).toString()
                }
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        repo.stream("456","123")
        assertTrue("v5 请求必须带 device_level 1，实际：$sent",sent.contains("\"device_level\":1"))
    }

    @Test fun streamAsksTheEndpointTheAppItselfUsesFirst() {
        val paths=requestPaths()
        val repo=repository(tab=tabAnswer(inlineRendition("1080p","bytevc1")).toString()) { request ->
            paths+=request.url.encodedPath
            // v5 门此刻空答（站方对旧门就是这个样子），所以它被问过，但老门一个都不许问。
            if(request.url.encodedPath==V5_PATH) "" else throw AssertionError("the retired doors must not be asked while the new door answers")
        }
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        assertTrue(result.url,result.url.startsWith(PLAIN_HOST))
        // 老的三道门一个都没走。
        assertTrue(paths.toString(),paths.none { it==MODEL_PATH || it==PUBLIC_PATH || it==PLAYBACK_PATH })
    }

    /**
     * 取址请求带着注册身份和真签名。
     *
     * 2026-11-11：请求发往官方 App 现在用的那条 GET 路。身份是一次性凭证，所以身份得写在
     * query 上；签名头也换成了真的 551 Argus / Ladon —— 占位签名（时间戳的 base64）会被
     * 站方软拦截成 HTTP 200 + 0 字节。
     *
     * 2026-11-23：站方又改了一次 —— 这条 GET 现在用 **v5 签名**（只三个头），
     * query 里的客户端版本也换成 v5 那一档。详见 [theTabDoorAsksWithTheV5Signature]。
     */
    @Test fun thePlaybackRequestCarriesTheRegisteredIdentityAndTheSignature() {
        val queries=mutableListOf<String>()
        val headers=mutableListOf<String>()
        // The interceptor records the query and the headers of the playback request.
        val recording=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request()
            if(request.url.encodedPath==TAB_PATH) {
                queries+=request.url.query.orEmpty()
                headers+=request.headers.names().joinToString(",")
            }
            val body=when(request.url.encodedPath) {
                REGISTER_PATH -> REGISTERED
                TAB_PATH -> tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        recording.stream("456","123")
        assertEquals(1,queries.size)
        assertTrue(queries.first(),queries.first().contains("device_id=3313301318833834"))
        assertTrue(queries.first(),queries.first().contains("iid=3313301318833834"))
        // cdid 是注册 body 里那个身份的一部分，取址 query 也得带上它。
        assertTrue(queries.first(),queries.first().contains("cdid="))
        // 这条 GET 把参数全写在 query 上，body 是空的。
        assertTrue(queries.first(),queries.first().contains("video_id=123"))
        // 2026-11-23 起这条门改用 v5 那一档客户端资料（74332 / 7.4.3.32）。
        assertTrue(queries.first(),queries.first().contains("version_name=7.4.3.32"))
        // 真签名现在是 v5 的三个头：时钟、Helios、Medusa。
        for(header in listOf("X-Khronos","X-Helios","X-Medusa"))
            assertTrue(header,headers.first().contains(header,ignoreCase=true))
        // 无正文，所以没有 x-ss-stub；v3 / v4 那套签名头也不该再出现。
        assertFalse(headers.first().contains("X-Ss-Stub",ignoreCase=true))
        assertFalse(headers.first().contains("X-Argus",ignoreCase=true))
        assertFalse(headers.first().contains("X-Gorgon",ignoreCase=true))
    }



    /**
     * The screen resolution is part of the query, so it has to be encoded the way the app does.
     *
     * 站方 App 的编码器（`encodeURIComponent` + 显式转 `!'()`）**不转义** `*`，
     * 所以 `resolution=1280*2772` 的星号原样留在 query 上。
     * 2026-11-11 之前这里转成了 %2A —— 那时用的是占位签名，服务端不校验 query 字节；
     * 换成真签名后query 的每一个字节都要跟上游一致，所以只能照抄上游。
     */
    @Test fun thePlaybackQueryEncodesTheScreenResolutionLikeTheAppDoes() {
        assertEquals("1280*2772",ContentRepository.playbackEncode("1280*2772"))
        assertEquals("wifi",ContentRepository.playbackEncode("wifi"))
        assertEquals("%E4%B8%AD%E6%96%87",ContentRepository.playbackEncode("中文"))
    }

    /**
     * 播放模型里内联的档位直接播，不再去取第二个地址。
     *
     * 老形状是指向第二个地址、要再去问一次的；今天回来的回答自己就带着地址，
     * 再去问第二个地址就是白问一次。
     */
    @Test fun theInlineRenditionsArePlayedWithoutASecondAddress() {
        val paths=requestPaths()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            paths+=path
            val body=when(path) {
                REGISTER_PATH -> REGISTERED
                TAB_PATH -> tabAnswer(
                    inlineRendition("360p","bytevc1"),
                    inlineRendition("1080p","bytevc1")).toString()
                // v5 门答得出，档位就在回答里（2026-11-16 起它才是还在答的那道门）。
                V5_PATH -> v5Answer(
                    inlineRendition("360p","bytevc1"),
                    inlineRendition("1080p","bytevc1")).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        // 只有注册与 v5 门这两个请求走了出去 —— 内联档位直接播，没有第二个取址地址的请求。
        assertEquals(listOf(REGISTER_PATH,V5_PATH),paths)
    }

    /**
     * 地址取一次就留着。
     *
     * 注册身份是一次性凭证，所以同一个身份第二次取址就回 0 字节（2026-11-05 实测：同一个
     * 身份十次取址只有第一次有回答）。取回来的地址留在缓存里，第二集直接用它，
     * 不再花一次注册。
     */
    @Test fun theAddressIsFetchedOnceAndThenKept() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH -> tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                // v5 门是现在还在答的那道门（2026-11-16 起），它答得出就不该再去问老门。
                V5_PATH -> v5Answer(inlineRendition("1080p","bytevc1")).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        repo.stream("456","123")
        repo.stream("456","123")
        // 地址留下来了，所以第二集不花钱：不再注册一次。
        assertEquals("the address is kept, so the second episode does not register again",1,registrations.get())
    }

    /**
     * 空答之后要接着问同一个身份，不能一次空答就换号。
     *
     * 2026-11-15 实测：站方发的号**有一半是坏的**（坏号对任何一集都只回
     * HTTP 200 + 0 字节，而且不会自己变好），但**好号是可以跨集长期复用的**
     * （同一个号连取 60 集全部成功）。
     *
     * 所以一次空答不足以判定这个号坏了 —— 先用同一个号再问一次；
     * 只有整轮都空才换号。换了号也别把旧号弄丢 —— 万一新号也坏呢。
     */
    @Test fun anEmptyAnswerIsFollowedByAnotherAskWithTheSameIdentity() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asks=java.util.concurrent.atomic.AtomicInteger()
        // v5 门是第一道门，它自己也会换号（2026-11-20 实测：v5 门空答就换号重试）。
        // 所以这里记下 tab 门开始时的注册数，量的只是 tab 门那一轮的行为。
        val registrationsWhenTabStarted=java.util.concurrent.atomic.AtomicInteger(-1)
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH -> {
                    if(registrationsWhenTabStarted.get()<0) registrationsWhenTabStarted.set(registrations.get())
                    // 第一轮两个域都空答，第二轮主域就答了。
                    if(asks.incrementAndGet()<=2) "" else tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                }
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        // 第一轮两个域各问一次（两次空答），第二轮主域就答了。
        assertEquals("一轮空答两问，第二轮答出",3,asks.get())
        // 空答不该立刻换身份：那次空答之后注册数没有增加 —— 还是同一个身份（好号要留着跨集复用）。
        assertEquals("空答不该立刻换身份 —— 好号要留着跨集复用",0,registrations.get()-registrationsWhenTabStarted.get())
    }

    /**
     * 一个身份整轮都空答，就换一个新身份。
     *
     * 站方发的号大约一半是坏的，坏号是永久的（实测隔 30 秒再问还是全空），
     * 所以这个号不会再好了 —— 丢掉它、重新注册一个，换到好号就接着放。
     */
    @Test fun anIdentityThatKeepsAnsweringEmptyIsReplaced() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asks=java.util.concurrent.atomic.AtomicInteger()
        // v5 门自己也会换号（2026-11-20），所以这里从 tab 门开始时算起。
        val registrationsWhenTabStarted=java.util.concurrent.atomic.AtomicInteger(-1)
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH -> {
                    if(registrationsWhenTabStarted.get()<0) registrationsWhenTabStarted.set(registrations.get())
                    // 第一个号整轮都空答（两轮 × 两个域 × 三套形态 = 六次）；换号之后第七问就答了。
                    if(asks.incrementAndGet()<=6) "" else tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                }
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        // 坏号要换掉：tab 门那一整轮都空答之后换了新身份 —— 正好多注册一个身份。
        assertEquals("整轮空答就该换身份",1,registrations.get()-registrationsWhenTabStarted.get())
    }

    /**
     * 全是坏号时，换号是有上限的。
     *
     * 换号要花站方的发号配额，不能没完没了地换下去；换够了还是答不出来，
     * 就如实报「播放接口返回空内容」。
     *
     * 2026-11-20：一集最多两个身份（原来的 + 换的一个），两次换号之间还有冷却，
     * 所以一轮检测注册次数是个位数，不是上百次。
     */
    @Test fun everyIdentityIsBadAndTheAttemptIsBounded() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asks=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH -> { asks.incrementAndGet(); "" }
                // 老门和公开页也都答不出东西：这里要验的是「别没完没了地换号」。
                PLAYBACK_PATH,MODEL_PATH,PUBLIC_PATH -> ""
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        // tab 门每个身份问一轮：两个域 × 三套形态（v5 签名 + 上游 v4 形态 + 我们自己那套 551 Argus）。
        val perIdentity=ContentRepository.PLAYBACK_HOSTS.size*3
        assertEquals("每个身份在 tab 门问一轮（两个域 × 三套形态）",
            perIdentity*ContentRepository.PLAYBACK_IDENTITY_ROUNDS,asks.get())
        // 换号有上限：一集最多换一次 —— 注册次数是个位数，不是上百次。
        assertEquals("换号次数要有上限，实际 ${registrations.get()}",2,registrations.get())
    }

    /**
     * 同一个身份连着取很多集，只注册一次。
     *
     * 这是「放不了下一集」的根因：站方给同一台设备发号是有配额的，
     * 2026-11-15 实测每集换一个身份连打 60 集时，第 30 集起注册就被拒
     * （RegistrationUnavailableException + 10 分钟退避），
     * 于是从那一集起所有集都放不了。
     *
     * 同一个身份连取 60 集实测全部成功 —— 所以身份要跨集复用。
     */
    @Test fun oneIdentityServesManyEpisodes() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val asked=java.util.concurrent.atomic.AtomicReference("123")
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTERED }
                TAB_PATH -> tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                // v5 门是现在还在答的那道门（2026-11-16 起）：它答得出，身份就能一直复用下去。
                // v5 门按集 id 精确匹配，所以回答要挂在当前被问的那一集上。
                V5_PATH -> v5AnswerFor(asked.get(),inlineRendition("1080p","bytevc1")).toString()
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        // 三十集 —— 正好是旧实现里注册配额被打爆的那个位置。
        for(episode in 9001..9030) { asked.set(episode.toString()); repo.stream("456",episode.toString()) }
        assertEquals("身份要跨集复用，不能每集重新注册",1,registrations.get())
    }

    /**
     * 注册被拒要说「注册没成功」，不能被空答盖成「空内容」。
     *
     * 注册被拒是站点现在不发设备给这个客户端（长退避），不是这一集没有片源。
     * 之前它被当成一次普通失败继续重试，最后以「空内容」的形式掉到公开页 ——
     * 电视上放 10 秒试看然后报「播放失败」，用户完全看不出是注册的事。
     */
    @Test fun aRefusedRegistrationIsNotHiddenBehindAnEmptyAnswer() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); REGISTER_REFUSED }
                TAB_PATH -> ""
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertTrue(e.javaClass.simpleName,e is RegistrationUnavailableException)
        // 注册被拒就不要再接着问：再问只会把限流拉长。
        assertEquals("注册被拒就不该再问",1,registrations.get())
    }

    /**
     * A registration that failed is not retried on every attempt.
     *
     * The person turning the set on must not pay for a registration attempt on every episode,
     * so a failed registration is remembered for a while - and only as an attempt that is not
     * repeated, not as a verdict.
     *
     * The window is measured from the moment the attempt *failed*, not from the moment it
     * started: an attempt that took twenty seconds to fail has already spent its window.
     */
    @Test fun aFailedRegistrationIsNotRetriedInsideTheSameWindow() {
        var now=1_000_000L
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); throw java.net.ConnectException("timeout") }
                PLAYBACK_PATH -> REFUSED
                MODEL_PATH -> ""
                else -> ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build(),{ now })
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("the registration is not repeated inside the window",1,registrations.get())
        // The window is short enough that the next attempt is a real one - a minute was long
        // enough for every attempt inside it to be answered with the public page's sample.
        assertTrue(ContentRepository.PLAYBACK_REGISTRATION_RETRY_MS<=10_000L)
        now+=ContentRepository.PLAYBACK_REGISTRATION_RETRY_MS
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals(2,registrations.get())
    }

    /**
     * A registration that stalled is tried again on a fresh connection.
     *
     * Measured 2026-11-01 on the TV: the connection to the registration host sat still for
     * 10.04 s and 15.03 s, and the answer that finally came was 155 ms past the deadline the
     * lookup used. A stalled connection does not come back by being asked again on the same
     * socket - the pooled connections are thrown away and the request goes out on a new one,
     * which can land on another edge (that one was answered in 215 ms).
     *
     * A connection that was *refused* is talking to a host that is not there, so it is not
     * tried twice: the answer would be the same one more time.
     */
    @Test fun aStalledRegistrationIsTriedAgainOnAFreshConnection() {
        val registrations=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            val body=when(path) {
                REGISTER_PATH -> { registrations.incrementAndGet(); throw java.net.SocketTimeoutException("timeout") }
                PLAYBACK_PATH -> REFUSED
                MODEL_PATH -> ""
                else -> ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("the stalled registration is tried again on a new connection",2,registrations.get())
    }

    /**
     * 注册回答里没有状态字段，而那就是成功。
     *
     * 真实的回答本身就是身份 —— server_time、两个号码、一个设备令牌 —— 没有 code。
     * 把没出现的字段读成拒绝，会把每一次成功的注册都扔掉：取址请求从来没带着身份出去过。
     */
    @Test fun aRegistrationAnswerWithoutAStatusFieldIsStillAnIdentity() {
        val queries=mutableListOf<String>()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            if(path==TAB_PATH) queries+=request.url.query.orEmpty()
            val body=when(path) {
                REGISTER_PATH -> REGISTERED
                TAB_PATH -> tabAnswer(inlineRendition("1080p","bytevc1")).toString()
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        assertEquals("1080P",result.quality)
        assertEquals("the playback request goes out with the registered identity",1,queries.size)
        assertTrue(queries.first(),queries.first().contains("device_id=3313301318833834"))
        assertTrue(queries.first(),queries.first().contains("iid=3313301318833834"))
    }

    /**
     * A registration that says it failed is not an identity.
     *
     * The other end of the same reading: a status field that is there and says otherwise is a
     * refusal, and the playback request must not go out with an identity that was never granted.
     */
    @Test fun aRegistrationThatIsRefusedIsNotUsedAsAnIdentity() {
        val paths=requestPaths()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            paths+=path
            val body=when(path) {
                REGISTER_PATH -> REGISTER_REFUSED
                PLAYBACK_PATH -> REFUSED
                MODEL_PATH -> ""
                else -> ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertTrue(paths.toString(),paths.none { it==PLAYBACK_PATH })
    }

    /**
     * 老的三道门依次退到公开页。
     *
     * 2026-11-10 起新门（App 自己用的那条 GET 路）在最前面；它空答的时候才是老的签名门，
     * 签名门也什么都没带回来才轮到公开页 —— 公开页只有 10 秒试看，是最后一条路。
     */
    @Test fun streamTriesTheSignedEndpointBeforeFallingBackToThePublicPage() {
        val paths=requestPaths()
        val repo=repository { request -> paths+=request.url.encodedPath; if(request.url.encodedPath==MODEL_PATH) REFUSED else """{"contentUrl":"https://hongguoduanju.com/video/public/123/360p.mp4"}""" }
        repo.stream("456","123")
        // The whole wave goes to the signed endpoint; the public page is the second door, and it
        // is only opened once the wave has come back with nothing usable.
        assertEquals(SignedRetryPolicy.WAVE_SIZE,paths.count { it==MODEL_PATH })
        // 新门在最前面：它空答之后才是签名门和公开页。
        assertTrue(paths.toString(),paths.indexOf(TAB_PATH)<paths.indexOf(MODEL_PATH))
        assertEquals(listOf("/player/456/123"),paths.filter { it!=MODEL_PATH && it!=TAB_PATH && it!=V5_PATH })
    }

    @Test fun streamFallsBackToThePublicPlayerPage() {
        val repo=playerRepository("""{"contentUrl":"https://hongguoduanju.com/video/public/123/360p.mp4"}""")
        val result=repo.stream("456","123",1080)
        assertEquals("https://hongguoduanju.com/video/public/123/360p.mp4",result.url)
        assertEquals("360P",result.quality)
        assertNull("public source is not CENC encrypted",result.key)
    }

    /**
     * The signed endpoint now answers HTTP 200 with a *zero-byte* body rather than a parseable
     * error - and it does so to roughly half of the attempts, not to all of them.
     *
     * `JSONObject("")` throws org.json.JSONException, which is a RuntimeException - an
     * `IOException`-only catch let it escape and the public-page fallback below never ran, so the
     * TV showed nothing at all instead of the first three episodes. The endpoint's answer also
     * changes from one attempt to the next, so one empty answer is not the end of the road: the
     * request is made again, and only a run of empty answers gives up on the signed path.
     */
    @Test fun emptySignedBodyStillReachesThePublicPageFallback() {
        val paths=requestPaths()
        val repo=repository { request ->
            paths+=request.url.encodedPath
            when(request.url.encodedPath) {
                MODEL_PATH -> ""      // exactly what the server sends today
                "/player/456/123" -> """{"contentUrl":"https://hongguoduanju.com/video/public/123/360p.mp4"}"""
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
        }
        val result=repo.stream("456","123",1080)
        // The signed endpoint is asked more than once before the public page is tried.
        assertTrue("the signed endpoint is asked more than once before the public page is tried",paths.size>=2)
        assertEquals("https://hongguoduanju.com/video/public/123/360p.mp4",result.url)
        assertEquals("360P",result.quality)
    }

    /** Whatever the signed attempt died of, the failure the user sees must be the fallback's. */
    @Test fun emptySignedBodyReportsTheFallbackFailureNotTheJsonError() {
        val repo=repository { request ->
            if(request.url.encodedPath==MODEL_PATH) "" else "<html>没有资源</html>"
        }
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("播放地址暂不可用",e.message)
        assertTrue(e.suppressed.orEmpty().joinToString { it.message.orEmpty() },
            e.suppressed.orEmpty().any { it is org.json.JSONException || it is EmptySignedAnswerException })
    }

    /**
     * A dead network must not be asked twice.
     *
     * The signed endpoint sits on the same host as the registered one and the public player
     * page is another door to the same site, so when the network itself is gone all of them
     * are the same dead network. Asking them anyway doubled the silence before the user
     * learned that the episode cannot be played, and the retry counter does not start until
     * the attempt returns.
     */
    @Test fun aDeadNetworkDoesNotAskThePublicPageAsWell() {
        val paths=requestPaths()
        // The registration answers; the network dies on the playback request itself.
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request(); val path=request.url.encodedPath
            if(path!=REGISTER_PATH) { paths+=path; throw java.net.ConnectException("timeout") }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(REGISTERED.toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertFalse("the public page is the same dead network",paths.any { it==PUBLIC_PATH })
        assertFalse("the signed wave is the same dead network",paths.any { it==MODEL_PATH })
        // The failure still says what it was: a network failure, not a refusal.
        assertTrue(e.javaClass.simpleName,e is AddressLookupException)
        assertTrue(e.javaClass.simpleName,e.cause is java.net.ConnectException)
    }

    /** A dropped handshake is the case that used to sit there for the whole connect timeout. */
    @Test fun aDroppedHandshakeDoesNotAskThePublicPageAsWell() {
        val paths=requestPaths()
        val repo=repository(register={ throw java.net.SocketTimeoutException("timeout") }) { request ->
            paths+=request.url.encodedPath; throw java.net.SocketTimeoutException("timeout")
        }
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertFalse("the public page is the same dead network",paths.any { it==PUBLIC_PATH })
        assertFalse("the signed wave is the same dead network",paths.any { it==MODEL_PATH })
    }

    /** A lookup the person called off must not turn into another request for nobody. */
    @Test fun aCancelledLookupDoesNotAskThePublicPageAsWell() {
        val paths=requestPaths()
        val repo=repository(register={ throw CancelledException() }) { request ->
            paths+=request.url.encodedPath; throw CancelledException()
        }
        assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertFalse("a called-off lookup must not ask the public page as well",paths.any { it==PUBLIC_PATH })
        assertFalse("a called-off lookup must not ask the signed wave as well",paths.any { it==MODEL_PATH })
    }

    /**
     * The address lookup has its own deadlines.
     *
     * The video transport has to carry 512 KiB chunks of a whole episode, so its connect
     * timeout cannot be tightened. An address lookup is one small JSON, and the person is
     * looking at 「正在获取播放地址…」 while it runs - the retry counter does not start until it
     * comes back, so every second here is a second before the first retry.
     *
     * The call timeout is the one that matters: it bounds the whole lookup, every route
     * included, and it is what the person is waiting for.
     */
    @Test fun theAddressLookupHasItsOwnShortDeadlines() {
        val client=ContentRepository.addressHttpClient()
        assertEquals(5_000,client.connectTimeoutMillis)
        assertEquals(10_000,client.callTimeoutMillis)
    }

    /**
     * OkHttp's own retry stays on.
     *
     * These hosts resolve to several addresses and not all of them answer - one black hole
     * among them must not kill the lookup, or the episode stops playing for a reason nobody can
     * see. The wait is bounded by the call timeout instead.
     */
    @Test fun theAddressLookupStillLetsOkHttpTryAnotherAddress() {
        assertTrue(ContentRepository.addressHttpClient().retryOnConnectionFailure)
    }

    /** An injected client keeps its interceptors, so a test double still answers the lookup. */
    @Test fun theAddressLookupKeepsTheInterceptorsOfTheClientItIsBuiltFrom() {
        val base=OkHttpClient.Builder().addInterceptor { chain -> chain.proceed(chain.request()) }.build()
        val address=ContentRepository.addressHttpClient(base)
        assertEquals(5_000,address.connectTimeoutMillis)
        assertTrue("the interceptors have to survive the shorter deadlines",address.interceptors.isNotEmpty())
    }

    @Test fun streamUnescapesJsonSlashEscapesInEmbeddedUrl() {
        val repo=playerRepository("""{"contentUrl":"https:\u002F\u002Fhongguoduanju.com\u002Fvideo\u002Fpublic\u002F123\u002F360p.mp4"}""")
        assertEquals("https://hongguoduanju.com/video/public/123/360p.mp4",repo.stream("456","123").url)
    }

    @Test fun streamDropsRangeParameterThatWouldTruncatePlayback() {
        val repo=playerRepository("""{"contentUrl":"https://example.com/v.mp4?a=1&Range=bytes%3D0-1"}""")
        assertEquals("https://example.com/v.mp4?a=1",repo.stream("456","123").url)
    }

    @Test fun streamFallsBackToMainUrlAndLabelsOverLimitResolution() {
        val repo=playerRepository("""{"main_url":"https://hongguoduanju.com/video/public/123/720p.mp4"}""")
        val result=repo.stream("456","123",480)
        assertEquals("https://hongguoduanju.com/video/public/123/720p.mp4",result.url)
        assertEquals("720P（兼容资源）",result.quality)
    }

    @Test fun playerPageWithoutAnyPlayableUrlIsAnErrorNotSilentAudio() {
        assertThrows(IOException::class.java) { playerRepository("<html>没有资源</html>").stream("456","123") }
    }

    @Test fun missingEpisodeExplainsThatOnlyTheFirstThreeAreHosted() {
        // The registration answers, so the playback request is really made and refused; the
        // public page is what says that this episode is not hosted.
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request()
            val isRegister=request.url.encodedPath==REGISTER_PATH
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if(isRegister) 200 else 404).message("x")
                .body((if(isRegister) REGISTERED else "").toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("该来源每部剧只提供前 3 集，本集暂无资源",e.message)
    }

    /**
     * The signed endpoint answers an empty body to about half of the attempts.
     *
     * Measured 2026-10-27 against the live endpoint: the same request, the same device identity
     * and the same signature come back with a zero-byte body on roughly every second attempt.
     * One attempt is therefore not enough - the app has to ask again before it concludes anything
     * about the episode.
     */
    @Test fun aWaveInWhichSomeAttemptsAreRefusedStillFindsTheEpisode() {
        // Half the wave is refused, which is what the live endpoint does; the other half answers.
        val attempts=java.util.concurrent.atomic.AtomicInteger()
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val path=chain.request().url.encodedPath
            val body=when {
                path==REGISTER_PATH -> REGISTERED
                path==PLAYBACK_PATH -> REFUSED
                path==TAB_PATH -> ""
                path==MODEL_PATH -> { if(attempts.getAndIncrement()%2==0) "" else """{"code":0,"data":{"video_model":"{\"fallback_api\":\"$FALLBACK\"}"}}""" }
                path=="/video/fplay/1/x" -> """{"video_info":{"data":{"key_seed":"$KEY_SEED","video_list":{"video_5":${rendition("1080p","bytevc1")}}}}}"""
                path==V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${chain.request().url}")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())
        val result=repo.stream("456","123")
        // An empty answer is a refusal of that attempt, not a verdict on the episode: the answer
        // that came back is the one that counts, so nothing here may conclude "no such episode".
        assertEquals("1080P",result.quality)
    }

    /**
     * The public player page only hosts the first three episodes.
     *
     * So falling back to it after the signed endpoint refused an attempt turns 「这一集暂时取不到
     * 地址」 into 「这部剧只有 3 集」 - a permanent-sounding verdict about the whole show, drawn
     * from a page that never had the episode in the first place.
     */
    @Test fun anEmptySignedAnswerDoesNotBlameTheShowForHavingOnlyThreeEpisodes() {
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val path=chain.request().url.encodedPath
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if(path==MODEL_PATH||path==REGISTER_PATH) 200 else 404).message("x")
                .body((if(path==REGISTER_PATH) REGISTERED else "").toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("播放接口返回空内容",e.message)
        assertFalse("the show must not be blamed for having only three episodes",e.message.orEmpty().contains("3 集"))
    }

    @Test fun otherStatusesKeepThePlainHttpError() {
        // The registration answers, so the 503 below is the playback request's own status and
        // has to reach the person as it is.
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            val request=chain.request()
            val isRegister=request.url.encodedPath==REGISTER_PATH
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if(isRegister) 200 else 503).message("error")
                .body((if(isRegister) REGISTERED else "").toResponseBody()).build()
        }.build())
        val e=assertThrows(IOException::class.java) { repo.stream("456","123") }
        assertEquals("内容请求失败（HTTP 503）",e.message)
    }

    /**
     * The repository the playback tests drive.
     *
     * The two endpoints that came with the registered playback path answer here by default: the
     * registration hands back an identity, and the playback endpoint refuses - which is what
     * leaves the signed path and the public page to be tested. A test that wants to exercise the
     * registered path itself passes its own answer.
     */
    private fun repository(
        clock: () -> Long = System::currentTimeMillis,
        playback: String = REFUSED,
        tab: String = "",
        register: (Request) -> String = { REGISTERED },
        appSearch: (Request) -> String = { "" },
        respond: (Request) -> String
    ) = ContentRepository(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                REGISTER_PATH -> register(request)
                PLAYBACK_PATH -> playback
                TAB_PATH -> tab
                APP_SEARCH_PATH -> appSearch(request)
                else -> respond(request)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build(),clock
    )

    private fun failingRepository(code: Int) = ContentRepository(
        OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("error").body("".toResponseBody()).build()
        }.build()
    )

    private fun rankPayload(page: Int = 1, totalPages: Int = 2, id: String = "123", title: String = "测试漫剧", rank: Int? = null, heat: String = "") = JSONObject()
        .put("isSuccess",true)
        .put("rankList",JSONArray().put(JSONObject().put("seriesId",id).put("title",title)
            .put("cover","https:\\u002F\\u002Fexample.com\\u002Fcover.jpg")
            .put("episodeCount",12).put("tags",JSONArray().put("玄幻"))
            .apply { if(rank!=null) put("rank",rank); if(heat.isNotEmpty()) put("heatText",heat) }))
        .put("pagination",JSONObject().put("pageNum",page).put("totalPages",totalPages))

    private fun show(id: String, title: String) = Series(id, title, "https://example.com/$id.jpg", "", "", "")

    private fun script(name: String, args: JSONArray) =
        "<script data-fn-name=\"$name\" data-fn-args=\"${args.toString().replace("&","&amp;").replace("\"","&quot;")}\"></script>"

    private fun currentRank(payload: JSONObject, route: Route = Route.COMIC_DRAMA) = script("mergeLoaderData",JSONArray()
        .put(HotRank.routeKey(route)).put(JSONArray().put(JSONObject().put("key","content")
            .put("routerDataFnName","p").put("routerDataFnArgs",JSONArray().put(payload.toString())))))

    /** A board as the site serves it: the router data says which board it is, then the payload. */
    private fun boardPage(route: Route, payload: JSONObject, page: Int = 1, updated: String = "") =
        """<script>_ROUTER_DATA={"loaderData":{"${HotRank.routeKey(route)}":{"rankKey":"${route.rankKey}","pageNum":$page${if(updated.isEmpty()) "" else ",\"updatedText\":\"$updated\""}}}};</script>"""+currentRank(payload,route)

    @Test fun theBoardKeepsItsSourceRankHeatAndUpdate() {
        val payload=rankPayload(2,5,rank=23,heat="5746万热度")
        val board=HotRank.parse(boardPage(Route.COMIC_DRAMA,payload,2,"9月22日已更新"),2,Route.COMIC_DRAMA)
        assertEquals(RankPosition(23,"5746万热度"),board.positions["123"])
        assertEquals(5,board.totalPages)
        assertEquals("9月22日已更新",board.updatedText)
    }

    @Test fun missingRankIsNotInvented() {
        val board=HotRank.parse(boardPage(Route.COMIC_DRAMA,rankPayload(5,5)),5,Route.COMIC_DRAMA)
        assertEquals(RankPosition(null,""),board.positions["123"])
    }

    @Test fun renderedRankingPreservesPageTwoRankAndHeat() {
        val html="""<script>_ROUTER_DATA={"loaderData":{"rank_hot-comic-drama/page":{"rankKey":"comic","pageNum":2,"updatedText":"今日已更新"}}};</script>
                <article aria-labelledby="rank-title-123"><span class="pc-badge-number-example">21</span>
                <h2 id="rank-title-123">漫剧</h2><p class="pc-metrics-example"><span>5746万热度</span></p></article>
                <nav aria-label="榜单分页"><a href="/rank/hot-comic-drama">1</a><span aria-current="page">2</span><a href="/rank/hot-comic-drama?page=5">5</a></nav>"""
        val board=HotRank.parse(html,2,Route.COMIC_DRAMA)
        assertEquals(RankPosition(21,"5746万热度"),board.positions["123"])
        assertEquals(5,board.totalPages)
        assertEquals("今日已更新",board.updatedText)
    }

    @Test fun rankingRejectsUnexpectedPageInsteadOfShowingWrongRanks() {
        assertThrows(IOException::class.java) {
            HotRank.parse(boardPage(Route.COMIC_DRAMA,rankPayload(1,5)),2,Route.COMIC_DRAMA)
        }
    }

    @Test fun renderedLastPageCountsCurrentPageWithoutAnAnchor() {
        val html="""<script>_ROUTER_DATA={"loaderData":{"rank_hot-comic-drama/page":{"rankKey":"comic","pageNum":5}}};</script>
                <article aria-labelledby="rank-title-123"><span class="pc-badge-number-example">81</span><h2 id="rank-title-123">漫剧</h2></article>
                <nav aria-label="榜单分页"><a href="/rank/hot-comic-drama?page=4">4</a><span aria-current="page">5</span></nav>"""
        val board=HotRank.parse(html,5,Route.COMIC_DRAMA)
        assertEquals(5,board.totalPages)
    }

    @Test fun legacyRankIsStillSupported() {
        val html=script("r",JSONArray().put("rank_hot-comic-drama/page").put("content").put(rankPayload()))
        assertTrue(HotRank.parse(html,1,Route.COMIC_DRAMA).items.isNotEmpty())
    }

    @Test fun aBoardOfAnotherRouteIsNotReadAsThisOne() {
        val html=script("r",JSONArray().put("rank_hot-real-drama/page").put("content").put(rankPayload()))
        assertThrows(IOException::class.java) { HotRank.parse(html,1,Route.COMIC_DRAMA) }
    }

    @Test fun aRejectedBoardRemainsAnError() {
        val html=boardPage(Route.COMIC_DRAMA,rankPayload().put("isSuccess",false))
        assertThrows(IOException::class.java) { HotRank.parse(html,1,Route.COMIC_DRAMA) }
    }

    @Test fun renderedBoardWorksWhenStreamedPayloadIsMissing() {
        val html="""<script>_ROUTER_DATA={"loaderData":{"rank_hot-comic-drama/page":{"rankKey":"comic","pageNum":2}}};</script>
                <article aria-labelledby="rank-title-123"><a href="/detail?series_id=123"><img src="https://example.com/a.jpg"></a>
                <h2 id="rank-title-123">测试 &amp; 漫剧</h2><p class="pc-description-example">简介</p><p class="pc-metrics-example">123万热度</p></article>
                <nav aria-label="榜单分页"><a href="/rank/hot-comic-drama?page=1">1</a><span aria-current="page">2</span><a href="/rank/hot-comic-drama?page=3">3</a></nav>"""
        val board=HotRank.parse(html,2,Route.COMIC_DRAMA)
        assertEquals("测试 & 漫剧",board.items.single().title)
        assertEquals("https://example.com/a.jpg",board.items.single().cover)
        assertEquals(3,board.totalPages)
    }

    @Test fun theRealBoardIsReachedAtItsOwnPath() {
        val repo=repository { request ->
            assertEquals("/rank/hot-real-drama",request.url.encodedPath)
            val page=request.url.queryParameter("page")?.toInt() ?: 1
            boardPage(Route.REAL_DRAMA,boardRows(page,20,9000-(page-1)*20,1+(page-1)*20))
        }
        val page=HotRank.page(repo.rankingList(ContentType.SHORT),1,18)
        assertEquals("第 1 部",page.items.first().title)
        assertEquals("https://example.com/1.jpg",page.items.first().cover)
        assertEquals("全 10 集",page.items.first().badge)
        assertTrue("还有下一页",page.hasMore)
    }

    /** A board page with [rows] shows, their heats falling from [topHeat] 万 one by one. */
    private fun boardRows(page: Int, rows: Int, topHeat: Int, idBase: Int, totalPages: Int = 5) = JSONObject()
        .put("isSuccess",true)
        .put("rankList",JSONArray((0 until rows).map { i ->
            JSONObject().put("seriesId",(idBase+i).toString()).put("title","第 ${idBase+i} 部")
                .put("cover","https://example.com/${idBase+i}.jpg").put("episodeCount",10)
                .put("rank",(page-1)*rows+i+1).put("heatText","${topHeat-i}万热度")
        }))
        .put("pagination",JSONObject().put("pageNum",page).put("totalPages",totalPages))

    @Test fun theShelfBoardIsFetchedFromTheSitesOwnPathsAndEveryPageOfIt() {
        val requested=mutableListOf<String>()
        val repo=repository { request ->
            val page=request.url.queryParameter("page")?.toInt() ?: 1
            requested += "${request.url.encodedPath}?$page"
            boardPage(Route.REAL_DRAMA,boardRows(page,20,9000-(page-1)*20,page*100))
        }
        val page=HotRank.page(repo.rankingList(ContentType.SHORT),1,18)
        // 整份榜单是取回来才排得出一个顺序的，所以它的每一页都要取。
        assertEquals(listOf("/rank/hot-real-drama?1","/rank/hot-real-drama?2","/rank/hot-real-drama?3","/rank/hot-real-drama?4","/rank/hot-real-drama?5"),requested)
        assertEquals(18,page.items.size)
        assertEquals("第 100 部",page.items.first().title)
    }

    @Test fun theComicShelfBoardIsItsTwoBoardsMergedIntoOneHeatOrder() {
        // 漫剧这一档是两条货架，站方没有把它们合成一张榜 —— 但热度是每部剧的数字，在每张榜上
        // 读到的都一样，所以两张榜能合成一个顺序。而且必须合成整份：分榜看是错的（漫剧榜的第 21 名
        // 比 AI 榜的第 30 名还热，分开排就把它排到后面去了）。
        val repo=repository { request ->
            val page=request.url.queryParameter("page")?.toInt() ?: 1
            when(request.url.encodedPath) {
                "/rank/hot-comic-drama" -> boardPage(Route.COMIC_DRAMA,boardRows(page,20,9000-(page-1)*20,1+(page-1)*20))
                "/rank/hot-ai-drama" -> boardPage(Route.AI_DRAMA,boardRows(page,20,8000-(page-1)*20,1001+(page-1)*20))
                else -> throw AssertionError("unexpected path "+request.url.encodedPath)
            }
        }
        val page=HotRank.page(repo.rankingList(ContentType.COMIC),1,18)
        // 一页 18 张，正好三行六列 —— 网格永远不缺最后一行。
        assertEquals(18,page.items.size)
        assertEquals(0,page.items.size%6)
        // 一页之内热度递减。
        val heats=page.items.map { HotRank.heatValue(page.ranking!!.positions[it.id]!!.heat)!! }
        assertTrue(heats.zipWithNext().all { (a,b) -> a>b })
        // 名次是这一档里的连续名次。
        assertEquals(1,page.ranking!!.positions[page.items.first().id]!!.rank)
        assertEquals(18,page.ranking!!.positions[page.items.last().id]!!.rank)
        // 第二页接着 19，不重置 —— 名次是一个顺序，不是一页一页的。
        val list=repo.rankingList(ContentType.COMIC); val second=HotRank.page(list,2,18)
        assertEquals(19,second.ranking!!.positions[second.items.first().id]!!.rank)
        // 合成的是整份榜单：AI 榜最热的那部排在漫剧榜 100 部之后，而不是排在前面。
        val all=HotRank.page(list,1,200)
        assertEquals(200,all.items.size)
        assertEquals(101,all.ranking!!.positions["1001"]!!.rank)
    }

    @Test fun aHeatTheSiteBrokeIsStillRead() {
        // 站方偶尔在数字里塞一个控制字符（实测：「5997\u0000万热度」）。读不出来的话这一行
        // 就排不进去 —— 榜单是按热度排的，排不进去等于把它扔了。
        assertEquals(59970000L,HotRank.heatValue("5997\u0000万热度"))
        assertEquals(83700000L,HotRank.heatValue("8370万热度"))
        assertEquals(120000000L,HotRank.heatValue("1.2亿热度"))
        assertEquals(null,HotRank.heatValue("热度暂无"))
        assertEquals(null,HotRank.heatValue(null))
    }

    @Test fun aBoardThatFailsDoesNotTakeTheWholeTabDown() {
        // 漫剧这一档有两个榜，一个挂了不该让整页空白：另一个照旧能看。
        val repo=repository { request ->
            val page=request.url.queryParameter("page")?.toInt() ?: 1
            when(request.url.encodedPath) {
                "/rank/hot-comic-drama" -> boardPage(Route.COMIC_DRAMA,boardRows(page,20,9000-(page-1)*20,1+(page-1)*20))
                "/rank/hot-ai-drama" -> throw IOException("boom")
                else -> throw AssertionError("unexpected path "+request.url.encodedPath)
            }
        }
        val page=HotRank.page(repo.rankingList(ContentType.COMIC),1,18)
        assertEquals(18,page.items.size)
        assertEquals("第 1 部",page.items.first().title)
    }

    @Test fun aShelfWithNoWorkingBoardAtAllFails() {
        val repo=repository { throw IOException("boom") }
        assertThrows(IOException::class.java) { repo.rankingList(ContentType.COMIC) }
    }

    @Test fun theRankingSurvivesBeingWrittenDownAndReadBack() {
        // 榜单落盘是为了「下次打开就有东西看」：用户不必等网络，也不必按刷新。
        val list=HotRank.combine(listOf(
            HotRank.Board(Route.COMIC_DRAMA,listOf(show("1","漫剧甲")),mapOf("1" to RankPosition(1,"8370万热度")),5,"10月20日已更新"),
            HotRank.Board(Route.AI_DRAMA,listOf(show("2","AI剧甲")),mapOf("2" to RankPosition(2,"7406万热度")),5,"10月20日已更新")),ContentType.COMIC)
        val decoded=HotRank.decode(HotRank.encode(list))
        assertNotNull(decoded)
        assertEquals(listOf("漫剧甲","AI剧甲"),decoded!!.items.map { it.title })
        assertEquals(RankPosition(1,"8370万热度"),decoded.positions["1"])
        assertEquals(RankPosition(2,"7406万热度"),decoded.positions["2"])
        assertEquals("10月20日已更新",decoded.updatedText)
        // 属于哪一档也要一起存下来：存不下来的话，落盘那份榜就分不清是给谁看的了。
        assertEquals(ContentType.COMIC,decoded.type)
    }

    @Test fun aRankingIsGoodForADayAndThenWorthFetchingAgain() {
        // 站方的榜一天只更新一次，所以一天取一次就够了 —— 一天取四次只是白花站的调用频率。
        val now=1_000_000L
        val list=HotRank.HotList(listOf(show("1","甲")),emptyMap(),"10月20日已更新",now,ContentType.SHORT)
        assertFalse(list.isStale(now+23*60*60*1000L))
        assertTrue(list.isStale(now+25*60*60*1000L))
    }

    @Test fun aRankingPageIsCutOutOfTheWholeList() {
        val items=(1..100).map { show(it.toString(),"第 $it 部") }
        val list=HotRank.HotList(items,items.mapIndexed { index,series -> series.id to RankPosition(index+1,"") }.toMap(),"",0L,ContentType.COMIC)
        val page=HotRank.page(list,1,36)
        assertEquals(36,page.items.size)
        assertEquals("第 1 部",page.items.first().title)
        assertEquals(3,page.ranking!!.totalPages)
        val last=HotRank.page(list,3,36)
        assertEquals(28,last.items.size)
        assertFalse(last.hasMore)
    }

    /**
     * 站方搜索接口的回应。
     *
     * 2026-10-22 起站方把搜索页改成了纯前端渲染，数据改由 `/api/search/result?query=…` 下发，
     * 字段形状和当年 SSR 那份一样（`searchList[].video_data.*`）。
     */
    private fun searchPage(vararg rows: String) =
        """{"searchList":[${rows.joinToString(",")}],"totalCount":"${rows.size}","pageNum":1,"hasMore":false}"""

    private fun searchPaged(hasMore: Boolean, pageNum: Int, vararg rows: String) =
        """{"searchList":[${rows.joinToString(",")}],"totalCount":"${rows.size}","pageNum":$pageNum,"hasMore":$hasMore}"""

    private fun searchRow(id: String, title: String, episodes: Int = 8) =
        """{"video_data":{"series_id":"$id","series_title":"$title","episode_cnt":$episodes}}"""

    /** 站方的联想建议：字段形状和搜索结果不是一回事，剧 id 藏的地方也不同。 */
    private fun suggestionPage(vararg rows: String) = """{"suggestionList":[${rows.joinToString(",")}]}"""

    private fun suggestionRow(id: String, title: String, episodes: Int = 322, wordType: String = "short_play_name") =
        """{"name":"$title","keyword":"$id","word_type":"$wordType","video_data":{"series_id":"$id","series_title":"$title","episode_cnt":$episodes,"series_cover":"https://example.com/$id.jpg"}}"""

    /** video_data 空着的那一行：站方给同一部剧的第二个条目，详情页是 404。 */
    private fun suggestionRowWithoutData(id: String, title: String) =
        """{"name":"$title","keyword":"$id","word_type":"short_play_name","video_data":{}}"""

    /** 两条路分别作答；站方对它们给的是完全不同的东西。 */
    private fun searchAndSuggestion(result: String, suggestion: String) = repository { request ->
        when(request.url.encodedPath) {
            "/api/search/result" -> result
            "/api/search/suggestion/" -> suggestion
            V5_PATH -> ""
            else -> throw AssertionError("unexpected request ${request.url}")
        }
    }

    @Test fun searchReadsSeriesIdFromNestedVideoData() {
        val repo=repository { searchPage(searchRow("456","测试短剧",12)) }
        val result=repo.search("测试",1,ContentType.SHORT)
        assertEquals("456",result.items.single().id)
        assertEquals("测试短剧",result.items.single().title)
        assertEquals("全 12 集",result.items.single().badge)
    }

    @Test fun theSearchAsksTheSitesOwnApiWithTheQueryParameter() {
        // 2026-10-22：站方把搜索页改成了纯前端渲染，数据改由 /api/search/result 下发。
        // **参数名是 query，不是 keyword** —— 用 keyword 回 400，用 query 才回 200。
        // 2026-10-24：索引没答上来时，联想建议那一条路也要问，它同样是 query。
        val asked=mutableListOf<Pair<String,String?>>()
        val repo=repository { request ->
            asked+=(request.url.encodedPath to request.url.queryParameter("query"))
            searchPage(searchRow("456","测试短剧"))
        }
        repo.search("测试",1)
        assertEquals(listOf("/api/search/result","/api/search/suggestion/"),asked.map { it.first })
        assertTrue("两条路都得用 query 这个参数名",asked.all { it.second=="测试" })
    }

    /**
     * 站上新剧按半截词找不到，是站方搜索结果那条路自己的毛病。
     *
     * 实测 2026-10-24：《我刚穿越，校花竟是重生女帝》（当天上架，站方漫剧目录第 15 页）用
     * 「我刚穿越」查，搜索结果那一条路**翻完 22 页（220 行）也不出现**；联想建议那一条路
     * 按剧名排，同一个词把它排在**第一行**。所以索引没答上来的时候，两条路都得问。
     */
    @Test fun aShowListedTodayIsFoundByTheFragmentOfItsTitle() {
        val repo=searchAndSuggestion(
            searchPage(searchRow("1","同类热门剧"),searchRow("2","另一部同类剧")),
            suggestionPage(suggestionRow("7699683154444946457","我刚穿越，校花竟是重生女帝"))
        )
        val result=repo.search("我刚穿越",1)
        // 命中的那一行排在同类推荐前面 —— 排在十条不相干的后面，就等于没有。
        assertEquals(listOf("7699683154444946457","1","2"),result.items.map { it.id })
        assertEquals(1,result.matchedCount)
        assertEquals(ServerSearchProblem.NONE,result.serverProblem)
    }

    /** 索引答上来了就不必再问站方一次：页面上已经有三十条本机索引的结果了。 */
    @Test fun theSuggestionPathIsAskedOnlyWhenTheLocalIndexDidNotAnswer() {
        val asked=mutableListOf<String>()
        val repo=repository { request ->
            asked+=request.url.encodedPath
            when(request.url.encodedPath) {
                "/api/search/result" -> searchPage()
                "/api/search/suggestion/" -> suggestionPage()
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
        }
        repo.search("我刚穿越",1,ContentType.SHORT,CatalogueIndex(listOf(Series("1","我刚穿越"))))
        assertEquals(listOf("/api/search/result"),asked)
        asked.clear()
        repo.search("我刚穿越",1,ContentType.SHORT,CatalogueIndex(emptyList()))
        assertEquals(listOf("/api/search/result","/api/search/suggestion/"),asked)
    }

    /**
     * video_data 空着的那一行不能收。
     *
     * 实测 2026-10-24：「我刚穿越，校花竟是重生女帝第二季」（id 7699791879176473662）的详情页
     * 回 **404** —— 站方给同一部剧的两个条目里，有一个是死的。收进来就是一部点开就报错的剧。
     */
    @Test fun aSuggestionRowWithoutItsOwnDataIsNotTaken() {
        val repo=searchAndSuggestion(
            searchPage(),
            suggestionPage(suggestionRowWithoutData("7699791879176473662","我刚穿越，校花竟是重生女帝第二季"))
        )
        val result=repo.search("我刚穿越",1)
        assertTrue("死条目不能进列表",result.items.isEmpty())
        assertEquals(0,result.matchedCount)
    }

    /** `title` 型的建议行，id 藏在 keyword 里，但那是另一部剧的 id —— 进来就是笃定的错答案。 */
    @Test fun aSuggestionRowOfAnotherShapeIsNotTaken() {
        val repo=searchAndSuggestion(
            searchPage(),
            suggestionPage(suggestionRow("7647159490281737278","我刚穿越",wordType="title"))
        )
        assertTrue(repo.search("我刚穿越",1).items.isEmpty())
    }

    /** 两条路各坏各的：只坏一条的时候手上还有站方的行，不能说成「站方不可用」。 */
    @Test fun oneServerPathFailingIsNotTheSiteFailing() {
        val repo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> throw IOException("no network")
                "/api/search/suggestion/" -> suggestionPage(suggestionRow("7699683154444946457","我刚穿越，校花竟是重生女帝"))
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
        }
        val result=repo.search("我刚穿越",1)
        assertEquals(ServerSearchProblem.NONE,result.serverProblem)
        assertEquals(listOf("7699683154444946457"),result.items.map { it.id })
    }

    /** 站方对一个没有的剧回一个空列表 —— 那是答案，不是故障，界面上不该说「站方不可用」。 */
    @Test fun anEmptyAnswerFromTheSiteIsNotAFailure() {
        val repo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> searchPage()
                "/api/search/suggestion/" -> suggestionPage()
                V5_PATH -> ""
                else -> throw AssertionError("unexpected request ${request.url}")
            }
        }
        val result=repo.search("没有这部剧",1)
        assertEquals(ServerSearchProblem.NONE,result.serverProblem)
        assertTrue(result.items.isEmpty())
    }

    /**
     * 站方的搜索接口只收 30 个字。
     *
     * 2026-10-23 实测：超了回 `400 {"code":"invalid_query","message":"Provide one non-empty
     * search query of at most 30 characters."}` —— 是「不接」，不是「慢一点」，等下去也不会变。
     * 所以超长的关键词必须截，截了要问出去的是前 30 个字。
     */
    @Test fun aKeywordTooLongForTheSiteIsCutBeforeItIsAsked() {
        val asked=mutableListOf<String?>()
        val repo=repository { request ->
            asked+=request.url.queryParameter("query")
            searchPage(searchRow("456","测试短剧"))
        }
        val word="测试短剧第二季番外篇全集高清无删减完整版在线观看全集完整版官方首发独家"
        assertTrue("这个用例得真的是超长的", word.length>ContentRepository.SITE_QUERY_LIMIT)
        repo.search(word,1)
        // 两条路问出去的都是前 30 个字 —— 站方两条路都只收 30 个字。
        assertEquals(2,asked.size)
        assertTrue("两条路问出去的都该是截过的那一句",asked.all { it==word.take(ContentRepository.SITE_QUERY_LIMIT) })
    }

    /**
     * 长关键词背后那部剧，两条路都得认出它。
     *
     * 用户打了四十个字，前十二个是剧名，后面是别的。站方按前 30 个字答，本机索引按「剧名是
     * 这几个字的开头」认 —— 两条路认出同一部剧，长关键词才不等于搜不到。
     */
    @Test fun aShowBehindALongKeywordIsStillFound() {
        val local=CatalogueIndex(listOf(Series("7669833984855002137","我在末世打脸女主了")))
        val word="我在末世打脸女主了第二季番外篇全集高清无删减完整版在线观看全集完整版官方首发独家"
        val repo=repository { searchPage(searchRow("7669833984855002137","我在末世打脸女主了")) }
        val result=repo.search(word,1,ContentType.SHORT,local)
        assertEquals(listOf("7669833984855002137"),result.items.map { it.id })
        assertEquals(1,result.matchedCount)
    }

    @Test fun theLocalIndexAloneFindsTheShowBehindALongKeyword() {
        // 站方那一路断着的时候，本机索引也得能把这部长关键词搜出来 —— 搜索的主体是它。
        val local=CatalogueIndex(listOf(Series("1","我在末世打脸女主了")))
        val word="我在末世打脸女主了第二季番外篇全集高清无删减完整版在线观看全集完整版官方首发独家"
        val result=repository { throw IOException("no network") }.search(word,1,ContentType.SHORT,local)
        assertEquals(listOf("1"),result.items.map { it.id })
        assertEquals(1,result.matchedCount)
    }

    @Test fun aShortKeywordIsNotMatchedByTheLooseShape() {
        // 「城市」恰好是「城市修仙」的开头，但两个字不该匹配上所有以它开头的剧名 ——
        // 一个错字就变成一个笃定的错答案。松开的那条路只给长到不可能是剧名的关键词用。
        val local=CatalogueIndex(listOf(Series("1","城市")))
        val result=repository { searchPage() }.search("城市修仙",1,ContentType.SHORT,local)
        assertTrue(result.items.isEmpty())
        assertEquals(0,result.matchedCount)
    }

    /**
     * 站方按前 30 个字答回来的那一行，剧名是用户那串字的开头 —— 它答的是这个问题。
     *
     * 用普通规则（剧名要包含整个关键词）判，它是判不上的：关键词比剧名长，剧名装不下它。
     * 所以补位那一行要按松开的那条路来算，否则用户就看不到站方给出的答案。
     */
    @Test fun aServerRowThatAnswersALongKeywordIsKeptAsAFillerRow() {
        val local=CatalogueIndex(listOf(Series("1","我在末世打脸女主了第二季")))
        val word="我在末世打脸女主了第二季番外篇全集高清无删减完整版在线观看全集完整版官方首发独家"
        val repo=repository { searchPage(searchRow("2","我在末世打脸女主了")) }
        val result=repo.search(word,1,ContentType.SHORT,local)
        // 本机索引先给一部，站方补位的那一行也在，两部都算命中。
        assertEquals(listOf("1","2"),result.items.map { it.id })
        assertEquals(2,result.matchedCount)
    }

    /**
     * 「取不到」分两种，界面上不能都叫「暂时」。
     *
     * 5xx 和网络错误是等一等就好；4xx 是站方不接这个查询，形状变了也是等不来的 —— 等下去
     * 站方也不会变回原来的样子。把两种都说成「暂时不可用」，用户就会一直等一个不会来的结果。
     */
    @Test fun aTransientServerFailureIsNotTheSameAsAStandingOne() {
        assertEquals(ServerSearchProblem.UNAVAILABLE,repository { throw IOException("no network") }.search("测试").serverProblem)
        assertEquals(ServerSearchProblem.UNAVAILABLE,failingRepository(503).search("测试").serverProblem)
        assertEquals(ServerSearchProblem.REJECTED,failingRepository(400).search("测试").serverProblem)
        assertEquals(ServerSearchProblem.REJECTED,repository { "<html>没有数据</html>" }.search("测试").serverProblem)
        assertEquals(ServerSearchProblem.NONE,repository { searchPage() }.search("测试").serverProblem)
        // 两种取不到都还是「没拿到」，所以那句「结果来自本机索引」照说不误。
        assertTrue(failingRepository(400).search("测试").serverFailed)
        assertTrue(repository { throw IOException("no network") }.search("测试").serverFailed)
    }

    @Test fun searchNeverAdvertisesANextPageBecauseTheSiteRendersOnlyPageOne() {
        val paths=requestPaths()
        val repo=repository { request ->
            paths+=request.url.encodedPath
            searchPage(searchRow("456","测试短剧"))
        }
        assertFalse(repo.search("测试",1).hasMore)
        // 站方这一路只是补位，翻页是本机索引的事 —— 所以不该为翻页再问站方一次。
        assertTrue(repo.search("测试",2).items.isEmpty())
        // 第 1 页问了两条路（搜索结果 + 联想建议），第 2 页一次都没问。
        assertEquals(listOf("/api/search/result","/api/search/suggestion/"),paths)
    }

    @Test fun comicSearchUsesTheSameWorkingSourceAsShortDrama() {
        val repo=repository { searchPage(searchRow("999","测试漫剧")) }
        assertEquals(listOf("999"),repo.search("测试",1,ContentType.COMIC).items.map { it.id })
    }

    /**
     * A show the site lists in its search results but that no browsable catalogue carries can only
     * be reached through the search page: the walk covers the catalogues, and this show is in none
     * of them. Measured 2026-10-19 — 《回到心跳开始时》 is the site's first search row and appears in
     * none of the 2400 catalogue shows — so a filter that drops every row the index cannot
     * classify deletes exactly the shows that have no other way in.
     */
    @Test fun aServerRowTheIndexCannotClassifyIsKept() {
        val local=CatalogueIndex(listOf(Series("1","雾锁情迷")),listOf(Route.REAL_DRAMA))
        val repo=repository { searchPage(searchRow("7697172143917779992","回到心跳开始时")) }
        val result=repo.search("回到心跳开始时",1,ContentType.SHORT,local)
        assertEquals(listOf("7697172143917779992"),result.items.map { it.id })
        assertEquals(1,result.matchedCount)
    }

    /**
     * The other half of the same rule: a row the index can classify still goes when it belongs to
     * the catalogue the user did not pick. Splitting by catalogue is the point of the filter, and
     * keeping the rows the index cannot judge must not turn it into no filter at all.
     */
    @Test fun aServerRowTheIndexKnowsIsStillSplitByCatalogue() {
        val local=CatalogueIndex(listOf(Series("1","雾锁情迷"),Series("2","总裁归来")),listOf(Route.REAL_DRAMA,Route.COMIC_DRAMA))
        val repo=repository { searchPage(searchRow("2","总裁归来新番"),searchRow("999","总裁归来后传")) }
        val result=repo.search("总裁归来",1,ContentType.SHORT,local)
        // 「总裁归来」 is filed under 漫剧, so the row the index can place goes; the one it cannot
        // place stays, because dropping it would make a searchable show unsearchable.
        assertEquals(listOf("999"),result.items.map { it.id })
        assertEquals(1,result.matchedCount)
    }

    /**
     * The site never answers a search with an empty list, so 「站内没有这部剧」 can only be
     * decided client-side. These rows are what it really returns for 「庆余年」, which is a TV
     * drama this short-drama site does not carry: ten confident same-genre rows, a totalCount of
     * 182, and not one of them containing the term. The client used to show all ten as a hit.
     */
    @Test fun searchCountsOnlyRowsThatActuallyMentionTheKeyword() {
        val repo=repository {
            searchPage(
                searchRow("7695318268868840510","人在北凉，以势压人"),
                searchRow("7685713332619201561","剑神归来：我和驴子的十万年第一季"),
                searchRow("7689421093307681854","零下五十度我被困在公司")
            )
        }
        val result=repo.search("庆余年")
        assertEquals(3,result.items.size)
        assertEquals(0,result.matchedCount)
    }

    @Test fun fuzzySearchStillCountsEveryRowItDidReach() {
        // 搜「总裁」 really does reach seven shows containing it — fuzzy search works, and must not
        // be reported as 「站内没有」 just because the exact show is absent.
        val repo=repository {
            searchPage(
                searchRow("7688352674999176254","总裁是我前女友"),
                searchRow("7690406030894713881","总裁归来：从天桥开始"),
                searchRow("7694313235289214014","我的老婆居然是总裁"),
                searchRow("7695625941778697241","初尝玫瑰！")
            )
        }
        assertEquals(3,repo.search("总裁").matchedCount)
    }

    @Test fun mentionsIgnoresThePunctuationNobodyRetypes() {
        assertTrue(mentions("分手四年，傅机长失了控","分手四年，傅机长失了控"))
        // A phone keyboard produces a space where the site writes an exclamation mark.
        assertTrue(mentions("伪人降临！我是全场唯一预言家第三季","伪人降临 我是全场唯一预言家第三季"))
        assertTrue(mentions("谁让这个文盲修仙的第五季","谁让这个文盲修仙的"))
        assertFalse(mentions("剑神归来：我和驴子的十万年第一季","庆余年"))
        // A blank keyword must not match everything, or 「站内没有」 could never be shown.
        assertFalse(mentions("剑神归来","   "))
    }

    @Test fun browsePagesCarryNoMatchCountBecauseTheQuestionDoesNotApplyThere() {
        val repo=repository {
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"456","series_name":"测试"}],"pagination":{"totalPages":1}}}};</script>"""
        }
        assertNull(repo.home(1,ContentType.SHORT).matchedCount)
    }

    /**
     * The ten-row ceiling belongs to the server, not to the client: with an index the same search
     * pages through everything the index holds, which is the whole point of building it.
     */
    @Test fun theLocalIndexPagesResultsTheServerRefusesToGive() {
        val local=CatalogueIndex((1..70).map { Series((100+it).toString(),"总裁归来第${it}季") })
        val repo=repository { searchPage(searchRow("999","站内没有的热门剧")) }
        val first=repo.search("总裁归来",1,ContentType.SHORT,local)
        assertEquals(ContentRepository.SEARCH_PAGE_SIZE,first.items.size)
        assertTrue(first.hasMore)
        val third=repo.search("总裁归来",3,ContentType.SHORT,local)
        assertEquals(10,third.items.size)
        assertFalse(third.hasMore)
        // Every page is a local match, so the 「站内没有」 notice must stay off.
        assertTrue(third.items.all { mentions(it.title,"总裁归来") })
    }

    @Test fun rowsTheIndexHasNeverSeenOnlyFillAnEmptyPage() {
        val local=CatalogueIndex(listOf(Series("1","总裁归来"),Series("2","总裁归来第二季")))
        val repo=repository { searchPage(searchRow("999","总裁归来后传"),searchRow("998","另一个新剧")) }
        val first=repo.search("总裁归来",1,ContentType.SHORT,local)
        // Two local hits first. Of the server's rows only the one that mentions the term earns a
        // slot — the other is exactly the padding that made an exact hit look like a page of noise.
        assertEquals(listOf("1","2","999"),first.items.map { it.id })
        assertFalse(first.hasMore)
    }

    @Test fun withNoLocalHitEveryServerRowIsKeptBecauseItIsAllThereIs() {
        val local=CatalogueIndex(listOf(Series("1","雾锁情迷")))
        val repo=repository { searchPage(searchRow("999","剑神归来：我和驴子的十万年第一季"),searchRow("998","零下五十度我被困在公司")) }
        val result=repo.search("庆余年",1,ContentType.SHORT,local)
        // Nothing matched locally, so the two same-genre rows are shown in full behind the
        // 「站内没有《庆余年》，以下是同类推荐」 notice rather than filtered away to nothing.
        assertEquals(listOf("999","998"),result.items.map { it.id })
        assertEquals(0,result.matchedCount)
    }

    @Test fun withoutALocalHitSearchFallsBackToTheServersTenRows() {
        val local=CatalogueIndex(listOf(Series("1","雾锁情迷")))
        val repo=repository { searchPage(searchRow("999","剑神归来：我和驴子的十万年第一季")) }
        val result=repo.search("庆余年",1,ContentType.SHORT,local)
        assertEquals(listOf("999"),result.items.map { it.id })
        assertEquals(0,result.matchedCount)
        assertFalse(result.hasMore)
        // No index and no more pages: the second request must not be made.
        assertTrue(repo.search("庆余年",2,ContentType.SHORT,local).items.isEmpty())
    }

    @Test fun aTagOnlyHitCountsAsFoundSoTheTabDoesNotClaimTheShowIsMissing() {
        // 《雾锁情迷》 carries a 「总裁」 tag and no such word in its title; reporting zero matches
        // would put 「站内没有《总裁》」 directly above the very shows that matched.
        val local=CatalogueIndex(listOf(Series("1","雾锁情迷",tags="爱情 · 都市爱情 · 总裁")))
        val repo=repository { searchPage(searchRow("999","初尝玫瑰！")) }
        assertEquals(1,repo.search("总裁",1,ContentType.SHORT,local).matchedCount)
    }

    @Test fun `totalHits counts everything the paging will walk`() {
        val local=CatalogueIndex((1..70).map { Series((100+it).toString(),"总裁归来第${it}季") })
        val repo=repository { searchPage(searchRow("999","总裁归来新番")) }
        val first=repo.search("总裁归来",1,ContentType.SHORT,local)
        // 70 local hits plus the one server row that earned a slot because it mentions the term.
        assertEquals(71,first.totalHits)
        assertEquals(ContentRepository.SEARCH_PAGE_SIZE,first.items.size)
        assertTrue(first.hasMore)
        assertEquals(3,maxOf(1,((first.totalHits ?: 0)+ContentRepository.SEARCH_PAGE_SIZE-1)/ContentRepository.SEARCH_PAGE_SIZE))
    }

    @Test fun `a typo result announces itself so the tab does not claim an exact match`() {
        val local=CatalogueIndex(listOf(Series("1","分手四年，傅机长失了控")))
        val repo=repository { searchPage() }
        val result=repo.search("分手四年傅机长失控",1,ContentType.SHORT,local)
        assertEquals(listOf("1"),result.items.map { it.id })
        assertTrue(result.fuzzy)
        assertEquals(1,result.matchedCount)
        assertFalse("容错结果不该再说「站内没有」",result.matchedCount==0)
    }

    @Test fun searchNeverCallsTheRefusedAppEndpoint() {
        val hosts=mutableSetOf<String>()
        val repo=repository { request -> hosts+=request.url.host; searchPage() }
        repo.search("测试")
        assertEquals(setOf("hongguoduanju.com"),hosts)
    }

    @Test fun aServerSearchThatChangedShapeDoesNotSinkTheLocalSearch() {
        // 站方那一路取不到时，搜索**不能**跟着一起完蛋：它只是补位用的十行，主体是本机索引。
        // 2026-10-22 实测站方把搜索页改成了纯前端渲染，HTML 里不再有 _ROUTER_DATA，
        // 这一路从此取不到 —— 搜索照常用本机索引出结果，页面照常有东西看。
        val local=CatalogueIndex((1..70).map { Series((100+it).toString(),"总裁归来第${it}季") })
        val result=repository { "<html>没有数据</html>" }.search("总裁归来",1,ContentType.SHORT,local)
        assertEquals(ContentRepository.SEARCH_PAGE_SIZE,result.items.size)
        assertTrue(result.hasMore)
        assertTrue(result.serverFailed)
        // 命中数是本机索引数出来的，不是站方告诉我们的 —— 界面据此不能说「站内没有」。
        assertEquals(70,result.matchedCount)
        assertEquals(70,result.totalHits)
    }

    @Test fun aServerSearchThatIsGoneStillLeavesTheLocalIndexToAnswer() {
        // 站方搜索取不到、而且本机也没有索引时：页面要如实说是「站方搜索用不了」，
        // 不能显示成「没有找到相关剧」—— 那部剧可能真的存在，只是我们没问到站方。
        val result=repository { "<html>没有数据</html>" }.search("庆余年")
        assertTrue(result.items.isEmpty())
        assertTrue(result.serverFailed)
        assertEquals(0,result.matchedCount)
        // 站方答了、但答的是这个客户端读不懂的形状 —— 这是等不来的那种，不是「暂时」。
        assertEquals(ServerSearchProblem.REJECTED,result.serverProblem)
    }

    @Test fun aWorkingServerSearchIsNotReportedAsBroken() {
        val repo=repository { searchPage(searchRow("456","测试短剧",12)) }
        val result=repo.search("测试")
        assertEquals("456",result.items.single().id)
        assertFalse(result.serverFailed)
    }

    @Test fun theServerIsAskedOnTheFirstPageOnly() {
        // 站方那一路每搜一次只问第一页：翻页是本机索引的事。
        val asked=mutableListOf<String>()
        val repo=repository { request -> asked+=request.url.encodedPath+"?"+request.url.query.orEmpty(); searchPage(searchRow("456","测试短剧")) }
        val local=CatalogueIndex(listOf(Series("1","测试短剧第二季")))
        repo.search("测试",1,ContentType.SHORT,local)
        repo.search("测试",2,ContentType.SHORT,local)
        assertEquals(1,asked.size)
    }

    @Test fun homeStopsOnTheLastPageOfANamedCatalogue() {
        val repo=repository { request ->
            assertEquals("/category/real-drama",request.url.encodedPath)
            assertNull(request.url.queryParameter("tab"))
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"456","series_name":"测试短剧"}],"pagination":{"total":800,"pageNum":1,"pageSize":24,"totalPages":1}}}};</script>"""
        }
        val result=repo.home(1,ContentType.SHORT)
        assertEquals("456",result.items.single().id)
        assertFalse(result.hasMore)
    }

    /**
     * 站方有三条能播的货架，用户挑的是两档：`ai-drama` 是 800 部 AI 剧，并进「漫剧」而不是单开一档。
     *
     * `/category/comic`（漫画，74 部）故意不列进来：它确实有 `vid_list`，但那些 id 是漫画章节而不是
     * 视频 id，签名播放接口对试过的八部全部回 HTTP 500 —— 一整页死路。
     *
     * 落盘的 id 沿用旧的（short / comic / ai），所以电视上已有的索引和断点继续有效，只需补走
     * AI 剧那一档的 34 页，而不是把 102 页重走一遍。
     */
    @Test fun browseableCataloguesAreExactlyTheRoutesWeOffer() {
        assertEquals(listOf("real-drama","comic-drama","ai-drama"),Route.entries.map { it.categorySlug })
        assertEquals(Route.entries.size,Route.entries.map { it.categorySlug }.distinct().size)
        assertEquals(Route.entries.size,Route.entries.map { it.storedValue }.distinct().size)
        assertFalse("漫画 的分集不是视频 id，放进来是死路", Route.entries.any { it.categorySlug=="comic" })
        // 用户挑的是两档，不是三条货架。
        assertEquals(listOf("真人剧","漫剧"),ContentType.entries.map { it.label })
        assertEquals(listOf(ContentType.SHORT,ContentType.COMIC),Route.entries.map { it.type }.distinct())
        assertEquals(listOf(Route.REAL_DRAMA),ContentType.SHORT.routes)
        assertEquals(listOf(Route.COMIC_DRAMA,Route.AI_DRAMA),ContentType.COMIC.routes)
        // 旧索引的落盘 id 不能变，否则电视上已有的 1600 部索引要重走一遍。
        assertEquals(listOf("short","comic","ai"),Route.entries.map { it.storedValue })
    }

    @Test fun everyRouteBrowsesItsOwnNamedRoute() {
        val seen=requestPaths()
        val repo=repository { request ->
            seen += request.url.encodedPath
            assertNull(request.url.queryParameter("tab"))
            val route=Route.entries.single { request.url.encodedPath=="/category/${it.categorySlug}" }
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"1","series_name":"测试${route.label}"}],"pagination":{"total":800,"pageNum":1,"pageSize":24,"totalPages":34}}}};</script>"""
        }
        for(route in Route.entries) {
            val page=repo.routePage(route=route)
            assertEquals("测试${route.label}",page.items.single().title)
            assertTrue(page.hasMore)
        }
        assertEquals(Route.entries.size,seen.distinct().size)
    }

    @Test fun browsingTheComicShelfShowsBothOfItsRoutes() {
        // 漫剧这一档由 comic-drama 和 ai-drama 两条货架拼成：两条各自的排序原样保留，拼接而不是
        // 交错，所以第一条货架自己的热门序仍然排在最前面。
        val repo=repository { request ->
            val route=Route.entries.single { request.url.encodedPath=="/category/${it.categorySlug}" }
            val id=Route.entries.indexOf(route)+1
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"$id","series_name":"测试${route.label}"}],"pagination":{"total":800,"pageNum":1,"pageSize":24,"totalPages":34}}}};</script>"""
        }
        val result=repo.home(1,ContentType.COMIC)
        assertEquals(listOf("测试漫剧","测试AI剧"),result.items.map { it.title })
        assertTrue(result.hasMore)
        // 真人剧这一档只有一条货架，不该被拼上什么。
        val single=repo.home(1,ContentType.SHORT)
        assertEquals(listOf("测试真人剧"),single.items.map { it.title })
    }

    @Test fun aBrowsedPageKnowsHowManyPagesThereAre() {
        // 站方给的是它自己的页数（实测 2026-10-20：三条货架都是 800 部、24 条一页、34 页）。
        // App 把这些条画在自己的网格里，从屏幕上的条数去数页数，数出来的是另一个数 ——
        // 所以这个数必须一路从 core 带上来，否则页码选择器在首页上永远只会说「只有一页」。
        val repo=repository { request ->
            val route=Route.entries.single { request.url.encodedPath=="/category/${it.categorySlug}" }
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"1","series_name":"测试${route.label}"}],"pagination":{"total":800,"pageNum":1,"pageSize":24,"totalPages":34}}}};</script>"""
        }
        assertEquals(34,repo.routePage().totalPages)
        assertEquals(34,repo.home(1,ContentType.SHORT).totalPages)
        // 漫剧这一档是两条货架拼起来的：总页数取短的那条，因为两条是齐步走的。
        assertEquals(34,repo.home(1,ContentType.COMIC).totalPages)
    }

    @Test fun theLastPageIsTheLastPage() {
        // 「还有下一页」和「一共有几页」必须是同一个数：否则页码选择器能翻到的最后一页，
        // 和「下一页」按到底的那一页，会打起来。
        val repo=repository { request ->
            val page=request.url.queryParameter("page")?.toInt() ?: 1
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"1","series_name":"测试"}],"pagination":{"total":800,"pageNum":$page,"pageSize":24,"totalPages":34}}}};</script>"""
        }
        assertTrue(repo.home(33,ContentType.SHORT).hasMore)
        assertFalse(repo.home(34,ContentType.SHORT).hasMore)
    }

    @Test fun browsingTheComicCatalogueNoLongerReturnsHotBoardMetadata() {
        val repo=repository { request ->
            assertTrue(request.url.encodedPath in setOf("/category/comic-drama","/category/ai-drama"))
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"456","series_name":"测试漫剧"}],"pagination":{"totalPages":2}}}};</script>"""
        }
        val result=repo.home(1,ContentType.COMIC)
        assertNull(result.ranking)
        assertTrue(result.hasMore)
    }

    @Test fun homeSendsThePageNumberOnlyAfterTheFirstOne() {
        val queries=mutableListOf<String?>()
        val repo=repository { request ->
            queries += request.url.queryParameter("page")
            """<script>_ROUTER_DATA={"loaderData":{"category_$":{"recommendList":[{"series_id":"456","series_name":"测试"}],"pagination":{"totalPages":34}}}};</script>"""
        }
        repo.home(1,ContentType.COMIC); repo.home(2,ContentType.COMIC); repo.home(12,ContentType.COMIC)
        // 漫剧这一档由两条货架拼成，所以每次翻页各请求一次；第一页不带 page 参数。
        assertEquals(listOf(null,null,"2","2","12","12"),queries)
    }

    @Test fun searchSkipsRowsWithoutAUsableSeriesId() {
        val repo=repository { searchPage("""{"video_data":{"series_title":"没有ID"}}""",searchRow("456","测试短剧"),"""{"name":"只有名字"}""") }
        assertEquals(listOf("456"),repo.search("测试").items.map { it.id })
    }

    @Test fun seasonNumberReadsArabicChineseAndBracketedMarkers() {
        assertEquals(7,seasonNumber("一梦青玄第七季"))
        assertEquals(2,seasonNumber("错嫁藏拙天作之合（第二季）"))
        assertEquals(3,seasonNumber("错嫁藏拙天作之合(第三季)"))
        assertEquals(4,seasonNumber("某剧【第四季】"))
        assertEquals(12,seasonNumber("某剧第十二季"))
        assertEquals(102,seasonNumber("某剧第一百零二季"))
        assertEquals(20,seasonNumber("某剧第二十季"))
        assertEquals(null,seasonNumber("错嫁藏拙天作之合"))
    }

    @Test fun seriesBaseTitleStripsOnlyTheSeasonMarker() {
        assertEquals("错嫁藏拙天作之合",seriesBaseTitle("错嫁藏拙天作之合（第二季）"))
        assertEquals("一梦青玄，团宠小师妹一剑毁天灭地",seriesBaseTitle("一梦青玄，团宠小师妹一剑毁天灭地第七季"))
        assertEquals("某剧",seriesBaseTitle("某剧"))
    }

    @Test fun seasonsFindsSiblingsAndSortsThemBySeasonNumber() {
        val repo=repository { searchPage(
            searchRow("1","错嫁藏拙天作之合（第三季）"),
            searchRow("2","错嫁藏拙天作之合",99),
            searchRow("3","错嫁藏拙天作之合（第二季）"),
        ) }
        val seasons=repo.seasons(Series("2","错嫁藏拙天作之合"))
        assertEquals(listOf(1,2,3),seasons.map { it.season })
        assertEquals(listOf("2","3","1"),seasons.map { it.series.id })
    }

    @Test fun detailFallsBackToAppDirectoryWhenWebVidListIsObfuscated() {
        val repo=repository { request ->
            when {
                request.url.encodedPath=="/detail" ->
                    """<script>_ROUTER_DATA={"loaderData":{"detail_page":{"seriesDetail":{"series_id":"7709114780467858456","series_name":"谁让这个文盲修仙的第七季","vid_list":["v1_QMelE5ysHOf0nDNPVKvRGd5V1fk","v1_ExKssDt3EYMfAU2o6iI0z29Af6g"]}}}};</script>"""
                request.url.encodedPath=="/reading/bookapi/directory/all_items/v/" -> {
                    assertEquals("7709114780467858456", request.url.queryParameter("book_id"))
                    """{"code":0,"message":"SUCCESS","data":{"item_data_list":[{"item_id":"7709114791150767128","title":"第1集"},{"item_id":"7709114791150767129","title":"第2集"}]}}"""
                }
                else -> error("unexpected ${request.url}")
            }
        }
        val detail=repo.detail("7709114780467858456")
        assertEquals("谁让这个文盲修仙的第七季", detail.series.title)
        assertEquals(listOf("7709114791150767128", "7709114791150767129"), detail.episodes)
    }

    @Test fun seasonsTreatsAnUnmarkedTitleAsTheFirstSeason() {
        val repo=repository { searchPage(searchRow("1","某剧第二季"),searchRow("2","某剧")) }
        assertEquals(listOf(1,2),repo.seasons(Series("2","某剧")).map { it.season })
    }

    @Test fun seasonsKeepsSimilarlyNamedShowsApart() {
        // 「变废为宝」和「捡废为宝」都有第二季，但它们是两部不同的剧，不能合并。
        val repo=repository { searchPage(searchRow("1","变废为宝：大佬哥哥们抢着捡垃圾第二季"),searchRow("2","捡废为宝：四位大佬蹲我小店打杂第二季"),searchRow("3","变废为宝：大佬哥哥们抢着捡垃圾")) }
        val seasons=repo.seasons(Series("3","变废为宝：大佬哥哥们抢着捡垃圾"))
        assertEquals(listOf("3","1"),seasons.map { it.series.id })
    }

    @Test fun seasonsReturnsEmptyForASingleSeasonShow() {
        val repo=repository { searchPage(searchRow("1","独播新剧")) }
        assertTrue(repo.seasons(Series("1","独播新剧")).size==1)
    }

    @Test fun seasonsSwallowsSearchFailuresInsteadOfSurfacingThem() {
        val repo=repository { "<html>没有数据</html>" }
        assertTrue(repo.seasons(Series("1","某剧")).isEmpty())
    }

    @Test fun seasonNumberAndBaseTitleHandleOmittedDiAndTrailingAlias() {
        assertEquals(11, seasonNumber("凡人仙葫十一季"))
        assertEquals(11, seasonNumber("凡人仙葫11季"))
        assertEquals(3, seasonNumber("某剧（三季）"))
        assertEquals(19, seasonNumber("凡人仙葫十九季（灵葫仙缘）"))
        assertEquals("凡人仙葫", seriesBaseTitle("凡人仙葫十一季"))
        assertEquals("凡人仙葫", seriesBaseTitle("凡人仙葫11季"))
        assertEquals("某剧", seriesBaseTitle("某剧（三季）"))
        assertEquals("凡人仙葫", seriesBaseTitle("凡人仙葫十九季（灵葫仙缘）"))
        // 非季号用词不能误判成季数
        assertNull(seasonNumber("四季如春"))
        assertNull(seasonNumber("爱在四季"))
        assertNull(seasonNumber("又是一季"))
        assertEquals("四季如春", seriesBaseTitle("四季如春"))
        assertEquals("爱在四季", seriesBaseTitle("爱在四季"))
    }

    @Test fun seasonsPagesSiteResultsAndMergesLocalAndSuggestion() {
        val pagesAsked=mutableListOf<Int>()
        val repo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> {
                    val p=request.url.queryParameter("page")?.toInt() ?: 1
                    pagesAsked += p
                    when(p) {
                        1 -> searchPaged(true,1,searchRow("11","凡人仙葫十一季"),searchRow("90","凡人仙葫之问道第一季"))
                        2 -> searchPaged(true,2,searchRow("19","凡人仙葫十九季（灵葫仙缘）"),searchRow("1","凡人仙葫第一季"))
                        3 -> searchPaged(true,3,searchRow("99","无关热门剧"))
                        else -> error("should stop before page $p")
                    }
                }
                "/api/search/suggestion/" -> suggestionPage(suggestionRow("2","凡人仙葫第二季"))
                V5_PATH -> ""
                else -> error("unexpected ${request.url}")
            }
        }
        val local=CatalogueIndex(listOf(Series("3","凡人仙葫第三季"),Series("91","凡人仙葫之问道第二季")))
        val seasons=repo.seasons(Series("1","凡人仙葫第一季"),local)
        assertEquals(listOf(1,2,3),pagesAsked)
        assertEquals(listOf(1,2,3,11,19),seasons.map { it.season })
        assertEquals(listOf("1","2","3","11","19"),seasons.map { it.series.id })
    }

    @Test fun searchPagesLiteralSiteResultsAndServesPageTwoFromCache() {
        val resultPages=mutableListOf<Int>()
        val repo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> {
                    val p=request.url.queryParameter("page")?.toInt() ?: 1
                    resultPages += p
                    val rows=(1..10).map { i ->
                        val n=(p-1)*10+i
                        searchRow(n.toString(),"凡人仙葫第${n}季")
                    }.toTypedArray()
                    searchPaged(p<4,p,*rows)
                }
                "/api/search/suggestion/" -> suggestionPage()
                V5_PATH -> ""
                else -> error("unexpected ${request.url}")
            }
        }
        val p1=repo.search("凡人仙葫",1)
        assertEquals(listOf(1,2,3,4),resultPages)
        assertEquals(30,p1.items.size)
        assertEquals(40,p1.totalHits)
        assertEquals(40,p1.matchedCount)
        assertTrue(p1.hasMore)

        // 翻到第 2 页只读缓存，不再发任何网络请求
        resultPages.clear()
        val p2=repo.search("凡人仙葫",2)
        assertTrue(resultPages.isEmpty())
        assertEquals(10,p2.items.size)
        assertFalse(p2.hasMore)
        assertEquals("31",p2.items.first().id)
    }

    @Test fun searchPagesAliasQueryWhenSuggestionHasHits() {
        val resultPages=mutableListOf<Int>()
        val repo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> {
                    val p=request.url.queryParameter("page")?.toInt() ?: 1
                    resultPages += p
                    val rows=(1..10).map { i ->
                        val n=(p-1)*10+i
                        searchRow(n.toString(),"凡人仙葫第${n}季")
                    }.toTypedArray()
                    searchPaged(true,p,*rows)
                }
                "/api/search/suggestion/" -> suggestionPage(suggestionRow("1","凡人仙葫第一季"))
                V5_PATH -> ""
                else -> error("unexpected ${request.url}")
            }
        }
        val p1=repo.search("凡人葫芦",1)
        assertEquals(listOf(1,2,3,4),resultPages)
        assertEquals(30,p1.items.size)
        assertEquals(40,p1.totalHits)
        assertTrue(p1.hasMore)
    }

    @Test fun searchStopsAtPageOneForUnknownShowAndWhenLocalFillsPage() {
        val unknownPages=mutableListOf<Int>()
        val unknownRepo=repository { request ->
            when(request.url.encodedPath) {
                "/api/search/result" -> {
                    unknownPages += request.url.queryParameter("page")?.toInt() ?: 1
                    searchPaged(true,1,searchRow("901","人在北凉"),searchRow("902","大庆第一帝"))
                }
                "/api/search/suggestion/" -> suggestionPage(suggestionRow("903","庆余年解读",wordType="title"))
                V5_PATH -> ""
                else -> error("unexpected ${request.url}")
            }
        }
        val unknown=unknownRepo.search("庆余年",1)
        assertEquals(listOf(1),unknownPages)
        assertEquals(0,unknown.matchedCount)

        val localPages=mutableListOf<Int>()
        val localRepo=repository { request ->
            localPages += request.url.queryParameter("page")?.toInt() ?: 1
            searchPaged(true,1,searchRow("999","凡人仙葫外传"))
        }
        val local=CatalogueIndex((1..30).map { Series(it.toString(),"凡人仙葫第${it}季") })
        val filled=localRepo.search("凡人仙葫",1,ContentType.SHORT,local)
        assertEquals(listOf(1),localPages)
        assertEquals(31,filled.totalHits)
        assertTrue(filled.hasMore)
    }

    private fun appSearchRow(
        id: String,
        title: String,
        episodes: Int = 60,
        tags: String = """[{"name":"玄幻"},{"name":"修仙"}]""",
        aiUsageType: Int = 0,
        videoCategoryType: String = "",
        albumId: String = "",
    ): String {
        val vctField = if (videoCategoryType.isNotEmpty()) ""","video_category_type":"$videoCategoryType"""" else ""
        val groupField = if (albumId.isNotEmpty()) {
            ""","cell_long_press_action":{"new_long_press_action_card_playlet":[{"selection_id":30,"selection_dislike_report_extra":{"album_id":"$albumId"}}]}"""
        } else ""
        return """{"book_id":"$id"$groupField,"video_data":[{"series_id":"$id","title":"$title","episode_cnt":$episodes,"cover":"https://example.com/$id.jpg","category_schema":${JSONObject.quote(tags)},"video_detail":{"series_id_str":"$id","series_title":"$title","series_intro":"简介$id","episode_cnt":$episodes,"episode_right_text":"全${episodes}集","series_cover":"https://example.com/$id.jpg","ai_usage_type":$aiUsageType$vctField}}]}"""
    }

    private fun appSearchPageJson(
        hasMore: Boolean,
        nextOffset: Int,
        searchId: String = "sid_1",
        passback: String = nextOffset.toString(),
        vararg cells: String,
    ) = """{"code":0,"message":"SUCCESS","search_tabs":[{"tab_type":29,"title":"剧集","has_more":$hasMore,"search_id":"$searchId","passback":"$passback","next_offset":$nextOffset,"data":[${cells.joinToString(",")}]}]}"""

    @Test fun searchUsesAppV5EndpointAndPagesWithCursorAndCache() {
        val offsetsAsked = mutableListOf<Int>()
        val repo = repository(
            appSearch = { request ->
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                offsetsAsked += offset
                when (offset) {
                    0 -> {
                        val cells = (1..20).map { appSearchRow(it.toString(), "凡人仙葫第${it}季") }.toTypedArray()
                        appSearchPageJson(true, 20, "sid_v5", "20", *cells)
                    }
                    20 -> {
                        assertEquals("sid_v5", request.url.queryParameter("search_id"))
                        assertEquals("20", request.url.queryParameter("passback"))
                        val cells = (21..35).map { appSearchRow(it.toString(), "凡人仙葫第${it}季") }.toTypedArray()
                        appSearchPageJson(false, 35, "sid_v5", "35", *cells)
                    }
                    else -> error("unexpected offset $offset")
                }
            }
        ) { request ->
            when (request.url.encodedPath) {
                "/api/search/suggestion/" -> suggestionPage()
                else -> error("should not fall back to web search: ${request.url}")
            }
        }
        val p1 = repo.search("凡人仙葫", 1)
        assertEquals(listOf(0, 20), offsetsAsked)
        assertEquals(30, p1.items.size)
        assertEquals(35, p1.totalHits)
        assertEquals(35, p1.matchedCount)
        assertTrue(p1.hasMore)
        assertEquals("玄幻 · 修仙", p1.items.first().tags)

        offsetsAsked.clear()
        val p2 = repo.search("凡人仙葫", 2)
        assertTrue("第 2 页应命中缓存不再发请求", offsetsAsked.isEmpty())
        assertEquals(5, p2.items.size)
        assertFalse(p2.hasMore)
        assertEquals("31", p2.items.first().id)
    }

    @Test fun searchPagesAliasQueryViaAppV5MultiSeasonClusterWhenSuggestionFails() {
        val offsetsAsked = mutableListOf<Int>()
        val repo = repository(
            appSearch = { request ->
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                offsetsAsked += offset
                when (offset) {
                    0 -> {
                        val cells = (1..20).map { appSearchRow(it.toString(), "凡人仙葫第${it}季") }.toTypedArray()
                        appSearchPageJson(true, 20, "sid_alias", "20", *cells)
                    }
                    20 -> {
                        val cells = (21..40).map { appSearchRow(it.toString(), "凡人仙葫第${it}季") }.toTypedArray()
                        appSearchPageJson(true, 40, "sid_alias", "40", *cells)
                    }
                    else -> error("alias search should cap at 2 app pages, got offset=$offset")
                }
            }
        ) { request ->
            if (request.url.encodedPath == "/api/search/suggestion/") throw IOException("503")
            error("unexpected ${request.url}")
        }
        val p1 = repo.search("凡人葫芦", 1)
        assertEquals(listOf(0, 20), offsetsAsked)
        assertEquals(30, p1.items.size)
        assertEquals(40, p1.totalHits)
        assertTrue(p1.hasMore)
    }

    @Test fun seasonsUsesAppV5SearchAndMergesLocal() {
        val offsetsAsked = mutableListOf<Int>()
        val repo = repository(
            appSearch = { request ->
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                offsetsAsked += offset
                when (offset) {
                    0 -> appSearchPageJson(true, 20, "sid_s", "20",
                        appSearchRow("1", "凡人仙葫第一季"),
                        appSearchRow("11", "凡人仙葫十一季"),
                    )
                    20 -> appSearchPageJson(true, 40, "sid_s", "40",
                        appSearchRow("19", "凡人仙葫十九季（灵葫仙缘）"),
                    )
                    40 -> appSearchPageJson(true, 60, "sid_s", "60",
                        appSearchRow("99", "无关热门剧"),
                    )
                    else -> error("should stop before offset $offset")
                }
            }
        ) { request ->
            when (request.url.encodedPath) {
                "/api/search/suggestion/" -> suggestionPage()
                else -> error("should not fall back to web search: ${request.url}")
            }
        }
        val local = CatalogueIndex(listOf(Series("2", "凡人仙葫第二季")))
        val seasons = repo.seasons(Series("1", "凡人仙葫第一季"), local)
        assertEquals(listOf(0, 20, 40), offsetsAsked)
        assertEquals(listOf(1, 2, 11, 19), seasons.map { it.season })
    }

    @Test fun appSearchRotatesIdentityWhenFirstIdentityGetsEmptyAnswer() {
        var registerCalls = 0
        val seenDevices = mutableListOf<String>()
        val repo = repository(
            clock = { 1_793_148_800_000L },
            register = {
                registerCalls++
                val id = if (registerCalls == 1) "1001" else "1002"
                """{"server_time":1793148800,"device_id":$id,"install_id":$id,"new_user":1,"device_id_str":"$id","install_id_str":"$id","device_token":"T$id"}"""
            },
            appSearch = { request ->
                val dev = request.url.queryParameter("device_id").orEmpty()
                seenDevices += dev
                if (dev == "1001") "" else appSearchPageJson(false, 1, "sid_rot", "1", appSearchRow("1", "凡人仙葫第一季"))
            }
        ) { request ->
            when (request.url.encodedPath) {
                "/api/search/suggestion/" -> suggestionPage()
                else -> error("should not fall back to web search after identity rotation: ${request.url}")
            }
        }
        val p1 = repo.search("凡人仙葫", 1)
        assertEquals(2, registerCalls)
        assertTrue(seenDevices.contains("1001"))
        assertTrue(seenDevices.contains("1002"))
        assertEquals(1, p1.items.size)
        assertEquals("1", p1.items.first().id)
    }

    @Test fun searchCacheSeparatesFullKeywordAndFetchDepth() {
        val prefix30 = "一二三四五六七八九十一二三四五六七八九十一二三四五六七八九十"
        assertEquals(30, prefix30.length)
        val repo = repository(
            appSearch = { request ->
                val offset = request.url.queryParameter("offset")?.toInt() ?: 0
                when (offset) {
                    0 -> {
                        val cells = (1..20).map { appSearchRow(it.toString(), "凡人仙葫第${it}季", aiUsageType = 1) }.toTypedArray()
                        appSearchPageJson(true, 20, "sid_c", "20", *cells)
                    }
                    20 -> {
                        val cells = (21..35).map { appSearchRow(it.toString(), "凡人仙葫第${it}季", aiUsageType = 1) }.toTypedArray()
                        appSearchPageJson(false, 35, "sid_c", "35", *cells)
                    }
                    else -> error("unexpected offset $offset")
                }
            }
        ) { request ->
            when (request.url.encodedPath) {
                "/api/search/suggestion/" -> suggestionPage()
                else -> error("unexpected ${request.url}")
            }
        }
        // 1) 超 30 字但前 30 字相同的两个查询不互相串缓存
        val longA = repo.search("${prefix30}甲", 1, ContentType.COMIC)
        assertEquals(30, longA.items.size)
        val longBPage2 = repo.search("${prefix30}乙", 2, ContentType.COMIC)
        assertTrue("不同完整关键词不应命中前一个超长词的缓存", longBPage2.items.isEmpty())

        // 2) 同一关键词在本地满页(maxPages=1)与本地空(多页)之间切换不互相串缓存
        val shortLocal = CatalogueIndex(
            (1..30).map { Series("local_$it", "凡人仙葫第${it}季") },
            routes = List(30) { Route.REAL_DRAMA }
        )
        val shortP1 = repo.search("凡人仙葫", 1, ContentType.SHORT, shortLocal)
        assertEquals(30, shortP1.items.size)
        val comicP1 = repo.search("凡人仙葫", 1, ContentType.COMIC, shortLocal)
        assertEquals(35, comicP1.totalHits)
        val comicP2 = repo.search("凡人仙葫", 2, ContentType.COMIC, shortLocal)
        assertEquals(5, comicP2.items.size)
    }

    @Test fun suggestionSearchRetriesOnceOnHttp503() {
        var suggestionCalls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when (request.url.encodedPath) {
                REGISTER_PATH -> Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(REGISTERED.toResponseBody()).build()
                APP_SEARCH_PATH -> Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("".toResponseBody()).build()
                "/api/search/result" -> Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(444).message("Blocked").body("".toResponseBody()).build()
                "/api/search/suggestion/" -> {
                    suggestionCalls++
                    if (suggestionCalls == 1) {
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                            .code(503).message("Service Unavailable").body("signature_response_hook_unavailable".toResponseBody()).build()
                    } else {
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK").body(suggestionPage(suggestionRow("77", "凡人仙葫第一季")).toResponseBody()).build()
                    }
                }
                else -> error("unexpected ${request.url}")
            }
        }.build()
        val repo = ContentRepository(client)
        val p1 = repo.search("凡人仙葫", 1)
        assertEquals(2, suggestionCalls)
        assertEquals(1, p1.items.size)
        assertEquals("77", p1.items.first().id)
    }

    @Test fun searchOrdersMultiSeasonSeriesAscendingWhilePreservingCrossShowOrder() {
        val repo = repository(
            appSearch = {
                appSearchPageJson(
                    false, 8, "sid_order", "8",
                    appSearchRow("11", "凡人仙葫十一季"),
                    appSearchRow("90", "凡人仙葫外传"),
                    appSearchRow("1", "凡人仙葫第一季"),
                    appSearchRow("303", "凡人仙葫之仙帝第三季"),
                    appSearchRow("2", "凡人仙葫第二季"),
                    appSearchRow("0", "凡人仙葫"),
                    appSearchRow("301", "凡人仙葫之仙帝第一季"),
                    appSearchRow("19", "凡人仙葫十九季（灵葫仙缘）"),
                )
            }
        ) { request ->
            if (request.url.encodedPath == "/api/search/suggestion/") suggestionPage()
            else error("unexpected ${request.url}")
        }
        val p1 = repo.search("凡人仙葫", 1)
        assertEquals(
            listOf("0", "1", "2", "11", "19", "90", "301", "303"),
            p1.items.map { it.id }
        )
    }

    @Test fun searchOrdersAliasResultsAndSeasonsDeterministically() {
        val repo = repository(
            appSearch = {
                appSearchPageJson(
                    false, 4, "sid_alias_order", "4",
                    appSearchRow("11", "凡人仙葫十一季"),
                    appSearchRow("1", "凡人仙葫第一季"),
                    appSearchRow("2", "凡人仙葫第二季"),
                    appSearchRow("0", "凡人仙葫"),
                )
            }
        ) { request ->
            if (request.url.encodedPath == "/api/search/suggestion/") suggestionPage()
            else error("unexpected ${request.url}")
        }
        val alias = repo.search("凡人葫芦", 1)
        assertEquals(listOf("0", "1", "2", "11"), alias.items.map { it.id })

        val seasons = repo.seasons(Series("1", "凡人仙葫第一季"))
        assertEquals(listOf("0", "1", "2", "11"), seasons.map { it.series.id })
    }

    @Test fun searchFiltersAppV5ResultsByContentType() {
        val repo = repository(
            appSearch = {
                appSearchPageJson(
                    false, 3, "sid_type", "3",
                    appSearchRow("1", "总裁归来", aiUsageType = 0, videoCategoryType = ""),
                    appSearchRow("2", "总裁仙葫", aiUsageType = 1, videoCategoryType = ""),
                    appSearchRow("3", "总裁保镖", aiUsageType = 1, videoCategoryType = "ai_video"),
                )
            }
        ) { request ->
            if (request.url.encodedPath == "/api/search/suggestion/") suggestionPage()
            else error("unexpected ${request.url}")
        }
        val comic = repo.search("总裁", 1, ContentType.COMIC)
        assertEquals(listOf("2", "3"), comic.items.map { it.id })
        assertEquals(2, comic.totalHits)

        val shortDrama = repo.search("总裁", 1, ContentType.SHORT)
        assertEquals(listOf("1"), shortDrama.items.map { it.id })
        assertEquals(1, shortDrama.totalHits)
    }

    @Test fun seasonNumberAndBaseTitleHandleTrailingNumbersBracketsAndBu() {
        assertEquals(2, seasonNumber("天道余途：苍途问道2"))
        assertEquals(5, seasonNumber("天道余途：苍途问道 5"))
        assertEquals(2, seasonNumber("某剧（2）"))
        assertEquals(3, seasonNumber("某剧(3)"))
        assertEquals(4, seasonNumber("某剧【4】"))
        assertEquals(2, seasonNumber("某剧2（番外篇）"))
        assertEquals(2, seasonNumber("某剧第二部"))
        assertEquals(3, seasonNumber("某剧（三部）"))
        assertEquals("天道余途：苍途问道", seriesBaseTitle("天道余途：苍途问道2"))
        assertEquals("天道余途：苍途问道", seriesBaseTitle("天道余途：苍途问道 5"))
        assertEquals("某剧", seriesBaseTitle("某剧（2）"))
        assertEquals("某剧", seriesBaseTitle("某剧2（番外篇）"))
        assertEquals("某剧", seriesBaseTitle("某剧第二部"))

        // 防误判：年份、年代、语义前缀数字、英文后缀、前导零与小数不应被当成季号
        assertNull(seasonNumber("重回1980"))
        assertNull(seasonNumber("重回18"))
        assertNull(seasonNumber("重返20"))
        assertNull(seasonNumber("重回80"))
        assertNull(seasonNumber("零下50"))
        assertNull(seasonNumber("我爱520"))
        assertNull(seasonNumber("VIP2"))
        assertNull(seasonNumber("Top 10"))
        assertNull(seasonNumber("特工007"))
        assertNull(seasonNumber("星际3D"))
        assertNull(seasonNumber("某剧3.5"))
        assertEquals("重回18", seriesBaseTitle("重回18"))
        assertEquals("重回1980", seriesBaseTitle("重回1980"))
        assertEquals("VIP2", seriesBaseTitle("VIP2"))
    }

    @Test fun seasonsAndSearchOrderTrailingNumberedSeries() {
        val repo = repository(
            appSearch = {
                appSearchPageJson(
                    false, 6, "sid_bare_num", "6",
                    appSearchRow("1", "天道余途：苍途问道"),
                    appSearchRow("5", "天道余途：苍途问道5"),
                    appSearchRow("2", "天道余途：苍途问道2"),
                    appSearchRow("3", "天道余途：苍途问道3"),
                    appSearchRow("4", "天道余途：苍途问道4"),
                    appSearchRow("9", "天道余途之凡人修仙"),
                )
            }
        ) { request ->
            if (request.url.encodedPath == "/api/search/suggestion/") suggestionPage()
            else error("unexpected ${request.url}")
        }
        val search = repo.search("天道余途", 1)
        assertEquals(listOf("1", "2", "3", "4", "5", "9"), search.items.map { it.id })

        val seasons = repo.seasons(Series("1", "天道余途：苍途问道"))
        assertEquals(listOf(1, 2, 3, 4, 5), seasons.map { it.season })
        assertEquals(listOf("1", "2", "3", "4", "5"), seasons.map { it.series.id })
    }

    @Test fun seasonsAndSearchMergeRenamedSeasonsViaServerGroupId() {
        val groupId = "7635567065931205657"
        val repo = repository(
            appSearch = {
                appSearchPageJson(
                    false, 8, "sid_group", "8",
                    appSearchRow("11", "大明第一公李景隆的别样人生11", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("1", "大明，李景隆的别样人生", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("9", "大明第一公，李景隆的别样人生第九季", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("7", "大明，李景隆的别样人生第七季", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("8", "大明第一公，李景隆的别样人生第八季", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("10", "大明第一公，李景隆的别样人生第十季", aiUsageType = 1, videoCategoryType = "ai_video", albumId = groupId),
                    appSearchRow("91", "大明第一公改之李慕淮的别样人生", aiUsageType = 1),
                    appSearchRow("92", "大明，朱允熥的别样人生第一季", aiUsageType = 1, videoCategoryType = "ai_video", albumId = "9999999999"),
                )
            }
        ) { request ->
            when (request.url.encodedPath) {
                "/detail" ->
                    """<script>_ROUTER_DATA={"loaderData":{"detail_page":{"seriesDetail":{"series_id":"8","series_name":"大明第一公，李景隆的别样人生第八季","season_info":{"series_group_id":"$groupId"},"vid_list":["101","102"]}}}};</script>"""
                "/api/search/suggestion/" -> suggestionPage()
                else -> error("unexpected ${request.url}")
            }
        }
        // 详情页打开第 8 季后缓存 series_group_id，同系列剧应把改名前的第 1、7 季与改名后的第 8–11 季全部归并并按季号升序排列
        val detail = repo.detail("8")
        val seasons = repo.seasons(detail.series)
        assertEquals(listOf(1, 7, 8, 9, 10, 11), seasons.map { it.season })
        assertEquals(listOf("1", "7", "8", "9", "10", "11"), seasons.map { it.series.id })

        // 搜索新版剧名时，同系列旧名季数也一并拉入命中区并按 1..11 升序排齐，无关剧不误并
        val search = repo.search("大明第一公，李景隆的别样人生", 1, ContentType.COMIC)
        assertEquals(6, search.matchedCount)
        assertEquals(listOf("1", "7", "8", "9", "10", "11"), search.items.take(6).map { it.id })
    }

    @Test fun pickStreamCapsFakeHdDefinitionByCodedShortEdge() {
        val fake1080 = JSONObject()
            .put("main_url", "https://cdn.example/fake1080.mp4")
            .put("video_meta", JSONObject().put("definition", "1080p").put("vwidth", 540).put("vheight", 960).put("codec_type", "bytevc1"))
        val real720 = JSONObject()
            .put("main_url", "https://cdn.example/real720.mp4")
            .put("video_meta", JSONObject().put("definition", "720p").put("vwidth", 720).put("vheight", 1280).put("codec_type", "bytevc1"))

        val repoBoth = repository(tab = tabAnswer(fake1080, real720).toString()) { error("unexpected ${it.url}") }
        val picked = repoBoth.stream("456", "123", 1080)
        assertEquals("https://cdn.example/real720.mp4", picked.url)
        assertEquals("720P", picked.quality)

        val repoOnlyFake = repository(tab = tabAnswer(fake1080).toString()) { error("unexpected ${it.url}") }
        val capped = repoOnlyFake.stream("457", "123", 1080)
        assertEquals("https://cdn.example/fake1080.mp4", capped.url)
        assertEquals("540P", capped.quality)
    }

    @Test fun detailRetriesOnAcrawlerChallengeAndSucceeds() {
        var detailCalls = 0
        val challengeHtml = "<html><body><script>window.byted_acrawler.init({aid:99999999});var __ac_nonce='a',__ac_signature='b';</script></body></html>"
        val repo = repository { request ->
            when (request.url.encodedPath) {
                "/detail" -> {
                    detailCalls++
                    if (detailCalls == 1) challengeHtml
                    else """<script>_ROUTER_DATA={"loaderData":{"detail_page":{"seriesDetail":{"series_id":"7503745441910017049","series_name":"测试剧","vid_list":["1001","1002"]}}}};</script>"""
                }
                else -> error("unexpected ${request.url}")
            }
        }
        val detail = repo.detail("7503745441910017049")
        assertEquals(2, detailCalls)
        assertEquals("测试剧", detail.series.title)
        assertEquals(listOf("1001", "1002"), detail.episodes)
    }

    @Test fun detailFallsBackToDirectoryApiWhenWebPagePersistsAcrawlerChallenge() {
        var detailCalls = 0
        var dirCalls = 0
        val challengeHtml = "<html><body><script>window.byted_acrawler.init({aid:99999999});var __ac_nonce='a',__ac_signature='b';</script></body></html>"
        val repo = repository { request ->
            when (request.url.encodedPath) {
                "/detail" -> {
                    detailCalls++
                    challengeHtml
                }
                "/reading/bookapi/directory/all_items/v/" -> {
                    dirCalls++
                    assertEquals("7503745441910017049", request.url.queryParameter("book_id"))
                    """{"code":0,"message":"SUCCESS","data":{"book_info":{"book_name":"回落剧名","abstract":"回落简介","thumb_url":"https://img.example/cover.jpg","serial_count":"2","tags":"都市,爱情"},"item_data_list":[{"item_id":"2001","title":"第1集"},{"item_id":"2002","title":"第2集"}]}}"""
                }
                else -> error("unexpected ${request.url}")
            }
        }
        val detail = repo.detail("7503745441910017049")
        assertEquals(4, detailCalls)
        assertEquals(1, dirCalls)
        assertEquals("回落剧名", detail.series.title)
        assertEquals("回落简介", detail.series.description)
        assertEquals("https://img.example/cover.jpg", detail.series.cover)
        assertEquals("全 2 集", detail.series.badge)
        assertEquals("都市 · 爱情", detail.series.tags)
        assertEquals(listOf("2001", "2002"), detail.episodes)
    }
}
