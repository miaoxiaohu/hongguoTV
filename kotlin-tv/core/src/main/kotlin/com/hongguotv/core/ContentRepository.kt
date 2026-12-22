// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key, "").trim()
internal fun cleanUrl(s: String) = s.replace("\\/","/").replace("\\u002F","/",ignoreCase=true).replace("\\u0026","&").replace("&amp;","&")
data class Series(val id: String, val title: String, val cover: String = "", val description: String = "", val badge: String = "", val tags: String = "") {
    fun toJson() = JSONObject().put("id",id).put("title",title).put("cover",cover).put("description",description).put("badge",badge).put("tags",tags)
    companion object { fun fromJson(o: JSONObject) = Series(o.str("id"),o.str("title"),o.str("cover"),o.str("description"),o.str("badge"),o.str("tags")) }
}
data class Detail(val series: Series, val episodes: List<String>)

/** One season of a multi-season series, plus the season number parsed out of its title. */
data class SeasonEntry(val series: Series, val season: Int)

private val SEASON_MARK_WITH_DI = Regex("[（(【\\[]?\\s*第\\s*([0-9一二三四五六七八九十百零两]+)\\s*[季部]\\s*[）)】\\]]?")
private val SEASON_MARK_BRACKETED = Regex("[（(【\\[]\\s*([0-9一二三四五六七八九十百零两]+)\\s*[季部]\\s*[）)】\\]]")
private val SEASON_MARK_SHORT = Regex("(?<![0-9一二三四五六七八九十百零两])([0-9]+|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九]百(?:零[一二三四五六七八九]|[一二三四五六七八九]?十[一二三四五六七八九]?)?)\\s*季(?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
private val SEASON_MARK_BRACKETED_NUM = Regex("[（(【\\[]\\s*([1-9][0-9]?)\\s*[）)】\\]](?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
// 使用显式 Unicode 汉字区间而非 \p{IsHan}：Android ICU 正则引擎不支持 Java 风格的 \p{IsHan}，会在启动初始化时抛 U_ILLEGAL_ARGUMENT_ERROR 闪退。
private val SEASON_MARK_TRAILING_NUM = Regex("(?<=[\\u4E00-\\u9FFF\\u3400-\\u4DBF）)】\\]])\\s*([1-9][0-9]?)(?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
private val NON_SEASON_NUM_PREFIX = Regex("(?:重回|回到|重返|梦回|重生|穿越|零下|倒计时|年代|年|岁|号|楼|层|章|集|话|卷|回|分|秒|天|日|月|米|万|亿|折|倍|元|块|斤|度|点|名|强|强榜|第)\\s*$")
private const val BARE_SEASON_MAX = 50
private val TRAILING_ALIAS_BRACKET = Regex("^\\s*[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$")
private val CN_DIGITS = mapOf('零' to 0,'一' to 1,'二' to 2,'两' to 2,'三' to 3,'四' to 4,'五' to 5,'六' to 6,'七' to 7,'八' to 8,'九' to 9)
private val EMPTY_BRACKETS = Regex("[（(【\\[]\\s*[）)】\\]]")

private fun findBareNumberSeasonMark(title: String): MatchResult? {
    val match = SEASON_MARK_BRACKETED_NUM.find(title) ?: SEASON_MARK_TRAILING_NUM.find(title) ?: return null
    val n = match.groupValues[1].toIntOrNull() ?: return null
    if (n !in 1..BARE_SEASON_MAX) return null
    val before = title.substring(0, match.range.first).trim()
    if (normalizeForSearch(before).length < 2) return null
    if (NON_SEASON_NUM_PREFIX.containsMatchIn(before)) return null
    return match
}

private fun findSeasonMark(title: String): MatchResult? =
    SEASON_MARK_WITH_DI.find(title)
        ?: SEASON_MARK_BRACKETED.find(title)
        ?: SEASON_MARK_SHORT.find(title)
        ?: findBareNumberSeasonMark(title)

/** "第七季" -> 7, "（第二季）" -> 2, "十一季" -> 11, "苍途问道2" -> 2; null when the title carries no season marker. */
internal fun seasonNumber(title: String): Int? {
    val raw = findSeasonMark(title)?.groupValues?.get(1) ?: return null
    raw.toIntOrNull()?.let { return it.takeIf { n -> n > 0 } }
    // 中文数字。写法只有「十二」「二十」「一百零二」这类，简繁通用的十/百进位即可。
    var total = 0
    var digit = -1          // 尚未遇到进位字前累积的数字
    var seen = false
    for (ch in raw) {
        when {
            ch == '百' -> {
                val head = if (digit >= 0) digit else 1     // 「百」前无数字时按「一百」理解
                total += head * 100
                digit = -1; seen = true
            }
            ch == '十' -> {
                val head = if (digit >= 0) digit else 1     // 「十二」=12，「二十」=20
                total += head * 10
                digit = -1; seen = true
            }
            ch in CN_DIGITS -> {
                val d = CN_DIGITS[ch] ?: return null
                // 「零」在「一百零二」里只是占位，不占数位；其它数字重复出现则非法。
                if (d == 0) { seen = true; continue }
                if (digit >= 0) return null                 // 「一二三」不是合法数字
                digit = d; seen = true
            }
            else -> return null
        }
    }
    if (!seen) return null
    val n = total + if (digit >= 0) digit else 0
    return n.takeIf { it > 0 }
}

/** Strip the season marker (and any trailing parenthetical alias after it) so all seasons collapse onto the same base title. */
internal fun seriesBaseTitle(title: String): String {
    val match = findSeasonMark(title) ?: return title.replace(EMPTY_BRACKETS, "").replace(Regex("\\s+"), " ").trim()
    val before = title.substring(0, match.range.first)
    val after = title.substring(match.range.last + 1)
    val stripped = if (after.matches(TRAILING_ALIAS_BRACKET)) before else before + after
    return stripped.replace(EMPTY_BRACKETS, "").replace(Regex("\\s+"), " ").trim()
}

/**
 * 将搜索结果中的同系列多季剧保序聚集，并按季号升序排列。
 *
 * - 跨剧顺序不变：按每个系列首次出现的位置占位，不打乱单季剧或泛关键词的相关度顺序。
 * - 组内季号升序：同系列多季剧聚在一起，按季号从小到大排列（无季号按第 1 季排在显式「第一季」之前，
 *   同季号再按标题与 id 稳定兜底）。
 */
internal fun orderSeriesBySeason(
    items: List<Series>,
    groupIdOf: (Series) -> String? = { null },
): List<Series> {
    if (items.size <= 1) return items
    val groups = LinkedHashMap<String, MutableList<Series>>(items.size)
    for (item in items) {
        val groupId = groupIdOf(item)?.takeIf { it.isNotEmpty() }
        val key = if (groupId != null) {
            "\u0001$groupId"
        } else {
            val base = normalizeForSearch(seriesBaseTitle(item.title))
            if (base.isNotEmpty()) base else "\u0000${item.id}"
        }
        groups.getOrPut(key) { mutableListOf() }.add(item)
    }
    val out = ArrayList<Series>(items.size)
    for (group in groups.values) {
        if (group.size <= 1) {
            out += group
        } else {
            out += group.sortedWith(
                compareBy<Series>(
                    { seasonNumber(it.title) ?: 1 },
                    { if (seasonNumber(it.title) == null) 0 else 1 },
                    { it.title },
                    { it.id }
                )
            )
        }
    }
    return out
}

/** Whitespace and punctuation carry no meaning when looking for a show by name. */
private val SEARCH_NOISE = Regex("[\\s\\p{P}\\p{S}]+")

/** Lowercase, with whitespace and punctuation removed. */
internal fun normalizeForSearch(value: String) = SEARCH_NOISE.replace(value.lowercase(Locale.ROOT), "")

/**
 * Does [title] actually mention [keyword]?
 *
 * The site's search never says no. Searching a show it does not carry still answers with ten
 * popular rows of the same genre, and it reports a `totalCount` of 174-210 for such a term as if
 * it had matched something - so 「庆余年」 comes back as 《剑神归来》《零下五十度我被困在公司》,
 * with nothing in the ten rows containing the term. Search is fuzzy ranking over a fixed list of
 * ten, never a filter, and the client has to draw that line itself.
 *
 * Punctuation is ignored because no one retypes a title's punctuation exactly: 搜「伪人降临 我是
 * 全场唯一预言家第三季」from a phone lands on 「伪人降临！我是全场唯一预言家第三季」.
 */
internal fun mentions(title: String, keyword: String): Boolean {
    val needle = normalizeForSearch(keyword)
    return needle.isNotEmpty() && needle in normalizeForSearch(title)
}

/**
 * Does this row answer what the user asked?
 *
 * The ordinary rule is that the row's title has to contain the word: the site answers every
 * query with ten confident same-genre rows, and the client has to draw that line itself.
 *
 * The rule bends once, for a word the site will not take. The site caps a query at thirty
 * characters - measured 2026-10-23, a longer one comes back `400 invalid_query`, "Provide one
 * non-empty search query of at most 30 characters" - so a long word has to be cut before it
 * is sent. The cut word is longer than any title that could answer it, because the title is
 * the *beginning* of it, so the ordinary rule can never hold and nothing would ever match.
 *
 * A title that sits inside the word the user typed does answer it: the user typed the show's
 * title and more, and the site answered with the show. Measured the same day - the forty
 * character query 「我在末世打脸女主了第二季番外篇全集高清无删减完整版在线观看…」 comes back
 * 400 as it stands, and cut to thirty it answers with 《我在末世打脸女主了》.
 */
internal fun answers(title: String, keyword: String, truncated: Boolean): Boolean {
    if(mentions(title,keyword)) return true
    if(!truncated) return false
    val needle=normalizeForSearch(keyword)
    val candidate=normalizeForSearch(title)
    return candidate.isNotEmpty() && candidate in needle
}
data class RankPosition(val rank: Int?, val heat: String)
data class HotRanking(val positions: Map<String,RankPosition>, val totalPages: Int, val updatedText: String)

/**
 * What happened to the site's own ten rows.
 *
 * The two failures are not the same to the person searching, and telling them apart is the
 * whole point. 「暂时不可用」 means a moment: the network hiccuped, the CDN answered 502, and
 * the same question works again in a minute. 「用不了」 means the site did answer and the
 * answer cannot be used - it refused the query, or it answered with a shape this client does
 * not read. Calling that 「暂时」 sends the user off to wait for something that is not coming
 * back on its own.
 *
 * Measured 2026-10-23 over roughly two hundred requests against the live endpoint: a 502
 * shows up about once in a hundred, while a refusal is standing. So the first is worth
 * waiting for and the second is worth saying out loud.
 */
enum class ServerSearchProblem {
    /** The site's rows were fetched. */
    NONE,
    /** No answer at all: the network, a timeout, or a 5xx. */
    UNAVAILABLE,
    /** An answer that cannot be used: a refusal, or a shape this client does not read. */
    REJECTED,
}
/**
 * [matchedCount] is how many of [items] the keyword actually found, [totalHits] how many exist in
 * total across pages, and [fuzzy] whether that came from the one-character typo fallback. All three
 * are null / false where the page is not a search result and the questions do not apply.
 *
 * [totalPages] is how many pages the whole listing has, when the site says so. It is the one
 * number the app cannot work out for itself: a page of a browse list holds a fixed number of
 * rows, but the rows a page of the site holds are the site's business (measured 2026-10-20: 24 a
 * page, 34 pages for every route), and the app draws the browsed rows in a grid of its own width.
 * Counting pages from the rows on screen would therefore count the app's pages, not the site's,
 * and the two must not be mixed up - see [routePage] and [home].
 */
data class CatalogPage(
    val items: List<Series>,
    val hasMore: Boolean,
    val ranking: HotRanking? = null,
    val matchedCount: Int? = null,
    val totalHits: Int? = null,
    val fuzzy: Boolean = false,
    val totalPages: Int? = null,
    /**
     * 站方那一路取不到了。
     *
     * 搜索的主体是本机索引（2400 部都在里面），站方那十行只是**补位** —— 补的是站上有、
     * 索引里还没有的新剧。所以它取不到的时候，搜索照样能用，只是少了那十行。
     *
     * 2026-10-22 实测：站方把搜索页改成了纯前端渲染（首页、分类页、榜单页仍然服务端渲染），
     * HTML 里不再有 `_ROUTER_DATA`，于是那十行取不到了。此前它一失败，整页就变成
     * 「暂时无法加载」—— 本机索引里明明已经有一千多条命中。
     *
     * 取不到有两种，界面上得说不一样的话：见 [ServerSearchProblem]。
     */
    val serverProblem: ServerSearchProblem = ServerSearchProblem.NONE
) {
    /** 站方那十行是不是没拿到。 */
    val serverFailed: Boolean get() = serverProblem != ServerSearchProblem.NONE
}
/**
 * A playable stream.
 */
data class StreamInfo(val url: String, val key: ByteArray?, val quality: String, val backupUrl: String = "")
class SearchSessionExpiredException: IOException("搜索结果已过期，请从第 1 页重新搜索")

/**
 * The site answered, but with a shape this client does not read.
 *
 * A standing failure, unlike a timeout or a 502: the site's search page moved on and this
 * client was left behind. Waiting does not bring the old shape back, so the interface says
 * 「用不了」 rather than 「暂时不可用」.
 */
class SearchShapeChangedException: IOException("搜索数据结构已变化")

/** Carries the status code so callers can explain a 404 instead of showing a bare error. */
class HttpStatusException(val code: Int): IOException("内容请求失败（HTTP $code）")

/**
 * The signed player endpoint answered HTTP 200 with an empty body.
 *
 * Measured 2026-10-27: the same signed request for the same episode, with the same device
 * identity and the same signature, answers with a zero-byte body on roughly half of the attempts
 * and with a full ~22 KB payload on the others. The answer does not depend on the episode, on
 * the identity, on HTTP/1.1 vs HTTP/2, or on the interval between the attempts - so it is the
 * endpoint refusing an attempt, not a different episode or a throttled client.
 *
 * An empty body is the one failure the signed path can walk away from: another attempt of the
 * same request is answered properly about half the time, so asking again is worth more than
 * any other road.
 */
class EmptySignedAnswerException: IOException("播放接口返回空内容")

/**
 * The public player page does not host this episode.
 *
 * The public page only carries the first three episodes of a show, so its 404 says something
 * about the page, not about the episode: the episode may well be playable through the signed
 * path. The two have to stay apart, because only the signed path can play the fourth episode and
 * onwards.
 */
class PublicPageHasNoEpisodeException: IOException("该来源每部剧只提供前 3 集，本集暂无资源")

/**
 * The anonymous device could not be registered, and the attempt is not repeated for a moment.
 *
 * This is the failure that used to turn a ten-second outage into a minute of "play ten seconds,
 * fail, retry". The registration stalled, the attempt was given up on, and every attempt inside
 * the retry window then reported the *absence* of an identity - which is not a network failure,
 * so the fallback walked on to the public page. That page hosts the ten-second sample, so the
 * box played ten seconds of 360p, said "failed", and did it again.
 *
 * The exception says exactly what it is, so the fallback can tell it apart from a refusal and
 * stay where it is: without an identity the public page can only offer the sample.
 */
/**
 * The playback device could not be registered.
 *
 * [retryAfterMs] is how long the attempt is not repeated, and [reason] says what happened in
 * words the person in front of the set can act on: the site refusing to hand out a device is a
 * different thing from the network being down, and the two want opposite answers.
 */
class RegistrationUnavailableException(val retryAfterMs: Long = 0L, val reason: String = ""): IOException(if(reason.isEmpty()) "播放设备注册未成功，请稍后重试" else reason)

/**
 * The source answered with the ten-second sample instead of the episode.
 *
 * The public page hosts `video/public/<id>/360p.mp4`, and that file is ten seconds long
 * (measured 2026-11-01: exactly 10.000 s, 1,057,426 bytes) - a preview, not the episode. It
 * used to be handed to the player as if it were the episode, which played for ten seconds and
 * then reported a playback failure.
 */
class SampleClipException(val sampleMs: Long): IOException("只取到 ${sampleMs/1000} 秒试看片段，不是完整剧集")

/**
 * The address lookup did not produce an address to play.
 *
 * The person is looking at 「正在获取播放地址…」 while this happens, so the wording of the
 * failure matters: it is not "the network is broken" and not "try another quality" - the next
 * thing that helps is another attempt at the address.
 */
class AddressLookupException(val timedOut: Boolean,cause: Throwable): IOException(if(timedOut) "获取播放地址超时" else "获取播放地址失败",cause)

/**
 * How many board pages one shelf may have.
 *
 * The site publishes five for every board and answers 404 on the sixth - measured 2026-10-19 for
 * all four boards. The bound is a safety net rather than a known number: a board that suddenly
 * grew must not turn into an endless walk.
 */
private const val MAX_RANK_PAGES = 50

class ContentRepository(val http: OkHttpClient = playbackHttpClient(), private val clock: () -> Long = System::currentTimeMillis) {
    private val signer = Signer()
    private val site = "https://hongguoduanju.com"
    /** The boards already fetched, per shelf, so turning the page costs nothing. */
    private val rankingCache=mutableMapOf<ContentType,HotRank.HotList>()
    /**
     * The transport for one playback attempt's address lookup.
     *
     * Derived from [http], so an injected client (and the interceptors on it) still applies, but
     * with the deadlines an address lookup should have: see [addressHttpClient].
     */
    private val addressHttp=addressHttpClient(http)
    /**
     * The transport one registration attempt uses.
     *
     * The registration gets its own leash because it is a once-per-session request that the
     * whole playback path depends on. Measured 2026-11-01 on the TV: the connection to the
     * registration host stalled for 10.04 s and 15.03 s and the answer that finally came was
     * 155 ms past the ten-second deadline the address lookup used - so a request that would
     * have succeeded was killed, and the box was left without an identity.
     *
     * Twenty seconds covers both stalls that were measured and still ends the wait for a
     * registration that is never going to answer.
     */
    private val registrationHttp=addressHttpClient(http).newBuilder()
        .callTimeout(REGISTRATION_CALL_TIMEOUT_S,TimeUnit.SECONDS).build()
    /**
     * The registered playback identity, and the moment the last registration attempt failed.
     *
     * The identity belongs to this repository rather than to a process-wide singleton: the app
     * makes one repository for the whole session, so the device is registered once either way,
     * but a test that makes a repository of its own cannot inherit another test's identity.
     *
     * A failed registration is not retried for a few seconds. It is not remembered as a failure -
     * it is only not retried - so that a playback attempt does not turn into a registration
     * attempt every time the person turns the set on. The window used to be a minute, and a
     * minute is long enough for every attempt inside it to be answered with the sample.
     */
    @Volatile private var registeredIdentity: PlaybackIdentity?=null
    /** 这个身份是什么时候注册出来的（用来给它定个寿命）。 */
    @Volatile private var registeredIdentityAt=0L
    @Volatile private var registrationFailedAt=0L
    /**
     * The moment until which the site is left alone.
     *
     * Measured 2026-11-05: the registration endpoint answers HTTP 200 with `device_id` and
     * `install_id` both zero - it is not handing out a device to this client right now. Asking
     * again immediately does not help and piles the requests up on the same limit, so a refusal
     * is backed off for minutes rather than seconds.
     */
    @Volatile private var registrationRefusedUntil=0L
    /**
     * The addresses already looked up, and when each of them was looked up.
     *
     * One registered identity buys one signed request, and that request can carry a whole
     * window of episodes - so the addresses that come back are worth keeping. A person who
     * watches three episodes in a row then pays for one registration, not three.
     */
    private val addressCache=object: LinkedHashMap<String,CachedAddress>(32,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,CachedAddress>?) = size > ADDRESS_CACHE_MAX
    }
    /**
     * 地址缓存的锁。
     *
     * 播放和预取是两条线程（App 侧 io 线程池 + prefetchWorker），两边同时读写这个
     * 缓存。LinkedHashMap 不是线程安全的，并发写会损坏内部结构 —— 表现是随机的
     * 「刚存进去的地址又找不到了」。所以读写都走这把锁。
     */
    private val addressLock=Any()
    private val identityLock=Any()
    private val rankingLock=Any()
    private val searchLock=Any()
    private data class CachedSearch(val items: List<Series>, val fetchedAt: Long)
    private val searchCache=object: LinkedHashMap<String,CachedSearch>(16,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,CachedSearch>?) = size > 8
    }
    /** App v5 搜索卡片自带的真人剧/漫剧分类标记（video_category_type / ai_usage_type）。 */
    private val appSearchTypes=object: LinkedHashMap<String,ContentType>(64,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,ContentType>?) = size > 1024
    }
    /** 站方下发的同系列分组 ID（详情页 `season_info.series_group_id` / App v5 搜索卡片 `album_id`）。 */
    private val seriesGroupIds=object: LinkedHashMap<String,String>(64,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?) = size > 1024
    }
    private fun recordAppSearchType(id: String, type: ContentType) = synchronized(searchLock) {
        appSearchTypes[id]=type
    }
    private fun cachedAppSearchType(id: String): ContentType? = synchronized(searchLock) {
        appSearchTypes[id]
    }
    private fun recordSeriesGroup(id: String, groupId: String) {
        val cleanId=id.trim()
        val cleanGroup=groupId.trim()
        if(cleanId.isEmpty() || cleanGroup.isEmpty() || cleanGroup=="0" || !cleanGroup.matches(Regex("[0-9]{1,30}"))) return
        synchronized(searchLock) { seriesGroupIds[cleanId]=cleanGroup }
    }
    private fun cachedSeriesGroup(id: String): String? = synchronized(searchLock) {
        seriesGroupIds[id]
    }
    private fun cachedSiteRows(cacheKey: String): List<Series> = synchronized(searchLock) {
        val entry=searchCache[cacheKey] ?: return emptyList()
        if(clock()-entry.fetchedAt >= SEARCH_CACHE_TTL_MS) {
            searchCache.remove(cacheKey)
            return emptyList()
        }
        entry.items
    }
    private fun cacheSiteRows(cacheKey: String, rows: List<Series>) = synchronized(searchLock) {
        searchCache[cacheKey]=CachedSearch(rows,clock())
    }
    private fun clearCachedSiteRows(cacheKey: String) = synchronized(searchLock) {
        searchCache.remove(cacheKey)
    }

    /**
     * Registers one anonymous device, or hands back the one this repository already has.
     *
     * @throws IOException when the registration cannot be made or does not answer with the two
     *   numbers the playback request needs.
     */
    private fun playbackIdentity(): PlaybackIdentity = synchronized(identityLock) {
        registeredIdentity?.let {
            // 身份可以跨集复用（2026-11-15 实测：同一个身份连取 60 集全部成功），
            // 但也不该用一个身份用到天荒地老 —— 站方可能慢慢地不看它了。
            // 所以给它定个寿命：过了就换一个，省得哪天它开始一直空答。
            if(clock()-registeredIdentityAt<PLAYBACK_IDENTITY_MAX_AGE_MS) return@synchronized it
            registeredIdentity=null
        }
        val now=clock()
        // The site refused to hand out a device: that window is minutes long, not seconds.
        if(registrationRefusedUntil>now) throw RegistrationUnavailableException(registrationRefusedUntil-now,REGISTRATION_REFUSED_REASON)
        if(registrationFailedAt>0 && now-registrationFailedAt<PLAYBACK_REGISTRATION_RETRY_MS) {
            // The window is measured from the moment the attempt *failed*, not from the moment it
            // started: an attempt that took twenty seconds to fail has already spent its window.
            // What is left of it travels with the exception, so the caller does not knock again
            // before the window is over.
            throw RegistrationUnavailableException(PLAYBACK_REGISTRATION_RETRY_MS-(now-registrationFailedAt))
        }
        val identity=try { registerIdentity(now) }
        catch(e: Exception) {
            // A cancelled prefetch must not poison the registration retry window for the foreground
            // playback request that cancelled it.
            if(isCancellation(e)) throw e
            registrationFailedAt=clock()
            // A refusal is not a network hiccup: it is the site saying it is not handing out
            // devices to this client right now, and the answer to that is to wait, not to ask
            // again. Asking again is what makes the limit last longer.
            if(isRegistrationRefused(e)) {
                registrationRefusedUntil=clock()+PLAYBACK_REGISTRATION_REFUSED_BACKOFF_MS
                throw RegistrationUnavailableException(PLAYBACK_REGISTRATION_REFUSED_BACKOFF_MS,REGISTRATION_REFUSED_REASON)
            }
            throw e
        }
        registeredIdentity=identity
        registeredIdentityAt=clock()
        registrationFailedAt=0
        identity
    }
    /**
     * One registration attempt, and a second one on a fresh connection when the first stalled.
     *
     * A connection that stalled does not come back by being asked again on the same socket. The
     * pooled connections are thrown away and the request goes out again: the name is resolved
     * anew, and the new attempt can land on another edge - which is what happened on the TV,
     * where a connection to one edge sat still for ten seconds while a new connection to
     * another was answered in 215 ms.
     *
     * Only a stall earns the second attempt. A connection that was refused is talking to a host
     * that is not there, and the answer would be the same one more time.
     */
    private fun registerIdentity(now: Long): PlaybackIdentity {
        try { return PlaybackDevice.register(registrationHttp,now) }
        catch(first: Exception) {
            if(!isTimeoutFailure(first)||isCancellation(first)) throw first
            http.connectionPool.evictAll()
            try { return PlaybackDevice.register(registrationHttp,now) }
            catch(second: Exception) { second.addSuppressed(first); throw second }
        }
    }
    /**
     * Whether the registration was refused rather than broken.
     *
     * A refusal is the site saying it is not handing out a device to this client right now; a
     * broken connection is the network. The two want opposite answers: one wants a wait, the
     * other wants a retry.
     */
    private fun isRegistrationRefused(error: Throwable): Boolean {
        var cause: Throwable?=error
        while(cause!=null) {
            if(cause is PlaybackRegistrationRefusedException) return true
            cause=cause.cause
        }
        return false
    }
    /**
     * One address lookup, and a second one on a fresh connection when the first died of the network.
     *
     * A connection that stalled does not come back by being asked again on the same socket. The
     * pooled connections are thrown away and the request goes out again: the name is resolved
     * anew, and the new connection can land on another edge. Measured on the TV, 2026-11-01: the
     * old connection to one edge sat still for 10.04 s and 15.03 s, while a new connection to
     * another edge was answered in 215 ms.
     */
    private fun <T> addressLookup(ask: (OkHttpClient) -> T): T {
        try { return ask(addressHttp) }
        catch(first: Exception) {
            if(!isTimeoutFailure(first)||isCancellation(first)) throw first
            http.connectionPool.evictAll()
            try { return ask(addressHttp) }
            catch(second: Exception) { second.addSuppressed(first); throw second }
        }
    }
    private fun text(url: String, signed: Signer.Request? = null, client: OkHttpClient = http): String {
        val request = Request.Builder().url(url).header("User-Agent",VendorConstants.VIDEO_UA).header("Accept-Language","zh-CN,zh;q=0.9")
        signed?.headers?.forEach { (k,v) -> request.header(k,v) }
        signed?.body?.let { request.post(it.toRequestBody("application/json; charset=utf-8".toMediaType())) }
        return RequestScope.execute(client.newCall(request.build())) { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            val body = response.body ?: throw IOException("内容响应为空")
            if (body.contentLength() > 16*1024*1024) throw IOException("内容响应过大")
            val input=body.byteStream(); val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
            while(out.size()<=16*1024*1024) { val n=input.read(buffer); if(n<0) break; out.write(buffer,0,n) }; val bytes=out.toByteArray()
            if(bytes.size > 16*1024*1024) throw IOException("内容响应过大")
            String(bytes,Charsets.UTF_8)
        }
    }
    private fun siteHtml(url: String, client: OkHttpClient = http): String {
        var html=text(url,client=client)
        var attempt=1
        while(attempt<SITE_CHALLENGE_MAX_ATTEMPTS && isAcrawlerChallenge(html)) {
            client.connectionPool.evictAll()
            try { Thread.sleep(SITE_CHALLENGE_RETRY_DELAY_MS * attempt) }
            catch(_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancelledException()
            }
            html=text(url,client=client)
            attempt++
        }
        return html
    }
    private fun router(url: String) = extractRouter(siteHtml(url)).getJSONObject("loaderData")
    private fun card(item: JSONObject): Series {
        val o=item.optJSONObject("video_data") ?: item
        val id=o.str("series_id")
        val groupId=o.optJSONObject("season_info")?.str("series_group_id").orEmpty()
        if(id.isNotEmpty() && groupId.isNotEmpty()) recordSeriesGroup(id,groupId)
        val count=o.optInt("episode_cnt",o.optJSONObject("series_episode_info")?.optInt("episode_cnt",0) ?: 0)
        val tags=o.optJSONArray("tags") ?: o.optJSONArray("category_list") ?: JSONArray()
        return Series(id,o.str("series_name").ifEmpty { o.str("series_title").ifEmpty { item.str("name") } },cleanUrl(o.str("series_cover")),o.str("series_intro"),o.str("episode_right_text").ifEmpty { if(count>0) "全 ${count} 集" else "" },(0 until minOf(tags.length(),5)).joinToString(" · ") { tags.optJSONObject(it)?.str("name") ?: tags.optString(it) })
    }
    private fun valid(rows: List<Series>) = rows.filter { it.id.matches(Regex("[0-9]{1,30}")) && it.title.isNotBlank() }.distinctBy { it.id }
    /**
     * The hot list of one shelf.
     *
     * The board serves twenty rows a page and has no page-size parameter to change that - measured
     * 2026-10-19, ten spellings (pageSize, page_size, size, limit, rows, count, per_page, num and
     * combinations), all twenty. Twenty is not a multiple of the app's six columns, so a page
     * drawn straight from the board always ends with a short row - the thing the rest of the app
     * avoids by making its own pages a multiple of the row width. The app therefore cuts its pages
     * out of this list with [HotRank.page].
     *
     * The list itself is every board of the shelf's routes, merged into one heat order, because
     * the heat is a per-show number that reads the same on every board. Merging the whole list is
     * also what makes the ranks mean anything: the comic board's number 21 is hotter than the AI
     * board's number 30, so without one order the 「第 41 名」 on the second screen can be hotter
     * than the 「第 40 名」 on the first - measured 2026-10-19, 5437万 on the first screen's last
     * card against 5500万 on the second screen's first.
     *
     * Fetching the whole shelf is the only way to get one order out of it: five requests for 真人剧,
     * ten for 漫剧 (two boards), two seconds measured. The list is held for the session, so turning
     * the page costs nothing more.
     *
     * A board that fails does not take the whole tab down: the rest still lists, and the shelf's
     * hot list is shorter rather than missing. Only every board failing is a failure.
     *
     * @param force fetch even when a list fetched recently is already held.
     */
    fun rankingList(type: ContentType = ContentType.SHORT, force: Boolean = false): HotRank.HotList = synchronized(rankingLock) {
        val now=System.currentTimeMillis()
        rankingCache[type]?.let { if(!force && !it.isStale(now)) return@synchronized it }
        var failure: Exception?=null
        val boards=mutableListOf<HotRank.Board>()
        for(route in type.routes) {
            var page=1
            while(page<=MAX_RANK_PAGES) {
                val board=try { HotRank.parse(siteHtml("$site/rank/${route.rankPath}?page=$page"),page,route) }
                catch(e: Exception) { if(failure==null) failure=e; break }
                if(board.items.isEmpty()) break
                boards+=board
                if(page>=board.totalPages) break
                page++
            }
        }
        if(boards.isEmpty()) throw failure ?: IOException("热播榜暂不可用")
        val list=HotRank.combine(boards,type)
        rankingCache[type]=list
        list
    }
    /**
     * Throws the fetched boards away, so the next request goes to the site again.
     *
     * Synchronized for the same reason [rankingList] is: it empties the very map that method
     * reads and writes, and a plain [LinkedHashMap] being emptied while another thread walks it
     * is not a safe thing to do.
     */
    fun clearRankingCache() = synchronized(rankingLock) { rankingCache.clear() }
    /**
     * One route's page, exactly as the site serves it.
     *
     * The walk consumes this, one route at a time, because each route has its own page count and
     * its own bookmark. Browsing does not: a type is browsed as the whole of it, which is
     * [home]'s job.
     *
     * The page count the site reports is carried along, because the app cannot work it out for
     * itself: a browsed page is drawn in a grid of the app's own width, so the rows on screen
     * say nothing about how many pages the site has. Measured 2026-10-20: 24 rows a page and 34
     * pages for every route (800 shows).
     */
    fun routePage(page: Int = 1, route: Route = Route.REAL_DRAMA): CatalogPage {
        require(page in 1..100)
        val data=router("$site/category/${route.categorySlug}"+if(page>1) "?page=$page" else "")
        val section=data.optJSONObject("category_page") ?: data.optJSONObject("category_$") ?: throw IOException("首页数据结构已变化")
        val rows=section.optJSONArray("recommendList") ?: section.optJSONObject("categoryData")?.optJSONArray("recommendList") ?: throw IOException("首页数据暂不可用")
        val items=valid(rows.objects().map(::card))
        val lastPage=section.optJSONObject("pagination")?.optInt("totalPages",100) ?: 100
        val totalPages=minOf(lastPage,100)
        return CatalogPage(items,items.isNotEmpty() && page<totalPages,totalPages=totalPages)
    }
    /**
     * Browse one of the catalogues the user picks, named by [ContentType].
     *
     * The retired `?tab=1&sort_type=1` browse path only ever reached 874 shows, and `sort_type` is
     * inert there anyway — 0/1/2/3/4 all answer with byte-identical first pages, so there was no
     * "newest first" ordering to ask for. The named routes are the site's real navigation.
     *
     * A type can be served by more than one route: 漫剧 is `comic-drama` **and** `ai-drama`, and
     * browsing 漫剧 shows both shelves. Each route keeps its own ordering, and they are concatenated
     * rather than interleaved — the first shelf's own "hot" list stays the first thing on screen, and
     * the second shelf follows it on the same page instead of 34 pages later.
     *
     * The hot board deliberately no longer hangs off this function: it is reached through
     * [ranking] alone, so browsing a category and reading a ranking stay separate views
     * instead of one silently replacing the other.
     */
    fun home(page: Int = 1, type: ContentType = ContentType.SHORT): CatalogPage {
        require(page in 1..100)
        // 漫剧这一档由两条货架拼成，其中一条挂掉时不该把整页变成空白：能拿多少算多少，
        // 页面照样能翻。只有两条都失败，才算这次请求失败。
        var failure: Exception?=null
        val pages=type.routes.mapNotNull { route ->
            try { routePage(page,route) } catch(e: Exception) { if(failure==null) failure=e; null }
        }
        if(pages.isEmpty()) throw failure ?: IOException("首页数据暂不可用")
        val items=pages.flatMap { it.items }.distinctBy { it.id }
        // 同一档的两条货架是齐步走的：一条走完了，这一页就不完整了。所以总页数取短的那条 ——
        // 再往后还能看到长出来的那条，可那不是这一档的完整一页。
        // 站方今天给三条货架报的都是 34 页（实测 2026-10-20，800 部，一页 24 条），取短的那条
        // 不改变今天的数字，但它写的是那条规则，而不是今天恰好相等。
        val totalPages=pages.mapNotNull { it.totalPages }.minOrNull()
        // 「还有下一页」和「一共有几页」必须是同一个数。不然页码选择器能翻到的最后一页，
        // 和「下一页」按到底的那一页，会打起来。
        val hasMore=if(totalPages!=null) items.isNotEmpty() && page<totalPages
            else items.isNotEmpty() && pages.any { it.hasMore }
        return CatalogPage(items,hasMore,totalPages=totalPages)
    }
    /**
     * Search the whole catalogue locally when an index is available, otherwise through the public page.
     *
     * The public page is the only source that still answers, and it answers with ten rows and no
     * way to ask for more: `?page=` and sixteen other paging names return byte-identical pages,
     * the page's JavaScript bundle makes no API call of its own, and the signed App endpoint
     * `reading/bookapi/search/tab/v/` returns HTTP 200 with a zero-byte body for every parameter
     * shape tried while `video_model/v1/` returns 24 KB in the same process. So the public page
     * alone is a ten-row ceiling no client change can lift - see [CatalogueIndex], which is built
     * from the catalogue pages that *do* work and turns ten rows into the full 2400.
     *
     * The server is still asked once per search, and whatever it returns that the index has never
     * seen is appended when the page has room. That keeps newly listed shows reachable without
     * letting ten unranked rows outrank a local exact match.
     *
     * Two server paths are used, and the difference between them is the whole reason a show
     * listed today is findable at all: the search-result path ranks by popularity and only hits
     * the show when the word is its whole title, while the suggestion path ranks by show name and
     * hits it on a fragment — measured 2026-10-24 on 《我刚穿越，校花竟是重生女帝》, which the
     * result path does not return on any of its 22 pages for 「我刚穿越」 or 「校花竟是重生女帝」,
     * and the suggestion path puts first for both. See [siteRows].
     *
     * [type] narrows the local index to one catalogue, and only when [local] can actually classify
     * its shows — see [CatalogueIndex.labelled]. It cannot narrow the server: the public search page
     * accepts no category parameter at all. That is not a loss in practice, because the server only
     * ever contributes ten top-up rows while the index answers with every match in the library.
     * Measured over the whole library on 2026-10-19 (2400 shows: 800 真人剧, 1600 漫剧),
     * 「都市」 hits 1042 shows of which 670 are 漫剧, so without the split most of what a genre
     * search wanted is mixed in with the other shelf. The three routes are disjoint, so the
     * split itself is clean.
     *
     * [CatalogPage.matchedCount] records how many rows actually mention the keyword. It is not a
     * nicety: the site answers every query with ten rows and never an empty list, so 「站内没有这部
     * 剧」 can only be decided client-side — see [mentions].
     */
    fun search(keyword: String, page: Int = 1, type: ContentType = ContentType.SHORT, local: CatalogueIndex? = null): CatalogPage {
        require(keyword.isNotBlank() && keyword.length<=80 && page in 1..100)
        // 站方的搜索接口只收 30 个字（2026-10-23 实测：超了回 400 invalid_query，
        // "Provide one non-empty search query of at most 30 characters"）。超长的话只能截。
        //
        // 截的是**问站方的那一句**，不是用户打的那一句：本机索引是我们自己的数据，没有这个限制。
        // 两侧各走各的路 —— 本机这一侧认「剧名是这几个字的开头」（[CatalogueIndex] 的 loose），
        // 站方答回来的行按 [answers] 判是不是命中。
        val siteKeyword=keyword.take(SITE_QUERY_LIMIT)
        val truncated=siteKeyword.length<keyword.length
        var fuzzy=false
        val localRows = if(local==null) emptyList() else local.searchAllowingTypo(keyword,SEARCH_LOCAL_LIMIT,type,truncated).let { (rows,relaxed) -> fuzzy=relaxed; rows }
        // 命中的总数要单独数一遍，不能从手上这份列表数出来。列表是给一页用的，总数是给
        // 「第 X/Y 页 · 共 N 部」用的，两者的口径必须一致 —— 之前总数是列表长度，而列表被
        // 截断过，于是「都市」明明命中 1042 部却写成「共 400 部」，翻过 13 页之后剩下的
        // 600 多部再也走不到，翻页还会撞上一张「没有找到相关剧」的空白页。
        // 命中为零时走的是错字容错，那份列表才是用户看到的，所以总数就取它。
        val localTotal=if(local==null) 0 else if(fuzzy) localRows.size else local.count(keyword,type,truncated)
        // The server is asked on page one only. Its ten rows merely top up a page that the local
        // index has not filled, so re-asking on page two would spend a request to return rows that
        // are already merged in - and with no index at all it would spend one to answer nothing.
        //
        // 取不到就算了，不能把整页拖下水：它只是补位，搜索的主体是本机索引。
        // 2026-10-22 实测站方把搜索页改成了纯前端渲染，这一路已经取不到了（首页/分类/榜单仍正常）。
        // 之前它一失败，整页就变成「暂时无法加载」，而本机索引里明明有上千条命中。
        //
        // 但「取不到」有两种，界面上不能都叫「暂时」：见 [ServerSearchProblem]。
        //
        // 站方有两条路：搜索结果（十条同类热门）和联想建议（按剧名找）。索引没答上来的时候
        // 两条都问 —— 索引答不上来的时候，多半正是站上新剧还没被走查收进去的时候，
        // 而搜索结果那一条路对半截词是找不到它的（见 [siteRows]）。
        var serverProblem=ServerSearchProblem.NONE
        val maxPages=if(localRows.size>=SEARCH_PAGE_SIZE) 1 else SITE_SEARCH_MAX_PAGES
        val askSuggestion=localRows.isEmpty()
        val cacheKey="$keyword|$maxPages|${if(askSuggestion) 1 else 0}"
        val serverRows=if(page==1) try {
            siteRows(siteKeyword,keyword,truncated,askSuggestion,maxPages).also { cacheSiteRows(cacheKey,it) }
        } catch(e: Exception) {
            clearCachedSiteRows(cacheKey)
            serverProblem=classifyServerFailure(e)
            emptyList()
        } else cachedSiteRows(cacheKey)
        // 分类过滤只在索引真能分类时才生效。索引里的每部剧都记着自己属于哪套目录，才谈得上
        // 「只看漫剧」；索引还欠着标签时（刚装上、或正在补建），硬过滤会把服务端的补位行全判成
        // 「不属于真人剧」而丢掉，搜什么都不出东西 —— 一个看起来生效、实际把人全筛没了的开关，
        // 比没有这个开关更糟。所以这里退回不过滤，界面上另有交代。
        //
        // 索引里根本没有的那些行同样不能丢。站方搜索能搜到的剧，比本机走查得到的多：走查只覆盖
        // 三条分类目录共 2400 部，而《回到心跳开始时》在站方搜索里是第一行，在这 2400 部里一部
        // 都没有（2026-10-19 实测）。这类剧只有站方搜索这一条路，索引永远装不下它；把它按
        // 「不属于当前分类」筛掉，等于让这部剧从此搜不到 —— 恰恰是过滤最不该做的事。
        // 索引判不出来的行一律留下：分类过滤只筛索引能分类的行，判不出来的就别替它下结论。
        // （type 是非空的，所以这里没有 type==null 这一说；编译器本来就在报它恒为 false。）
        // 分类过滤优先采用本机索引记下的目录归属；目录外（或索引尚未建完）的条目，若来自 App v5 搜索，
        // 则按站方随卡片下发的 video_category_type / ai_usage_type 精准区分真人剧与漫剧；
        // 仅当两侧都无分类信息时（例如降级到官网搜索的目录外剧集）才放行，避免误杀新剧。
        val scoped = serverRows.filter { row ->
            val knownType = (if (local?.labelled == true) local.routeOf(row.id)?.type else null)
                ?: cachedAppSearchType(row.id)
            knownType == null || knownType == type
        }
        val known = localRows.mapTo(HashSet()) { it.id }
        val unseen = scoped.filterNot { it.id in known }
        // A local hit has to stay alone: 搜「雾锁情迷」finds exactly one show, and topping the page
        // up with the server's fuzzy rows would bury nine unrelated dramas under it. When the index
        // finds nothing at all those rows are the only thing left to show, and they are shown whole
        // under the 「以下是同类推荐」 notice instead.
        val orderBySeason = seasonNumber(keyword) == null
        val groupLookup: (Series) -> String? = { cachedSeriesGroup(it.id) }
        val filler = if(localRows.isEmpty()) {
            unseen
        } else {
            val directUnseen = unseen.filter { answers(it.title,keyword,truncated) }
            if(orderBySeason) {
                val hitGroups = (localRows + directUnseen).mapNotNull(groupLookup).toSet()
                if(hitGroups.isEmpty()) directUnseen
                else unseen.filter { answers(it.title,keyword,truncated) || cachedSeriesGroup(it.id) in hitGroups }
            } else {
                directUnseen
            }
        }
        val window: List<Series>
        val total: Int
        val matched: Int
        if(localRows.isEmpty()) {
            // No index, or the index matched nothing: the server rows are all there is.
            // 命中的排前面，同类推荐排后面。站方搜索结果那一条路给的是十条同类热门，
            // 而新剧常常只在联想建议那一行里 —— 排在十条不相干的后面，就等于没有。
            // 用户未指定具体季号时，同系列多季剧在各自区块内按季号升序排列；若已指明季号则保留相关度先后，避免把目标季压到后面。
            val rawLiteralHits=scoped.filter { answers(it.title,keyword,truncated) }
            val rawHits=if(orderBySeason) {
                val hitGroups=rawLiteralHits.mapNotNull(groupLookup).toSet()
                if(hitGroups.isEmpty()) rawLiteralHits
                else scoped.filter { answers(it.title,keyword,truncated) || cachedSeriesGroup(it.id) in hitGroups }
            } else {
                rawLiteralHits
            }
            val hits=if(orderBySeason) orderSeriesBySeason(rawHits,groupLookup) else rawHits
            val hitIds=hits.mapTo(HashSet()) { it.id }
            val rawRest=scoped.filterNot { it.id in hitIds }
            val rest=if(orderBySeason) orderSeriesBySeason(rawRest,groupLookup) else rawRest
            val ordered=hits + rest
            window=ordered.drop((page-1)*SEARCH_PAGE_SIZE).take(SEARCH_PAGE_SIZE)
            total=ordered.size
            matched=hits.size
        } else {
            val rawCombined=localRows + filler
            val combined=if(orderBySeason) orderSeriesBySeason(rawCombined,groupLookup) else rawCombined
            window=combined.drop((page-1)*SEARCH_PAGE_SIZE).take(SEARCH_PAGE_SIZE)
            // A local hit counts even when the word is only in the tags — 《雾锁情迷》 carries a
            // 「总裁」 tag — otherwise the tab would claim 「站内没有《总裁》」 while listing exactly
            // the shows that matched it.
            matched=localTotal + filler.size
            total=localTotal + filler.size
        }
        val hasMore = total > page*SEARCH_PAGE_SIZE
        return CatalogPage(window.distinctBy { it.id },hasMore,null,matched,total,fuzzy,serverProblem=serverProblem)
    }
    /**
     * 站方那一路的失败，是「等一等就好」还是「等不来」。
     *
     * 站方用 5xx 说「现在不行，过会儿再来」（实测约百分之一），用 4xx 说「这个查询我不接」——
     * 后者是常驻的，等下去也不会变。形状变了（答了但读不懂）同样是常驻的：等不会把站方改回去。
     *
     * 所以：5xx 归「暂时」，4xx 和读不懂归「用不了」。网络错误（超时、断线）也是暂时的 ——
     * 它跟 5xx 是同一种事。
     */
    private fun classifyServerFailure(e: Exception): ServerSearchProblem = when {
        e is SearchShapeChangedException -> ServerSearchProblem.REJECTED
        e is HttpStatusException && e.code in 400..499 -> ServerSearchProblem.REJECTED
        e is org.json.JSONException -> ServerSearchProblem.REJECTED
        else -> ServerSearchProblem.UNAVAILABLE
    }
    private data class SiteSearchPage(val items: List<Series>, val hasMore: Boolean)
    private data class AppSearchPage(
        val items: List<Series>,
        val hasMore: Boolean,
        val searchId: String,
        val passback: String,
        val nextOffset: Int,
    )

    private fun parseCategorySchemaTags(raw: String): String {
        if (raw.isBlank()) return ""
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return ""
        return (0 until minOf(array.length(), 5))
            .mapNotNull { array.optJSONObject(it)?.str("name")?.takeIf { n -> n.isNotEmpty() } }
            .joinToString(" · ")
    }

    private fun extractAppSearchGroupId(cell: JSONObject, video: JSONObject): String {
        val detail = video.optJSONObject("video_detail")
        video.optJSONObject("season_info")?.str("series_group_id")?.takeIf { it.isNotEmpty() }?.let { return it }
        detail?.optJSONObject("season_info")?.str("series_group_id")?.takeIf { it.isNotEmpty() }?.let { return it }
        val longPress = cell.optJSONObject("cell_long_press_action") ?: return ""
        val actions = longPress.optJSONArray("new_long_press_action_card_playlet") ?: return ""
        for (action in actions.objects()) {
            val albumId = action.optJSONObject("selection_dislike_report_extra")?.str("album_id").orEmpty()
            if (albumId.isNotEmpty()) return albumId
        }
        return ""
    }

    private fun appSearchCard(cell: JSONObject, video: JSONObject): Series {
        val detail = video.optJSONObject("video_detail")
        val id = video.str("series_id")
            .ifEmpty { detail?.str("series_id_str").orEmpty() }
            .ifEmpty { cell.str("book_id") }
        val title = detail?.str("series_title").orEmpty()
            .ifEmpty { video.str("title") }
            .ifEmpty { cell.str("cell_name") }
        val cover = cleanUrl(
            video.str("cover")
                .ifEmpty { detail?.str("series_cover").orEmpty() }
                .ifEmpty { video.str("cover_url") }
        )
        val intro = detail?.str("series_intro").orEmpty().ifEmpty { video.str("video_desc") }
        val count = video.optInt("episode_cnt", detail?.optInt("episode_cnt", 0) ?: 0)
        val badge = detail?.str("episode_right_text").orEmpty()
            .ifEmpty { if (count > 0) "全 ${count} 集" else "" }
        val tags = parseCategorySchemaTags(
            video.str("category_schema").ifEmpty { detail?.str("category_schema").orEmpty() }
        )
        if (id.isNotEmpty()) {
            if (detail != null) {
                val inferred = if (
                    detail.str("video_category_type").equals("ai_video", ignoreCase = true) ||
                    detail.optInt("ai_usage_type", 0) > 0
                ) ContentType.COMIC else ContentType.SHORT
                recordAppSearchType(id, inferred)
            }
            val groupId = extractAppSearchGroupId(cell, video)
            if (groupId.isNotEmpty()) recordSeriesGroup(id, groupId)
        }
        return Series(id, title, cover, intro, badge, tags)
    }

    private fun parseAppSearchPage(text: String, tabType: Int = APP_SEARCH_DRAMA_TAB, fallbackOffset: Int = 0): AppSearchPage? {
        if (text.isBlank()) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val hasCode = root.has("code") || root.has("Code")
        if (hasCode) {
            val code = if (root.has("code")) root.optInt("code", -1) else root.optInt("Code", -1)
            if (code != 0) return null
        }
        val tabs = root.optJSONArray("search_tabs")
            ?: root.optJSONObject("data")?.optJSONArray("search_tabs")
            ?: return null
        val tab = tabs.objects().firstOrNull { it.optInt("tab_type", -1) == tabType } ?: return null
        val cells = tab.optJSONArray("data") ?: JSONArray()
        val rawItems = mutableListOf<Series>()
        for (cell in cells.objects()) {
            val videos = cell.optJSONArray("video_data")
            if (videos != null && videos.length() > 0) {
                for (v in videos.objects()) rawItems += appSearchCard(cell, v)
                continue
            }
            val lynxRaw = cell.str("lynx_data")
            if (lynxRaw.isNotEmpty()) {
                val lynx = runCatching { JSONObject(lynxRaw) }.getOrNull()
                val subCells = lynx?.optJSONArray("cell_data")?.objects().orEmpty()
                for (sub in subCells) {
                    val subVideos = sub.optJSONArray("video_data")?.objects().orEmpty()
                    for (v in subVideos) rawItems += appSearchCard(sub, v)
                }
            }
        }
        val items = valid(rawItems)
        val hasMore = tab.optBoolean("has_more", false) && items.isNotEmpty()
        val searchId = tab.str("search_id")
        val passback = tab.str("passback")
        val nextOffset = tab.optInt("next_offset", fallbackOffset + cells.length())
        return AppSearchPage(items, hasMore, searchId, passback, nextOffset)
    }

    /**
     * 走站方 App v5 签名剧集搜索接口拉取一页（每页 20 部剧）。
     *
     * 所有 host 都返回空答/非预期响应（可能是当前匿名身份在有效期内提前被软封）时，
     * 按与 [streamDoors] 相同的冷却规则轮换一次身份再试一轮；遇到断网等不可通过换号恢复的异常则直接返回 null。
     * 设备注册不可用或仍无有效响应时返回 null，交由调用方无缝降级到官网接口。
     */
    private fun appSearchPage(keyword: String, offset: Int = 0, searchId: String = "", passback: String = ""): AppSearchPage? {
        val hosts = PlaybackProfiles.active.v5.tabGate.hosts
        for (round in 0 until PLAYBACK_IDENTITY_ROUNDS) {
            val identity = try { playbackIdentity() }
            catch (e: CancelledException) { throw e }
            catch (_: Exception) { return null }
            var sawEmptyOrRejected = false
            for (host in hosts) {
                val text = try {
                    addressLookup { client ->
                        V5Playback.searchTab(client, identity, keyword, offset, searchId, passback, clock(), host)
                    }
                } catch (e: CancelledException) {
                    throw e
                } catch (e: Exception) {
                    if (fallbackCannotHelp(e)) return null
                    continue
                }
                parseAppSearchPage(text, fallbackOffset = offset)?.let { return it }
                sawEmptyOrRejected = true
            }
            if (round == 0 && sawEmptyOrRejected && rotatePlaybackIdentity(clock(), identity)) continue
            break
        }
        return null
    }

    private fun hasMultiSeasonCluster(items: List<Series>): Boolean =
        items.groupingBy { item ->
            cachedSeriesGroup(item.id)?.let { "\u0001$it" }
                ?: normalizeForSearch(seriesBaseTitle(item.title))
        }
            .eachCount()
            .any { (base, count) -> base.isNotEmpty() && count >= 3 }

    /**
     * 站方搜索的一页（每页 10 条）。
     *
     * 2026-10-22 实测：站方把 `/search/{关键词}` 改成了**纯前端渲染** —— HTML 里不再有
     * `_ROUTER_DATA` 数据块（三个不同关键词返回的页面字节完全相同），数据改由
     * `/api/search/result?query=…` 下发。**参数名是 `query`，不是 `keyword`**（用 keyword
     * 回的是 400，用 query 才回 200）。
     *
     * 第 1 页不带 `page` 参数以保持兼容；第 2 页起带 `&page=$page`。
     * 这个接口只收 30 个字（[SITE_QUERY_LIMIT]），超了回 400。截断在 [search] 里做。
     */
    private fun publicSearchPage(keyword: String, page: Int = 1): SiteSearchPage {
        val pageParam=if(page>1) "&page=$page" else ""
        val body=text("$site/api/search/result?query=${Signer.encode(keyword)}$pageParam")
        val json=JSONObject(body)
        val rows=json.optJSONArray("searchList") ?: throw SearchShapeChangedException()
        val items=valid(rows.objects().map(::card))
        val hasMore=json.optBoolean("hasMore",false) && items.isNotEmpty()
        return SiteSearchPage(items,hasMore)
    }
    /**
     * 站方的两条路，合起来才是「新剧搜得到」的那一条路。
     *
     * 搜索结果那条路（`/api/search/result`）**只在用户打了完整剧名时才命中**：站方是模糊排序、
     * 固定十条，同类的热门剧挤在前面。实测 2026-10-24：《我刚穿越，校花竟是重生女帝》（当天上架，
     * 站方漫剧目录第 15 页）用完整剧名查是**第一行**，用「我刚穿越」或「校花竟是重生女帝」查，
     * **翻完 22 页（220 行）也不出现**。新剧还没进本机索引时，这条路等于没有。
     *
     * 联想建议那条路（`/api/search/suggestion/`）是**按剧名**排的，半截词就够得着：同样这两个
     * 半截词，它都把这部剧排在**第一行**（同一天实测）。新剧还没进本机索引时，这是唯一一条
     * 能找到它的路 —— 而本机索引要等走查目录才收得到，站上新到目录里得再等一天。
     *
     * 多季长剧在搜索结果里会铺到第 2–4 页（如「凡人仙葫」共 30 季跨第 1–4 页），仅拿第 1 页
     * 10 条会漏掉大量季数。若第 1 页有字面命中或联想建议命中，继续按页拉取并提前在无新内容时止步。
     */
    private fun siteRows(keyword: String, rawKeyword: String, truncated: Boolean, askSuggestion: Boolean, maxPages: Int): List<Series> {
        val rows=mutableListOf<Series>()
        var failure: Exception?=null
        // 「答了」和「答回几行」是两件事：站方对一个没有的剧回一个空列表，那是答案，不是故障。
        var answered=false
        var suggestionRows=emptyList<Series>()
        // 2026-12-10 起官网 /api/search/result 接入风控网关（无 a_bogus 回 HTTP 444），
        // 优先走 App v5 签名剧集搜索（每页 20 部，稳定翻页），失败时自动降级到官网接口。
        val appPage1=appSearchPage(rawKeyword)
        if(appPage1!=null) {
            rows+=appPage1.items
            answered=true
            if(askSuggestion) {
                try { suggestionRows=suggestionSearch(keyword); rows+=suggestionRows }
                catch(e: CancelledException) { throw e }
                catch(_: Exception) { }
            }
            if(appPage1.hasMore && maxPages>1) {
                val hasLiteralHits=appPage1.items.any { answers(it.title,rawKeyword,truncated) }
                val hasSuggestionHits=suggestionRows.isNotEmpty()
                val hasCluster=hasMultiSeasonCluster(appPage1.items)
                val seenResultIds=appPage1.items.mapTo(HashSet()) { it.id }
                val limit=when {
                    hasLiteralHits -> minOf(maxPages,APP_SEARCH_MAX_PAGES)
                    hasSuggestionHits || hasCluster -> minOf(maxPages,APP_SEARCH_FUZZY_PAGES)
                    else -> 1
                }
                var cur: AppSearchPage = appPage1
                for(p in 2..limit) {
                    val next=appSearchPage(rawKeyword,cur.nextOffset,cur.searchId,cur.passback) ?: break
                    val fresh=next.items.filter { seenResultIds.add(it.id) }
                    rows+=next.items
                    cur=next
                    if(!next.hasMore || fresh.isEmpty()) break
                    if(hasLiteralHits && next.items.none { answers(it.title,rawKeyword,truncated) }) break
                }
            }
            return rows.distinctBy { it.id }
        }
        var page1: SiteSearchPage?=null
        try { page1=publicSearchPage(keyword,1); rows+=page1.items; answered=true } catch(e: Exception) { failure=e }
        if(askSuggestion) {
            try { suggestionRows=suggestionSearch(keyword); rows+=suggestionRows; answered=true } catch(e: Exception) { if(failure==null) failure=e }
        }
        if(page1!=null && page1.hasMore && maxPages>1) {
            val hasLiteralHits=page1.items.any { answers(it.title,rawKeyword,truncated) }
            val hasSuggestionHits=suggestionRows.isNotEmpty()
            val seenResultIds=page1.items.mapTo(HashSet()) { it.id }
            val limit=when {
                hasLiteralHits -> maxPages
                hasSuggestionHits -> minOf(maxPages,SITE_SEARCH_FUZZY_PAGES)
                else -> 1
            }
            for(p in 2..limit) {
                val next=try { publicSearchPage(keyword,p) }
                catch(e: CancelledException) { throw e }
                catch(_: Exception) { break }
                val fresh=next.items.filter { seenResultIds.add(it.id) }
                rows+=next.items
                if(!next.hasMore || fresh.isEmpty()) break
                if(hasLiteralHits && next.items.none { answers(it.title,rawKeyword,truncated) }) break
            }
        }
        if(!answered && failure!=null) throw failure
        return rows.distinctBy { it.id }
    }
    /**
     * 站方的联想建议：比搜索结果更会找新剧的那一条路。
     *
     * 建议里的行分好几种，只一种能进列表：
     * - `short_play_name` 且 video_data 齐全 —— 剧名、id、集数、封面都在，能直接用。
     * - `title` 型的行，id 藏在 `keyword` 里，但那是**另一部剧**的 id，收进来就是个笃定的错答案。
     * - `common_query` / `category` / `short_play_actor` 型的行根本没有剧。
     *
     * video_data 空着的 `short_play_name` 行同样不能要：实测「我刚穿越，校花竟是重生女帝第二季」
     * （id 7699791879176473662）的详情页回 **404**，收进来就是一部点开就报错的剧 ——
     * 站方给同一部剧的两个条目里，有一个是死的（见 docs/research/2026-10-23-hongguo-search-api.md）。
     */
    private fun suggestionSearch(keyword: String): List<Series> {
        val url="$site/api/search/suggestion/?query=${Signer.encode(keyword)}"
        val body=try {
            text(url)
        } catch(e: HttpStatusException) {
            if(e.code != 503) throw e
            try { Thread.sleep(SUGGESTION_RETRY_DELAY_MS) } catch(_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancelledException()
            }
            text(url)
        }
        val rows=JSONObject(body).optJSONArray("suggestionList") ?: throw SearchShapeChangedException()
        return valid(rows.objects()
            .filter { it.optString("word_type")=="short_play_name" }
            .filter { (it.optJSONObject("video_data")?.optInt("episode_cnt",0) ?: 0) > 0 }
            .map(::card))
    }
    fun detail(id: String): Detail {
        require(id.matches(Regex("[0-9]{1,30}")))
        val o=try {
            router("$site/detail?series_id=$id").optJSONObject("detail_page")?.optJSONObject("seriesDetail")
        } catch(e: CancelledException) {
            throw e
        } catch(e: Exception) {
            // 2026-12-16 实测：官网详情页高频返回 byted_acrawler WAF 挑战页（无 _ROUTER_DATA）。
            // 重试仍未拿到官网页时，回落站方 App 目录接口（同时含 book_info 与全量 item_data_list）。
            directoryDetail(id)?.let { return it }
            throw e
        }
        if(o==null) {
            directoryDetail(id)?.let { return it }
            throw IOException("剧集详情暂不可用")
        }
        val raw=o.optJSONArray("vid_list")
        val numeric=Regex("[0-9]{1,30}")
        val webEpisodes=raw?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
        val episodes=if(webEpisodes.isNotEmpty() && webEpisodes.all { it.matches(numeric) } && webEpisodes.distinct().size==webEpisodes.size) {
            webEpisodes
        } else {
            // 2026-11-27 实测：官网详情页把 vid_list 改成了仅 5 条的混淆串（v1_...），
            // 不再下发全集纯数字 id。回落站方 App 目录接口拿全量纯数字 item_id。
            directoryEpisodes(id) ?: throw IOException("分集数据异常")
        }
        val groupId=o.optJSONObject("season_info")?.str("series_group_id").orEmpty()
        if(groupId.isNotEmpty()) recordSeriesGroup(id,groupId)
        return Detail(card(o).copy(id=id),episodes)
    }

    /**
     * 走站方 App 目录接口 `/reading/bookapi/directory/all_items/v/` 取全量纯数字分集 id。
     *
     * 先试 v4 签名（免设备注册，不消耗发号配额）；空答或失败再退到 v5 签名（复用已注册身份）。
     */
    private fun <T> queryDirectory(bookId: String, parse: (String) -> T?): T? {
        val hosts=PlaybackProfiles.active.v5.tabGate.hosts
        for(host in hosts) {
            val text=try { directoryItemsV4(host,bookId) }
            catch(e: CancelledException) { throw e }
            catch(_: Exception) { "" }
            parse(text)?.let { return it }
        }
        val identity=try { playbackIdentity() }
        catch(e: CancelledException) { throw e }
        catch(_: Exception) { return null }
        for(host in hosts) {
            val text=try { addressLookup { client -> V5Playback.directoryItems(client,identity,bookId,clock(),host) } }
            catch(e: CancelledException) { throw e }
            catch(_: Exception) { "" }
            parse(text)?.let { return it }
        }
        return null
    }

    private fun directoryEpisodes(bookId: String): List<String>? = queryDirectory(bookId, ::parseDirectoryEpisodes)

    private fun directoryDetail(bookId: String): Detail? = queryDirectory(bookId) { parseDirectoryDetail(bookId, it) }

    private fun parseDirectoryDetail(bookId: String, text: String): Detail? {
        val episodes=parseDirectoryEpisodes(text) ?: return null
        val bookInfo=runCatching { JSONObject(text).optJSONObject("data")?.optJSONObject("book_info") }.getOrNull() ?: return null
        val title=bookInfo.str("book_name").ifEmpty { bookInfo.str("original_book_name") }
        if(title.isBlank()) return null
        val cover=cleanUrl(bookInfo.str("thumb_url").ifEmpty { bookInfo.str("detail_page_thumb_url") })
        val description=bookInfo.str("book_abstract_v2").ifEmpty { bookInfo.str("abstract") }
        val count=bookInfo.optInt("serial_count",episodes.size)
        val badge=if(count>0) "全 $count 集" else ""
        val tags=parseCategorySchemaTags(bookInfo.str("category_schema")).ifEmpty {
            bookInfo.str("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(5).joinToString(" · ")
        }
        return Detail(Series(bookId,title,cover,description,badge,tags),episodes)
    }

    private fun directoryItemsV4(host: String, bookId: String): String {
        val dev=LinkedHashMap(VendorConstants.newDevice())
        dev["book_id"]=bookId
        dev["need_version"]="true"
        val signed=signer.sign("https://$host/reading/bookapi/directory/all_items/v/",dev,null)
        val req=Request.Builder().url(signed.url).get()
        signed.headers.forEach { (k,v) -> req.header(k,v) }
        return addressLookup { client ->
            RequestScope.execute(client.newCall(req.build())) { response ->
                if(!response.isSuccessful) throw HttpStatusException(response.code)
                response.body?.string() ?: ""
            }
        }
    }

    private fun parseDirectoryEpisodes(text: String): List<String>? {
        if(text.isBlank()) return null
        val root=runCatching { JSONObject(text) }.getOrNull() ?: return null
        val hasCode=root.has("code") || root.has("Code")
        if(hasCode) {
            val code=if(root.has("code")) root.optInt("code",-1) else root.optInt("Code",-1)
            if(code!=0) return null
        } else if(!root.optString("message").equals("SUCCESS",ignoreCase=true)) {
            return null
        }
        val list=root.optJSONObject("data")?.optJSONArray("item_data_list") ?: return null
        if(list.length()==0) return null
        val numeric=Regex("[0-9]{1,30}")
        val ids=LinkedHashSet<String>(list.length())
        for(i in 0 until list.length()) {
            val itemId=list.optJSONObject(i)?.optString("item_id")?.trim().orEmpty()
            if(!itemId.matches(numeric)) return null
            ids+=itemId
        }
        return if(ids.isEmpty()) null else ids.toList()
    }
    /**
     * Find the other seasons of the same show.
     *
     * The App shows a 「系列剧」 tab, but no server-side endpoint exposes that relationship: every
     * `/novel/series/` and `/novel/bookapi/series_*` path answers 404 (verified with a working
     * control request against `video_model/v1/`), the public detail page carries no series field,
     * and the reference APK's DEX has no `season`/`sub_series` string at all. Each season is simply
     * its own `series_id` whose title carries a season marker.
     *
     * So this recovers the relationship the only way the remaining data allows: search the base
     * title and keep whatever normalises onto the same base. That is deliberately conservative —
     * 「变废为宝…」 and 「捡废为宝…」 are different shows that both have a 第二季, and fuzzy
     * matching would wrongly merge them, so titles must be identical after the marker is removed.
     *
     * Returns the current series' siblings only; it is never empty-throwing, because a lone-season
     * show is the normal case and must not surface an error.
     */
    fun seasons(series: Series, local: CatalogueIndex? = null): List<SeasonEntry> {
        if(!series.id.matches(Regex("[0-9]{1,30}"))) return emptyList()
        val base=seriesBaseTitle(series.title)
        val normalizedBase=normalizeForSearch(base)
        if(normalizedBase.isEmpty()) return emptyList()
        val siteKeyword=base.take(SITE_QUERY_LIMIT)
        val collected=mutableListOf<Series>()
        if(local!=null) runCatching { collected+=local.search(base,200) }
        val seenSiteIds=HashSet<String>()
        var targetGroupId=cachedSeriesGroup(series.id)
        var appPage=appSearchPage(base)
        if(appPage!=null) {
            var p=1
            while(appPage!=null) {
                val current=appPage
                val fresh=current.items.filter { seenSiteIds.add(it.id) }
                collected+=fresh
                if(targetGroupId==null) targetGroupId=cachedSeriesGroup(series.id)
                val hasRelevant=current.items.any {
                    (targetGroupId!=null && cachedSeriesGroup(it.id)==targetGroupId) ||
                        mentions(it.title,base) ||
                        normalizeForSearch(seriesBaseTitle(it.title))==normalizedBase
                }
                if(!current.hasMore || fresh.isEmpty() || !hasRelevant || p>=SEASONS_APP_MAX_PAGES) break
                p++
                appPage=appSearchPage(base,current.nextOffset,current.searchId,current.passback)
            }
        } else {
            for(p in 1..SEASONS_MAX_PAGES) {
                val page=try { publicSearchPage(siteKeyword,p) }
                catch(e: CancelledException) { throw e }
                catch(_: Exception) { break }
                val fresh=page.items.filter { seenSiteIds.add(it.id) }
                collected+=fresh
                if(!page.hasMore || fresh.isEmpty()) break
                val hasRelevant=page.items.any { mentions(it.title,base) || normalizeForSearch(seriesBaseTitle(it.title))==normalizedBase }
                if(!hasRelevant) break
            }
        }
        runCatching { collected+=suggestionSearch(siteKeyword) }
        if(targetGroupId==null) targetGroupId=cachedSeriesGroup(series.id)
        return collected
            .filter { candidate ->
                val candidateGroup = cachedSeriesGroup(candidate.id)
                when {
                    // 优先以站方同系列分组 ID（series_group_id / album_id）归并：
                    // 1) 同组直接归并（覆盖中途改名前缀、篇名副标题等场景）；
                    // 2) 双方均有分组 ID 但不同组时绝不误并；
                    // 3) 仅当至少一方缺少分组 ID（本地索引/联想建议/官网降级）时回退精确基名匹配。
                    targetGroupId != null && candidateGroup != null -> candidateGroup == targetGroupId
                    else -> normalizeForSearch(seriesBaseTitle(candidate.title)) == normalizedBase
                }
            }
            .distinctBy { it.id }
            .map { SeasonEntry(it,seasonNumber(it.title) ?: 1) }   // 无季号者即第一季
            .sortedWith(
                compareBy<SeasonEntry>(
                    { it.season },
                    { if (seasonNumber(it.series.title) == null) 0 else 1 },
                    { it.series.title },
                    { it.series.id }
                )
            )
    }

    /**
     * Resolve a playable stream, asking the three doors in the order that answers today.
     *
     * The first door is the endpoint as it answers now: a registered identity and no signature -
     * see [registeredStream]. It covers every episode of a show.
     *
     * The second is the signed endpoint `novel/player/video_model/v1/` with a top-level `video_id`
     * string. It answered until 2026-10-27 and may answer again, so it stays - but a signed
     * request that arrives with an identity made up on the spot is refused with HTTP 200 and a
     * zero-byte body, which is why it is no longer the door that is asked first.
     *
     * The public player page is the last one: it needs no signature and survives the API going
     * away again, but it hosts only the first three episodes at 360p.
     */
    /**
     * The address of one episode.
     *
     * [window] is the run of episodes the episode sits in - the list the detail page holds. It
     * is not used to choose a different episode: it is used so that one registration can serve
     * the whole run, which is the only way the registration limit stops being the thing that
     * breaks a long show.
     */
    /**
     * Drops any cached stream addresses for [id], without touching the shared device identity
     * or its rotation cooldown. Called when playback hits an expired or broken CDN URL.
     */
    fun invalidateAddress(id: String) = synchronized(addressLock) {
        addressCache.remove(id)
        Unit
    }
    /**
     * Returns the next lower quality ceiling for [id] that actually resolves to a different
     * rendition than [excludeUrls], or null when the cached episode has no remaining alternative.
     * Falls back to the static quality ladder when [id] is not in the address cache.
     */
    fun nextLowerQuality(id: String, currentQuality: Int, excludeUrls: Set<String> = emptySet()): Int? {
        val cached=cachedRenditions(id)
        if(cached!=null) {
            val remaining=cached.filter { it.url !in excludeUrls }
            if(remaining.isEmpty()) return null
            val lower=remaining.map { it.height }.filter { it in 1 until currentQuality }.maxOrNull()
            if(lower!=null) return lower
            // Another rendition at the same height (e.g. AVC vs HEVC) is still worth trying.
            return remaining.firstOrNull()?.height?.takeIf { it>0 }
        }
        return listOf(1080,720,540,480,360).firstOrNull { it<currentQuality }
    }
    fun stream(seriesId: String, id: String, maxQuality: Int = 1080, window: List<String> = emptyList(), excludeUrls: Set<String> = emptySet()): StreamInfo {
        require(seriesId.matches(Regex("[0-9]{1,30}")) && id.matches(Regex("[0-9]{1,30}")))
        return try { streamDoors(seriesId,id,maxQuality,window,excludeUrls) }
        catch(e: Exception) {
            // The caller is the person waiting in front of the set, so a failure of the network
            // is named as what it is: the address could not be obtained, and the next thing that
            // helps is another attempt at the address - not another quality.
            //
            // A refusal keeps its own wording: it is a different thing, and it says more about
            // the site than a generic failure would.
            when(e) {
                is AddressLookupException,is SampleClipException,is RegistrationUnavailableException -> throw e
                is PublicPageHasNoEpisodeException -> throw e
                else -> {
                    if(isCancellation(e)) throw e
                    if(isNetworkFailure(e)) throw AddressLookupException(isTimeoutFailure(e),e)
                    throw e
                }
            }
        }
    }
    /**
     * Asks the doors in the order that answers today.
     *
     * The doors themselves are described on [stream]; this is where the order is decided.
     */
    private fun streamDoors(seriesId: String, id: String, maxQuality: Int, window: List<String>, excludeUrls: Set<String>): StreamInfo {
        cachedAddress(id,maxQuality,excludeUrls)?.let { return it }
        // 2026-11-16 起站方换了取址协议：v5 的 POST 门是现在还在答的那条，先问它。
        var failure: Exception?=null
        // 一集最多用 [PLAYBACK_IDENTITY_ROUNDS] 个身份：两道门都空答才换号，
        // 而且换号有冷却（见 [rotatePlaybackIdentity]）—— 换号要花站方的发号配额，
        // 2026-11-20 实测换得太勤会把配额打爆（注册被拒 + 10 分钟退避）。
        for(round in 0 until PLAYBACK_IDENTITY_ROUNDS) {
            val identity=playbackIdentity()
            try { return v5Stream(id,maxQuality,identity,excludeUrls) }
            catch(v5: Exception) {
                if(v5 is CancelledException || fallbackCannotHelp(v5)) throw v5
                try { return tabStream(id,maxQuality,identity,excludeUrls) }
                catch(tab: Exception) {
                    if(tab is CancelledException) throw tab
                    tab.addSuppressed(v5); failure=tab
                    if(fallbackCannotHelp(tab)) throw tab
                    // 这个身份两道门都空答：换一个身份再来一轮（冷却期内就不换，
                    // 若其他线程已换好新身份则直接复用新身份）。
                    if(round==0 && rotatePlaybackIdentity(clock(),identity)) continue
                    break
                }
            }
        }
        val problem=failure ?: EmptySignedAnswerException()
        // 它空答时站方没说原因，往后退回老门；老门也空答才轮到公开页（只有 10 秒试看）。
        if(fallbackCannotHelp(problem)) throw problem
        try { return streamDoorsLegacy(seriesId,id,maxQuality,window,excludeUrls) }
        catch(legacy: Exception) { legacy.addSuppressed(problem); throw legacy }
    }

    /**
     * 老的三道门：注册身份 → 签名 POST → 公开页。
     *
     * 2026-11-10 起站方把 POST /novel/player/multi_video_model/v1/ 这一族关掉了（带签名的
     * 请求一律 HTTP 200 + 0 字节），所以这一串只剩公开页还有用 —— 但公开页只有 10 秒试看。
     */
    private fun streamDoorsLegacy(seriesId: String, id: String, maxQuality: Int, window: List<String>, excludeUrls: Set<String>): StreamInfo {
        try { return registeredStream(id,maxQuality,window,excludeUrls) }
        catch(registered: Exception) {
            // The signed door sits on the same host as the registered one, so when the first
            // attempt died of the network the second one dies of the same network - and the
            // wait before the person hears anything grows with it. The public page is another
            // host, but it only has the ten-second sample, so it is not worth a detour either.
            if(fallbackCannotHelp(registered)) throw registered
            try { return signedStream(id,maxQuality) }
            catch(signed: Exception) {
                if(fallbackCannotHelp(signed)) {
                    signed.addSuppressed(registered); throw signed
                }
                try { return webStream(seriesId,id,maxQuality) }
                catch(web: Exception) {
                    // The public page hosts only the first three episodes, so its 404 means 「这一集
                    // 不在公开页上」 - not 「这部剧只有 3 集」. Saying the latter about a whole show
                    // because one attempt was refused is a permanent-sounding verdict drawn from a
                    // page that never had the episode in it, and it is exactly what the signed path
                    // falling back there used to produce.
                    if(signed is EmptySignedAnswerException && web is PublicPageHasNoEpisodeException) {
                        web.addSuppressed(signed)
                        throw EmptySignedAnswerException()
                    }
                    web.addSuppressed(signed); throw web
                }
            }
        }
    }
    /**
     * 一集播放地址，走官方 App 现在用的那条 GET 路。
     *
     * 2026-11-10 实测：站方把 POST /novel/player/multi_video_model/v1/ 这一族关掉了 —— 带签名的
     * 请求一律回 HTTP 200 + 0 字节（软拦截，看不到任何错误码）。换成 App 现在这条
     * GET /reading/bookapi/video_tab/multi_video_model/v1/ 之后，同一集一次就取回完整模型
     * （约 23 KB，code=0，video_list 内联五档）。
     *
     * 这条路有三个要点，缺一个就又是 0 字节：
     *
     * 1. 参数全在 query 上，body 是空的：video_id / video_id_type / device_level /
     *    need_all_video_definition / need_mp4_align / use_os_player / video_platform /
     *    source / from_video_id。少一个，服务端回 100103 PARAM_INVALID。
     * 2. 身份**可以跨集复用**（2026-11-15 更正）：同一个注册身份连续取 60 集全部成功。
     *    早先「身份是一次性的」是在旧 POST 那条路上测的，对这条 GET 不成立 ——
     *    而每集换一次身份会把站方的发号配额打爆（第 30 集起注册被拒，10 分钟退避，
     *    表现就是「放不了下一集」），所以这里改成复用同一个身份。
     * 3. 签名照旧六个头，签名把 query 和 body 一起算；这里没有 body，body 的 md5 记作
     *    16 个零字节（与站方 App 一致）。
     *
     * 这条路本来就是 App 自己用的那条（官方 APK 里 GetVideoModelRequest 的参数名就是
     * snake_case），所以它比网页版那条 POST 稳。
     */
    /**
     * 一集播放地址，走站方现行的 v5 取址门。
     *
     * 2026-11-16 实测：老的 GET /reading/bookapi/video_tab/... 与 POST
     * /novel/player/multi_video_model/v1/ 都回 HTTP 200 + 0 字节（软拦截），
     * 现在还在答的是 POST /novel/player/multi_video_model/player/v1 ——
     * body 是 gzip 过的 JSON，头里只带 x-khronos / x-helios / x-medusa 三个 v5 签名头。
     */
    private fun v5Stream(id: String, maxQuality: Int, identity: PlaybackIdentity, excludeUrls: Set<String>): StreamInfo {
        cachedAddress(id,maxQuality,excludeUrls)?.let { return it }
        val model=v5VideoModel(id,identity) ?: throw EmptySignedAnswerException()
        val renditions=episodeRenditions(model)
        rememberAddress(id,renditions)
        return selectStream(renditions,maxQuality,excludeUrls)
    }
    /**
     * v5 门问一集的播放模型：空答就换一个身份再问。
     *
     * 2026-11-20 实测：v5 门刚接进来的时候，**一次空答就直接判失败**。站方偶尔回的一次空体
     * （HTTP 200 + 0 字节）于是把这一集判死，降级链一路退到公开页，用户只看到 10 秒试看片段。
     * 现在跟 tab 门一样：同一个身份最多问两次（间隔 [PLAYBACK_TAB_RETRY_GAP_MS]），
     * 整轮都空答就丢掉这个身份换一个新注册的，最多换 [PLAYBACK_TAB_MAX_IDENTITIES] 个身份。
     * 注册被拒仍然直接上抛（长退避），不被后面的空答盖成「空内容」。
     */
    private fun v5VideoModel(id: String, current: PlaybackIdentity): JSONObject? {
        var failure: Exception?=null
        var empty=false
        for(attempt in 0 until PLAYBACK_TAB_ATTEMPTS_PER_IDENTITY) {
            if(attempt>0) {
                try { Thread.sleep(PLAYBACK_TAB_RETRY_GAP_MS) }
                catch(_: InterruptedException) { Thread.currentThread().interrupt(); throw CancelledException() }
            }
            val model=try { addressLookup { client -> V5Playback.model(client,current,id,clock()) } }
            catch(e: CancelledException) { throw e }
            catch(e: Exception) {
                if(fallbackCannotHelp(e)) throw e
                failure=e; continue
            }
            if(model!=null) return model
            empty=true
        }
        if(!empty && failure!=null) throw failure
        throw EmptySignedAnswerException().also { e -> failure?.let { e.addSuppressed(it) } }
    }

    private fun tabStream(id: String, maxQuality: Int, identity: PlaybackIdentity, excludeUrls: Set<String>): StreamInfo {
        cachedAddress(id,maxQuality,excludeUrls)?.let { return it }
        val model=tabVideoModel(id,identity) ?: throw EmptySignedAnswerException()
        val renditions=episodeRenditions(model)
        rememberAddress(id,renditions)
        return selectStream(renditions,maxQuality,excludeUrls)
    }
    /**
     * 播放模型：拿一个身份问这一集；这个身份整轮都空答，就换一个新身份再问。
     *
     * **2026-11-15 实测（这一段整段改写了）**：
     *
     *  - **站方发的号有一半是坏的**。注册响应里看不出好坏（好号坏号的 device_id /
     *    install_id / device_token 长得一模一样），只有拿号去取址才知道。
     *  - 坏号是**号级**的：6 个新号各拿同一集连问 3 次，结果是
     *    OKOKOK / 空空空 / OKOKOK / 空空空 / OKOKOK / 空空空 —— 每个号内部三次
     *    结果完全一致，号与号之间好坏交替。
     *  - 坏号**不会自己变好**：坏号隔 30 秒再问还是全空，好号隔 30 秒再问还是全通。
     *  - 好号可以长期跨集复用：同一个身份连取 60 集全部成功。
     *
     * 所以「放不了下一集」的真正机制是「每集换一个身份」：每集都有大约一半的
     * 概率踩到坏号，那一集就永远取不到地址 —— 正是用户说的「**有时候**」。
     *
     * 于是这里：身份跨集复用（好号要一直用，别浪费站方的发号配额）；
     * 只有这个身份整轮都空答才换号，最多换 [PLAYBACK_TAB_MAX_IDENTITIES] 个身份。
     *
     * 注册被拒时 [RegistrationUnavailableException] 直接往外抛，不该被当成空答。
     */
    private fun tabVideoModel(id: String, current: PlaybackIdentity): JSONObject? {
        // 一个身份只问一轮：这一轮已经把两个域 × 三种形态都试过了
        // （站方发的号约一半是坏的，而且坏号永久坏 —— 同一个号再问一遍也是空答）。
        val model=tabVideoModelOnce(id,current)
        if(model!=null) return model
        throw EmptySignedAnswerException()
    }

    /**
     * 一次 GET 请求的播放模型；空答、结构不对、业务码非 0 都算没有。
     */
    private fun tabVideoModelOnce(id: String, identity: PlaybackIdentity): JSONObject? {
        // 2026-11-20：站方把这一族门整体软拦截了（HTTP 200 + 0 字节，server: volc-dcdn），
        // 而且与请求形态无关 —— v5 门、tab 门、单集门，四种 query、两种签名、带不带会话
        // cookie，九种形态实测都是同一个空答（上游 N3urda/hongguoTV 当天也一样，
        // 见它的 issue #81 / #82 / #83）。所以这里不再赌某一种形态能活：
        // **两种形态都发** —— 上游 0.16.10 的现行形态先发，我们自己 551 Argus 那一套后发
        //（后者是 11-20 03:37 还在答的那一形态）。
        var legacyTs=0L
        var legacyQuery: String?=null
        // 三套形态挨个试：① v5 签名（现行，2026-11-23 实测答得出来）
        // ② 上游 0.16.10 的 v4 signPlayback 形态 ③ 我们自己那套 551 Argus 形态。
        // 外层按形态、内层按 host：优先用现行 v5 形态扫完所有 host（省掉对首个空答域白打旧形态），
        // 后两套留着当兜底 —— 站方哪天换回去还能接住。
        val shapes=listOf<(String)->String>(
            { host -> addressLookup { client -> V5Playback.tabModel(client,identity,id,clock(),host) } },
            { host -> tabVideoModelText(host,id,identity) },
            { host ->
                val q=legacyQuery ?: run {
                    val now=clock(); legacyTs=now/1000
                    tabQuery(id,identity,legacyTs,now).also { legacyQuery=it }
                }
                tabVideoModelLegacyText(host,q,legacyTs)
            },
        )
        var failure: Exception?=null
        var answered=false
        // 分集门问哪几个 host 由协议档案说了算（站方换域时不用发版）。
        val hosts=PlaybackProfiles.active.v5.tabGate.hosts
        for(shape in shapes) {
            for(host in hosts) {
                val text=try { shape(host) }
                catch(e: CancelledException) { throw e }
                catch(e: Exception) {
                    if(fallbackCannotHelp(e)) throw e
                    if(failure==null) failure=e; continue
                }
                answered=true
                if(text.isBlank()) continue
                val model=parseTabModel(text,id) ?: continue
                return model
            }
        }
        if(!answered && failure!=null) throw failure
        return null
    }
    /**
     * 从一次回答里取出这一集的播放模型。
     *
     * 模型挂在 video_model_data 下面这一集的位置上；老形状直接挂在 data 下面。
     */
    private fun parseTabModel(text: String, id: String): JSONObject? {
        val root=runCatching { JSONObject(text) }.getOrNull() ?: return null
        val code=if(root.has("code")) root.optInt("code",-1) else root.optInt("Code",-1)
        if(code!=0) return null
        val data=root.optJSONObject("data") ?: return null
        val rows=data.optJSONObject("video_model_data") ?: data
        val row=rows.optJSONObject(id)
            ?: rows.keys().asSequence().mapNotNull { rows.optJSONObject(it) }.firstOrNull()
            ?: return null
        val raw=row.opt("video_model") ?: return null
        val model=when(raw) {
            is JSONObject -> raw
            is String -> runCatching { JSONObject(raw) }.getOrNull()
            else -> null
        } ?: return null
        // 没有片源、也没有第二个地址，就是这一集没有可播的东西。
        if((model.optJSONArray("video_list")?.length() ?: 0)==0 && !model.has("fallback_api")) return null
        return model
    }
    /**
     * 上游 0.16.10 现行的那条 GET：完整设备资料 + 真实身份 + version 覆盖，
     * 签名用 [Signer.signPlayback]，UA 用播放模型那一档，注册时下发的会话 cookie 一起带上。
     *
     * 2026-11-20 实测：站方这一族门当时整体软拦截，但形态照上游留着 ——
     * 站方收紧是按「路径 + 指纹」来的，跟上游走最保险。
     */
    private fun tabVideoModelText(host: String, id: String, identity: PlaybackIdentity): String {
        val values=LinkedHashMap<String,String>()
        // 设备资料用站方 App 的全套字段（[VendorConstants.device]），身份与版本覆盖在上面。
        for((k,v) in VendorConstants.device) values[k]=v
        values["device_id"]=identity.deviceId
        values["iid"]=identity.iid
        values["cdid"]=identity.cdid
        values["version_code"]="73932"
        values["manifest_version_code"]="73932"
        values["update_version_code"]="73932"
        values["pv_player"]="73932"
        values["version_name"]="7.3.9.32"
        // App 这条 GET 把参数写在 query 上，body 是空的。
        values["video_id"]=id
        values["video_id_type"]="0"
        values["device_level"]=PLAYBACK_DEVICE_LEVEL.toString()
        values["need_all_video_definition"]="1"
        values["need_mp4_align"]="0"
        values["use_os_player"]="0"
        values["video_platform"]="1024"
        values["source"]="0"
        values["from_video_id"]=""
        val base="https://$host"+PLAYBACK_TAB_PATH
        val signed=signer.signPlayback(base,values,null,clock())
        val request=Request.Builder().url(signed.url)
        request.header("Accept-Language","zh-CN,zh;q=0.9")
        for((k,v) in signed.headers) request.header(k,v)
        // 上游这一门戴的是播放模型那一档 UA（71532 / SM-N9860）。
        request.header("User-Agent",VendorConstants.PLAYER_UA)
        // 注册时下发的会话 cookie 一起带上（上游 0.16.10 就是这么发的）。
        if(identity.cookie.isNotBlank()) request.header("Cookie",identity.cookie)
        request.get()
        return addressLookup { client -> RequestScope.execute(client.newCall(request.build())) { response ->
            if(!response.isSuccessful) throw HttpStatusException(response.code)
            response.body?.string() ?: ""
        } }
    }
    /**
     * 取址这条 GET 的 query，参数顺序照抄站方 App。
     *
     * 顺序不是排版问题：签名把 query 的字节原样算进去，顺序变了就是另一份签名。
     * App 的写法是「设备字段 → 注册身份（device_id / iid / cdid）→ 业务参数 → ts / _rticket」。
     *
     * - 设备字段用 [VIDEO_TAB_DEVICE_PARAMS]（73932 / 7.3.9.32），跟注册 body 对得上；
     * - 身份是站方发的一次性凭证，三个字段都得带上（cdid 就是注册 body 里那个）；
     * - 业务参数全在 query 上，body 是空的；少一个服务端回 100103 PARAM_INVALID；
     * - ts 是秒，_rticket 是毫秒。
     */
    private fun tabQuery(id: String, identity: PlaybackIdentity, ts: Long, ticket: Long): String {
        val values=LinkedHashMap<String,String>(VIDEO_TAB_DEVICE_PARAMS)
        values["device_id"]=identity.deviceId
        values["iid"]=identity.iid
        values["cdid"]=identity.cdid
        values["video_id"]=id
        values["video_id_type"]="0"
        values["device_level"]=PLAYBACK_DEVICE_LEVEL.toString()
        values["need_all_video_definition"]="1"
        values["need_mp4_align"]="0"
        values["use_os_player"]="0"
        values["video_platform"]="1024"
        values["source"]="0"
        values["from_video_id"]=""
        values["ts"]=ts.toString()
        values["_rticket"]=ticket.toString()
        return values.entries.joinToString("&") { (k,v) -> playbackEncode(k)+"="+playbackEncode(v) }
    }
    /**
     * 我们自己那套 551 Argus 形态：2026-11-20 03:37 这一族还在答的就是它。
     *
     * 头只带这条 GET 该带的：无正文，所以没有 Content-Type、没有 gzip、没有 x-ss-stub；
     * 带 x-tt-request-tag，passport-sdk-version 用 tab 这一档的 50561。
     */
    private fun tabVideoModelLegacyText(host: String, query: String, ts: Long): String {
        val signature=PlayerSigner.headers(query,null,ts)
        val request=Request.Builder().url("https://$host"+PLAYBACK_TAB_PATH+"?"+query)
        request.header("User-Agent",PLAYBACK_TAB_UA)
        request.header("Accept","application/json; charset=utf-8,application/x-protobuf")
        request.header("sdk-version","2")
        request.header("x-xs-from-web","0")
        request.header("passport-sdk-version","50561")
        request.header("x-ss-dp","8662")
        for((k,v) in signature) request.header(k,v)
        request.header("x-tt-dt","")
        request.header("x-tt-store-region","cn")
        request.header("x-tt-store-region-src","did")
        request.header("x-tt-request-tag","t=0;n=0")
        request.get()
        return addressLookup { client -> RequestScope.execute(client.newCall(request.build())) { response ->
            if(!response.isSuccessful) throw HttpStatusException(response.code)
            response.body?.string() ?: ""
        } }
    }

    /**
     * The playback endpoint as it answers today.
     *
     * 2026-10-27: the endpoint stopped accepting a signed request - one that carries the
     * signature headers and an identity that was made up on the spot is answered with HTTP 200
     * and a zero-byte body - and it started accepting an unsigned request that carries the
     * identity the platform registered.
     *
     * 2026-11-02: that was not the end of it. The endpoint asks for the signature again, and
     * the request that carries the registered identity but no signature headers is answered
     * the same silent way - HTTP 200, zero bytes. The catalogue kept working, so the only
     * symptom was that every episode played ten seconds of sample and then stopped. The
     * request is signed the way [Signer] signs every other request: the query carries the
     * registered identity and the timestamp, and the six signature headers ride along.
     *
     * The answer holds one entry per episode that was asked for, and the model it carries usually
     * has the renditions inline; only some answers point at a second address instead.
     */
    private fun registeredStream(id: String, maxQuality: Int, window: List<String>, excludeUrls: Set<String> = emptySet()): StreamInfo {
        // An address that was already fetched is an address that costs nothing.
        cachedAddress(id,maxQuality,excludeUrls)?.let { return it }
        // One signed request carries a whole window of episodes, and that is the whole point:
        // the registration - the thing the site limits - is spent once for the window instead
        // of once per episode.
        val ids=windowFor(id,window)
        val batch=batchAddresses(ids)
        batch.forEach { (key,value) -> rememberAddress(key,value) }
        batch[id]?.let { return selectStream(it,maxQuality,excludeUrls) }
        // The answer came back and this episode was not in it: the model it carries holds only
        // renditions the television cannot decode, and the site answers one episode asked on
        // its own with a different model. So it is asked on its own.
        val single=batchAddresses(listOf(id))
        single.forEach { (key,value) -> rememberAddress(key,value) }
        return single[id]?.let { selectStream(it,maxQuality,excludeUrls) }
            ?: throw AddressLookupException(false,IOException("没有取到这一集的播放地址"))
    }
    /**
     * The addresses of several episodes, asked in one signed request.
     *
     * The endpoint takes a list of ids: measured 2026-11-05, fifteen of them come back with the
     * whole model for each, and twenty are refused with 「video_id list len over limit:20」.
     */
    private fun batchAddresses(ids: List<String>): Map<String, List<ResolvedRendition>> {
        val list=ids.joinToString(",") { "\"$it\"" }
        val body="""{"biz_param":{"detail_page_version":0,"device_level":$PLAYBACK_DEVICE_LEVEL,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"mixed_video_id_map":{"1004":[$list]}}""".toByteArray()
        val answer=JSONObject(signedPlaybackWithIdentity(body))
        val code=if(answer.has("code")) answer.optInt("code",-1) else answer.optInt("Code",-1)
        if(code!=0) throw IOException("播放接口暂不可用")
        val data=answer.optJSONObject("data") ?: throw IOException("播放信息为空")
        val out=LinkedHashMap<String,List<ResolvedRendition>>()
        for(id in ids) {
            // The model hangs under the episode that was asked for; the older shape put it
            // straight under `data`.
            val raw=data.optJSONObject(id)?.opt("video_model") ?: data.opt("video_model")
            val model=when(raw) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            }
            // One episode that cannot be decoded does not sink the other fourteen.
            if(model==null) continue
            val renditions=runCatching { episodeRenditions(model) }.getOrNull() ?: continue
            out[id]=renditions
        }
        return out
    }
    /**
     * All television-playable renditions of one episode, out of the model the answer carries.
     *
     * A model whose renditions are all ByteVC2 holds nothing the television can decode - the
     * site hands those out when a whole window is asked for at once, while the same episode
     * asked on its own comes back with ByteVC1. The second address the model points at is the
     * way out, so it is asked for whenever the model itself has nothing to play.
     */
    private fun episodeRenditions(model: JSONObject): List<ResolvedRendition> {
        if(playableRenditions(model).isNotEmpty()) return parseRenditions(model)
        val fallback=fallbackApi(model)
        if(!fallback.startsWith("https://")) throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val info=fallbackInfo(fallback)
        if(playableRenditions(info).isNotEmpty()) return parseRenditions(info)
        // 全档都是 ByteVC2：这一集的内联模型和它的备用地址都只给了电视解不了的编码。
        // 官方播放器这时会带着 codec_type 再要一次备用地址。2026-11-10 实测（漫剧
        // 《重生后我给emo修士当狗》第一集 7703473857562151961）：codec_type=3 才给 ByteVC1
        // （HEVC，电视能放），codec_type=0/1/2/4/5 以及不带这个参数都只给 ByteVC2。
        val compatible=fallbackInfo(fallbackWithCodec(fallback,"3"))
        if(playableRenditions(compatible).isNotEmpty()) return parseRenditions(compatible)
        // 还是只有 ByteVC2：备用地址自己带着站方的「vcube 改良」标记
        // （encode_user_tag=only_roi_vcube_improve_1）与它钉住的转码版本清单（force_fids），
        // 站方照着只给字节家的 ByteVC2，电视解不了。
        //
        // 2026-11-15 实测（短剧《修仙满级回现代，我让全家横着走！》第 40 集
        // 7703417207283272728）：把这两个参数去掉再问同一集，站方改给 ByteVC1，四个档位
        // （360p~1080p）全可播；只去掉其中一个仍然只给 ByteVC2。同一集去掉
        // encode_user_tag 之后 codec_type 换成 0/1/2/3/4/5/bytevc1/hevc 全都还是 ByteVC2，
        // 所以真正起作用的是「去掉这两个参数」，不是 codec_type。
        //
        // 这两个参数不是签名的一部分（备用地址的 auth_policy 只是 {"vs":3,"uid":"0"}），
        // 去掉之后地址照样有效 —— 去掉 encode_user_tag 单独那一档实测长度从 16.7K 降到
        // 10.5K，正是从「五个 ByteVC2 档位」换成「四个 ByteVC1 档位」。
        val plain=fallbackInfo(fallbackWithoutVcubeTags(fallback))
        // 到这里还是不行的话，就是真的没有电视能播的清晰度了（parseRenditions 会抛异常）。
        return parseRenditions(plain)
    }
    /**
     * 去掉备用地址上站方的「只给 ByteVC2」标记。
     *
     * 两个参数一起去掉才有效（实测），单独去掉任何一个都还是 ByteVC2。
     */
    private fun fallbackWithoutVcubeTags(fallback: String): String {
        var out=fallback
        for(name in listOf("encode_user_tag","force_fids")) {
            out=out.replace(Regex("([?&])"+name+"=[^&]*"),"$1").replace("?&","?")
        }
        return out
    }
    /**
     * 备用地址（fallback_api）回来的播放信息。
     */
    private fun fallbackInfo(fallback: String): JSONObject {
        val outer=JSONObject(addressLookup { client -> text(fallback,client=client) })
        return outer.optJSONObject("video_info")?.optJSONObject("data") ?: throw IOException("没有播放资源")
    }
    /**
     * 给备用地址换一个 codec_type。
     *
     * 备用地址自己是带签名的（auth_policy 在 query 里），所以只能改 query，不能重签；
     * 这里只动 codec_type 这一个参数，其余原样保留。
     */
    private fun fallbackWithCodec(fallback: String, codec: String): String {
        val re=Regex("([?&])codec_type=[^&]*")
        if(re.containsMatchIn(fallback)) return fallback.replace(re,"\$1codec_type=" + codec)
        return fallback + (if(fallback.contains('?')) "&" else "?") + "codec_type=" + codec
    }
    /**
     * The episodes one request carries, with the wanted one among them.
     *
     * The window starts at the wanted episode, so the ones after it - the ones the person is
     * about to watch - are in the same answer.
     */
    private fun windowFor(id: String, window: List<String>): List<String> {
        if(window.isEmpty()) return listOf(id)
        val index=window.indexOf(id)
        if(index<0) return listOf(id)
        val last=(window.size-PLAYBACK_BATCH_SIZE).coerceAtLeast(0)
        val from=index.coerceAtMost(last)
        return window.subList(from,minOf(window.size,from+PLAYBACK_BATCH_SIZE)).toList()
    }
    private fun urlExpiresAtMs(url: String): Long? {
        val m=Regex("(?:[?&])(?:x-expires|expires|expire)=(\\d{9,13})(?:&|$)",RegexOption.IGNORE_CASE).find(url) ?: return null
        val raw=m.groupValues[1].toLongOrNull() ?: return null
        return if(raw<10_000_000_000L) raw*1000L else raw
    }
    private fun cachedRenditions(id: String): List<ResolvedRendition>? = synchronized(addressLock) {
        val entry=addressCache[id] ?: return@synchronized null
        val now=clock()
        if(now<entry.at || now>entry.expiresAt) { addressCache.remove(id); return@synchronized null }
        entry.renditions
    }
    /** The address that was already fetched for an episode, if it is still worth having. */
    private fun cachedAddress(id: String, maxQuality: Int, excludeUrls: Set<String> = emptySet()): StreamInfo? =
        cachedRenditions(id)?.let { selectStream(it,maxQuality,excludeUrls) }
    /** Keeps all renditions of an episode so quality switches and downgrades cost zero network calls. */
    private fun rememberAddress(id: String, renditions: List<ResolvedRendition>) = synchronized(addressLock) {
        if(renditions.isEmpty()) return@synchronized
        val now=clock()
        val maxDeadline=now+ADDRESS_CACHE_TTL_MS
        // Only tighten the deadline when a URL carries a plausible wall-clock expiry in the near
        // future; a skewed device clock (seen on real devices) falls back to the 2-hour TTL.
        val urlDeadline=renditions.mapNotNull { urlExpiresAtMs(it.url) }.minOrNull()
            ?.let { it-ADDRESS_EXPIRY_MARGIN_MS }
            ?.takeIf { it in (now+ADDRESS_EXPIRY_MARGIN_MS)..maxDeadline }
        addressCache[id]=CachedAddress(renditions,now,urlDeadline ?: maxDeadline)
    }
    /**
     * The playback answer, asked with the identity this device already has.
     *
     * This is the old POST door. It used to spend an identity as it was handed out: measured
     * 2026-11-05, ten lookups with one identity answered once and were empty nine times, so
     * every lookup took a fresh registration.
     *
     * **2026-11-15 更正**：那个实测的解释是错的。现在测清楚了 —— 站方发的号**有一半是坏的**，
     * 而坏号是永久的（隔 30 秒再问还是全空）；「一个号只有第一次有回答」其实是
     * 「这个号正好抽到了坏的那一半」。好号是可以一直用的（同一个号连取 60 集全部成功）。
     *
     * 所以这里也改成：先用手上这个身份问，空答才丢掉它、换一个再来一次 ——
     * 保留「换号重试」的能力，又不会每次都白扔一个好号。
     */
    private fun signedPlaybackWithIdentity(body: ByteArray): String {
        var refusal: Exception?=null
        for(attempt in 0..1) {
            val identity=try { playbackIdentity() }
            catch(e: Exception) {
                if(isCancellation(e) || isRegistrationUnavailable(e)) throw e
                refusal=e; continue
            }
            val text=try { signedPlaybackAnswer(identity,body) }
            catch(e: Exception) {
                if(isCancellation(e)) throw e
                refusal=e; ""
            }
            if(text.isNotBlank()) return text
            // 空答：这个号多半是坏的（站方发的号约一半坏，且坏号永久坏），换一个新的再试 ——
            // 但丢号要花站方的发号配额，所以走换号冷却（见 [rotatePlaybackIdentity]）。
            rotatePlaybackIdentity(clock(),identity)
        }
        throw refusal ?: EmptySignedAnswerException()
    }
    /**
     * 上一次换号的时间（毫秒）。0 = 还没换过。
     */
    private var playbackIdentityRotatedAt = 0L
    /**
     * 换一个身份再来一轮，但换号有冷却。
     *
     * 返回 true 表示这个身份已经换掉了（或别的线程已经换好新身份，可直接重试），false 表示还在冷却里。
     *
     * 换号要花站方的发号配额：2026-11-20 实测原先一集最多换八个号，一次检测就把配额
     * 打爆，后半程的集数直接「注册被拒」+ 10 分钟退避。所以这里按上游 0.16.10 的量级，
     * 两次换号之间至少隔 [PLAYBACK_IDENTITY_ROTATE_COOLDOWN_MS]。
     */
    private fun rotatePlaybackIdentity(now: Long, expected: PlaybackIdentity? = null): Boolean = synchronized(identityLock) {
        val current=registeredIdentity
        if(expected!=null && current!=null && current!=expected) return@synchronized true
        if(now-playbackIdentityRotatedAt<PLAYBACK_IDENTITY_ROTATE_COOLDOWN_MS) return@synchronized false
        playbackIdentityRotatedAt=now
        dropPlaybackIdentity()
        true
    }
    /**
     * 把当前身份丢掉，下一次取址重新注册一个。
     *
     * 只在「这个身份连着几问都是空答」时用 —— 那说明站方已经不看这个身份了，
     * 留着它只会一直空答下去。
     */
    private fun dropPlaybackIdentity() = synchronized(identityLock) {
        registeredIdentity=null
    }
    /**
     * The playback answer, with the second host as the way out.
     *
     * The main host answers with an empty body for this client, and the same signed request
     * on the second host carries the whole model. Both are signed separately: the signature
     * covers the query and the timestamp, so a request signed for one host is not a request
     * signed for the other.
     */
    private fun signedPlaybackAnswer(identity: PlaybackIdentity, body: ByteArray): String {
        val device=LinkedHashMap<String,String>(PLAYBACK_DEVICE_PARAMS)
        device["device_id"]=identity.deviceId
        device["iid"]=identity.iid
        var refusal: Exception?=null
        for(host in PLAYBACK_HOSTS) {
            val text=try { signedPlaybackText(host,device,body) }
            catch(e: Exception) { refusal=e; "" }
            if(text.isNotBlank()) return text
        }
        throw refusal ?: EmptySignedAnswerException()
    }
    /**
     * One signed playback request.
     *
     * The signature is made here rather than in [Signer.sign] alone because the endpoint wants
     * the registered identity in the query and inside the signature at the same time.
     */
    private fun signedPlaybackText(host: String, device: Map<String,String>, body: ByteArray): String {
        val signed=signer.sign("https://$host/novel/player/multi_video_model/v1/",device,body)
        val request=Request.Builder().url(signed.url)
        for((k,v) in signed.headers) request.header(k,v)
        request.post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
        return addressLookup { client -> RequestScope.execute(client.newCall(request.build())) { response ->
            if(!response.isSuccessful) throw HttpStatusException(response.code)
            response.body?.string() ?: ""
        } }
    }
    /**
     * The renditions a model carries, in either of the two shapes they arrive in.
     *
     * The array shape says what each rendition is inside the entry; the object shape keys the
     * entries by the definition, and then the key is the only place the size is written down.
     */
    private fun renditions(info: JSONObject): List<Pair<String,JSONObject>> {
        val out=mutableListOf<Pair<String,JSONObject>>()
        info.optJSONArray("video_list")?.let { array -> for(i in 0 until array.length()) array.optJSONObject(i)?.let { out.add("" to it) } }
        info.optJSONObject("video_list")?.let { map -> for(key in map.keys()) map.optJSONObject(key)?.let { out.add(key to it) } }
        return out
    }
    /**
     * The renditions a television can actually decode.
     *
     * ByteVC2 renditions declare themselves as `bvc2` and ship no avcC/hvcC record at all, so
     * Android's extractor finds an audio track and no video track. Only ByteVC1 (HEVC) plays.
     */
    private fun playableRenditions(info: JSONObject): List<Pair<String,JSONObject>> = renditions(info).filter { (_,item) ->
        val meta=item.optJSONObject("video_meta")
        val codec=item.str("codec_type").ifEmpty { meta?.str("codec_type").orEmpty() }.lowercase()
        if(codec in setOf("bytevc2","bvc2")) return@filter false
        item.str("main_url").ifEmpty { item.str("backup_url") }.isNotEmpty()
    }
    /** The second address a model points at, in the shape it arrives in. */
    private fun fallbackApi(model: JSONObject): String {
        val raw=model.opt("fallback_api")
        return when(raw) {
            is JSONObject -> raw.str("fallback_api")
            is JSONArray -> raw.optString(0)
            is String -> runCatching { JSONObject(raw).str("fallback_api") }.getOrDefault(raw)
            else -> ""
        }
    }
    /**
     * The playable rendition out of a video model.
     *
     * The model describes each rendition twice over: the codec and the size sit in `video_meta`
     * while the address sits at the top of the entry, and the content key sits in `encrypt_info`.
     * A model that arrives from the older endpoint has all of it at the top level instead, so
     * every field is read from both places.
     */
    private fun renditionHeight(key: String, item: JSONObject, meta: JSONObject? = item.optJSONObject("video_meta")): Int {
        val definition=item.str("definition").ifEmpty { meta?.str("definition").orEmpty() }
        val labelHeight=qualityNumber(definition.ifEmpty {
            item.str("quality_desc").ifEmpty { item.str("height").ifEmpty {
                item.str("vheight").ifEmpty { meta?.str("vheight").orEmpty() }.ifEmpty { item.str("quality").ifEmpty { key } } } } })
        // 虚标高清片源（#206）：部分资源 definition 标称 1080p，但实际编码短边只有 540/720。
        // 当接口返回了明确编码宽高时，以编码短边封顶，避免虚标高清压过真高清或误导降清判断。
        val codedWidth=item.optInt("vwidth").takeIf { it>0 }
            ?: meta?.optInt("vwidth")?.takeIf { it>0 }
            ?: item.optInt("width").takeIf { it>0 }
            ?: meta?.optInt("width")?.takeIf { it>0 }
        val codedHeight=item.optInt("vheight").takeIf { it>0 }
            ?: meta?.optInt("vheight")?.takeIf { it>0 }
            ?: item.optInt("height").takeIf { it>0 }
            ?: meta?.optInt("height")?.takeIf { it>0 }
        val shortEdge=if(codedWidth!=null && codedHeight!=null) minOf(codedWidth,codedHeight) else null
        return when {
            shortEdge!=null && labelHeight>0 -> minOf(labelHeight,shortEdge)
            shortEdge!=null -> shortEdge
            else -> labelHeight
        }
    }
    private fun decodeStreamUrl(raw: String, seedBytes: ByteArray?): String {
        if(raw.isEmpty()) return ""
        var url=cleanUrl(raw)
        if(seedBytes!=null) url=MediaCrypto.decryptUrl(url,seedBytes)
        return if(url.startsWith("https://") || url.startsWith("http://")) url else ""
    }
    private fun parseRenditions(info: JSONObject): List<ResolvedRendition> {
        val seed=info.str("key_seed")
        val seedBytes=seed.takeIf { it.isNotEmpty() }?.let { decode64(it) }
        val playable=playableRenditions(info)
        if(playable.isEmpty()) throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val rows=mutableListOf<ResolvedRendition>()
        var sawBadUrl=false
        for((key,item) in playable) {
            val meta=item.optJSONObject("video_meta")
            val rawMain=item.str("main_url")
            val rawBackup=item.str("backup_url")
            val primaryRaw=rawMain.ifEmpty { rawBackup }
            if(primaryRaw.isEmpty()) continue
            val primary=runCatching { decodeStreamUrl(primaryRaw,seedBytes) }.getOrDefault("")
            if(primary.isEmpty()) { sawBadUrl=true; continue }
            val secondary=if(rawMain.isNotEmpty() && rawBackup.isNotEmpty()) {
                runCatching { decodeStreamUrl(rawBackup,seedBytes) }.getOrDefault("").takeIf { it.isNotEmpty() && it!=primary } ?: ""
            } else ""
            val height=renditionHeight(key,item,meta)
            val definition=item.str("definition").ifEmpty { meta?.str("definition").orEmpty() }
            val labelHeight=qualityNumber(definition.ifEmpty {
                item.str("quality_desc").ifEmpty { item.str("height").ifEmpty {
                    item.str("vheight").ifEmpty { meta?.str("vheight").orEmpty() }.ifEmpty { item.str("quality").ifEmpty { key } } } } })
            val exactLabel=labelHeight==0 || height>=labelHeight
            val codec=item.str("codec_type").ifEmpty { meta?.str("codec_type").orEmpty() }.lowercase()
            val spade=item.str("spade_a").ifEmpty { item.optJSONObject("encrypt_info")?.str("spade_a").orEmpty() }
            val contentKey=spade.takeIf { it.isNotEmpty() }?.let { runCatching { MediaCrypto.deriveKey(it) }.getOrNull() }
            rows+=ResolvedRendition(primary,secondary,contentKey,height,exactLabel,codec)
        }
        if(rows.isEmpty()) throw IOException(if(sawBadUrl) "播放地址无效" else "没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        // Deterministic ordering: highest true short-edge first; on ties, non-inflated labels first.
        return rows.sortedWith(compareByDescending<ResolvedRendition> { it.height }.thenByDescending { it.exactLabel })
    }
    private fun selectStream(renditions: List<ResolvedRendition>, maxQuality: Int, excludeUrls: Set<String> = emptySet()): StreamInfo {
        val pool=if(excludeUrls.isNotEmpty()) renditions.filter { it.url !in excludeUrls }.ifEmpty { renditions } else renditions
        // When downgrading after a decoder failure, prefer AVC/H.264 over HEVC on equal height.
        val ordered=if(excludeUrls.isNotEmpty()) {
            pool.sortedWith(compareByDescending<ResolvedRendition> { it.height }
                .thenByDescending { it.codec in setOf("h264","avc","avc1") }
                .thenByDescending { it.exactLabel })
        } else pool
        val selected=ordered.firstOrNull { it.height<=maxQuality } ?: ordered.lastOrNull()
            ?: throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val quality=if(selected.height>0) "${selected.height}P"+(if(selected.height>maxQuality) "（兼容资源）" else "") else "自动"
        return StreamInfo(selected.url,selected.key,quality,selected.backupUrl)
    }
    /** One resolved rendition of a model: primary/backup URL, content key, true short-edge height and codec. */
    private class ResolvedRendition(val url: String, val backupUrl: String, val key: ByteArray?, val height: Int, val exactLabel: Boolean, val codec: String)
    /** All cached renditions of one episode, plus fetch and expiry timestamps. */
    private class CachedAddress(val renditions: List<ResolvedRendition>, val at: Long, val expiresAt: Long)
    private fun signedStream(id: String, maxQuality: Int): StreamInfo {
        val payload="""{"biz_param":{"detail_page_version":0,"device_level":$PLAYBACK_DEVICE_LEVEL,"disable_digg_stat":false,"need_all_video_definition":true,"need_mp4_align":false,"use_os_player":false,"use_server_dns":false,"video_platform":1024},"video_id":"$id"}""".toByteArray()
        // A fresh identity per signed attempt: the previously hardcoded pair is shared by every
        // client built from the drpys sources and is now silently blocked (HTTP 200, empty body),
        // and replaying one generated pair turns later answers back into empty bodies as well -
        // which is why [VendorConstants.newDevice] is called per attempt and not per episode.
        //
        // The attempts run at the same time rather than one after the other. The endpoint
        // refuses an attempt with an empty body about seven times in eight, and that rate does
        // not move with the request rate, the identity, the connection or the server address -
        // so asking again is the only thing that helps, and asking a dozen times at once costs
        // one round trip where asking six times in series cost six. See [SignedRetryPolicy].
        //
        // The loop is bounded twice: by the number of waves and by a wall-clock budget. The
        // budget matters because each attempt carries the address lookup's own ten-second call
        // timeout, so waves against a server that hangs would cost a minute of silence - far
        // longer than the person watching the screen is willing to wait for an episode.
        val started=System.currentTimeMillis()
        var refusal: Exception?=null
        for(wave in 0 until SignedRetryPolicy.WAVES) {
            if(!SignedRetryPolicy.waveAllowed(wave,System.currentTimeMillis()-started)) break
            val answers=signedWave(payload)
            val usable=answers.filter { it.body.isNotBlank() }
            if(usable.isEmpty()) {
                // Nothing came back with a body. Whether the fallback is worth making depends on
                // which of the two that is: the endpoint answering with an empty body is a
                // refusal (ask the public page), while every attempt dying of the network is a
                // dead network (the public page is the same dead network).
                refusal=if(answers.any { it.failure==null }) EmptySignedAnswerException()
                    else answers.firstNotNullOfOrNull { it.failure } ?: EmptySignedAnswerException()
                continue
            }
            for(answer in usable) {
                // An empty body is a refusal of that attempt, not a verdict on the episode - see
                // [EmptySignedAnswerException]. A body that is not JSON is the same refusal
                // wearing a different hat, and the next answer in the wave may be a good one.
                try { return parseSignedStream(answer.body,maxQuality) }
                catch(e: JSONException) { refusal=e }
            }
        }
        throw refusal ?: EmptySignedAnswerException()
    }
    /**
     * One answer from the signed endpoint.
     *
     * A body that came back is kept even when it cannot be parsed: the next answer in the wave
     * may be a good one. A failure is kept as well, so that a wave that died of the network
     * says so instead of looking like a refusal.
     */
    private class SignedAnswer(val body: String, val failure: Exception?)
    /**
     * Asks the signed endpoint once per identity, all at the same time.
     *
     * The scope that owns the lookup travels with the requests: [RequestScope] is a thread
     * local, so a request that ran on another thread without it could no longer be cancelled
     * when the person walks away from the episode.
     */
    private fun signedWave(payload: ByteArray): List<SignedAnswer> {
        val owner=RequestScope.owner()
        val ask={
            val signed=signer.sign(VIDEO_MODEL_API,VendorConstants.newDevice(),payload)
            val body=text(signed.url,signed,addressHttp)
            SignedAnswer(body,null)
        }
        val pool=http.dispatcher.executorService
        val tasks=mutableListOf<java.util.concurrent.Future<SignedAnswer>>()
        for(index in 0 until SignedRetryPolicy.WAVE_SIZE) {
            val task=try {
                pool.submit(java.util.concurrent.Callable {
                    try { if(owner==null) ask() else owner.run { ask() } }
                    catch(e: Exception) { SignedAnswer("",e) }
                })
            } catch(rejected: java.util.concurrent.RejectedExecutionException) {
                // The transport is shutting down. One serial attempt is better than none.
                return listOf(try { ask() } catch(e: Exception) { SignedAnswer("",e) })
            }
            tasks+=task
        }
        return tasks.map { task ->
            try { task.get() }
            catch(e: Exception) { SignedAnswer("",e) }
        }
    }
    /**
     * Reads the playable rendition out of a signed answer.
     *
     * Split out of [signedStream] so that the retry loop only has to decide whether the answer
     * arrived at all; everything that decides *what* to play stays in one place.
     */
    private fun parseSignedStream(body: String, maxQuality: Int): StreamInfo {
        val data=JSONObject(body)
        val code=if(data.has("code")) data.optInt("code",-1) else data.optInt("Code",-1)
        if(code!=0) throw IOException("播放接口暂不可用")
        val map=data.optJSONObject("data") ?: throw IOException("播放信息为空")
        // video_model arrives as a JSON-encoded string, not a nested object.
        val model=map.optJSONObject("video_model") ?: runCatching { JSONObject(map.str("video_model")) }.getOrNull() ?: throw IOException("播放信息为空")
        val raw=model.opt("fallback_api")
        val fallback=when(raw) { is JSONObject -> raw.str("fallback_api"); is JSONArray -> raw.optString(0); else -> runCatching { JSONObject(raw.toString()).str("fallback_api") }.getOrDefault(raw.toString()) }
        if(!fallback.startsWith("https://")) throw IOException("播放地址格式异常")
        val info=JSONObject(text(fallback,client=addressHttp)).optJSONObject("video_info")?.optJSONObject("data") ?: throw IOException("没有播放资源")
        val videoList=info.optJSONObject("video_list") ?: throw IOException("没有可用清晰度")
        // ByteVC2 renditions declare themselves as `bvc2` and ship no avcC/hvcC record at all, so
        // Android's extractor finds an audio track and no video track. Only ByteVC1 (HEVC) plays.
        val rows=videoList.keys().asSequence().mapNotNull { k -> videoList.optJSONObject(k)?.let { k to it } }.filter {
            it.second.str("main_url").isNotEmpty() && it.second.str("codec_type").lowercase() !in setOf("bytevc2","bvc2")
        }.map { (k,o) -> Triple(renditionHeight(k,o),k,o) }.sortedByDescending { it.first }.toList()
        val selected=rows.firstOrNull { it.first<=maxQuality } ?: rows.lastOrNull() ?: throw IOException("没有电视可播放的清晰度，请稍后再试或选择其他剧集")
        val item=selected.third; var url=cleanUrl(item.str("main_url")); val seed=info.str("key_seed")
        if(seed.isNotEmpty()) url=MediaCrypto.decryptUrl(url,decode64(seed))
        if(!url.startsWith("https://") && !url.startsWith("http://")) throw IOException("播放地址无效")
        val key=item.str("spade_a").takeIf { it.isNotEmpty() }?.let(MediaCrypto::deriveKey)
        val quality=if(selected.first>0) "${selected.first}P"+(if(selected.first>maxQuality) "（兼容资源）" else "") else "自动"
        return StreamInfo(url,key,quality)
    }
    private fun webStream(seriesId: String, id: String, maxQuality: Int): StreamInfo {
        val html=try { addressLookup { client -> siteHtml("$site/player/$seriesId/$id",client=client) } }
        catch(e: HttpStatusException) { if(e.code==404) throw PublicPageHasNoEpisodeException(); throw e }
        val raw=Regex("\"contentUrl\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("\"main_url\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: throw IOException("播放地址暂不可用")
        // A Range parameter baked into the page would truncate playback to that slice.
        val url=cleanUrl(raw).replace(Regex("([?&])Range=[^&]*",RegexOption.IGNORE_CASE),"${'$'}1").trimEnd('?','&')
        if(!url.startsWith("https://") && !url.startsWith("http://")) throw IOException("播放地址格式异常")
        val height=Regex("(\\d{3,4})p").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val quality=if(height>0) "${height}P"+(if(height>maxQuality) "（兼容资源）" else "") else "自动"
        return StreamInfo(url,null,quality)
    }
    companion object {
        /** The only signed player endpoint that still answers; see [stream]. */
        const val VIDEO_MODEL_API = "https://api5-normal-sinfonlineb.fqnovel.com/novel/player/video_model/v1/"
        /**
         * The player endpoint as it answers today.
         *
         * It is the same endpoint the signed path used, and the same host, but the request is
         * not the same: this one carries a registered identity and no signature at all.
         */
        const val PLAYBACK_API = "https://api5-normal-sinfonlineb.fqnovel.com/novel/player/multi_video_model/v1/"
        /**
         * The hosts the playback endpoint is asked, in order.
         *
         * The first one answers with an empty body for this client; the second one carries the
         * same answer. Both are asked on every episode, because the first one is the one that
         * works when the endpoint stops singling this client out.
         */
        val PLAYBACK_HOSTS = listOf("api5-normal-sinfonlineb.fqnovel.com","api5-normal-hl.fqnovel.com")
        /**
         * 官方 App 现在用的取址路径（GET，参数全在 query 上）。
         *
         * 2026-11-10 实测：POST /novel/player/multi_video_model/v1/ 这一族已被站方关掉
         * （带签名的请求一律 HTTP 200 + 0 字节），换成这条 GET 就一次取回完整模型。
         */
        const val PLAYBACK_TAB_PATH = "/reading/bookapi/video_tab/multi_video_model/v1/"
        /**
         * 一集最多用几个身份。
         *
         * **2026-11-20 改（这一段整段改写了）**：原先是「一集最多换八个身份」。
         * 换号是要花站方发号配额的，而配额很紧 —— 一次检测 16 集，一集最多换八个号，
         * 最多能烧掉 128 次注册；实测第 30 集起注册就被拒（RegistrationUnavailableException
         * + 10 分钟退避），表现从「有几集放不了」变成「十分钟都放不了」。
         *
         * 现在一集最多两个身份（原来的 + 换的一个），而且换号有冷却
         * （[PLAYBACK_IDENTITY_ROTATE_COOLDOWN_MS]）—— 站方发号大约一半好，
         * 正常情况下第一个号就是好的（平均只注册一次），坏号才值得换一个。
         */
        const val PLAYBACK_IDENTITY_ROUNDS = 2
        /**
         * 两次换号之间至少隔多久。
         *
         * 换号 = 一次注册 = 一次配额。上游 0.16.10 用的是同一个量级（换号之后至少冷却
         * 三十秒），这里照它来：站方收紧的时候我们可能连着几集都放不了，这时候
         * 「慢慢换」比「快点换」更划算 —— 快只会把配额提前用光，然后连一个号都没有。
         */
        const val PLAYBACK_IDENTITY_ROTATE_COOLDOWN_MS = 30_000L
        const val PLAYBACK_TAB_MAX_IDENTITIES = 8
        /**
         * 一个身份最多问几次。
         *
         * 坏号是永久坏的（实测），所以同一个号问第三次没有意义 —— 只会白白耗掉
         * 换号的机会和时间。但只问一次又太急：万一这一次只是被拦了一下，
         * 换号反而把好号丢掉。所以问两次。
         */
        const val PLAYBACK_TAB_ATTEMPTS_PER_IDENTITY = 2
        /**
         * 同一个身份的两次询问之间、以及换号之后，等多久再问。
         *
         * 坏号答得极快（HTTP 200 立刻返回 0 字节），所以这个等待几乎只发生在
         * 「这个号确实是坏的」这条路上。它换来的是：换号不会连着撞，站方也不太会
         * 把连着换号的客户端当成异常流量。
         */
        const val PLAYBACK_TAB_RETRY_GAP_MS = 500L
        /**
         * 一个注册身份最多用多久。
         *
         * 身份是跨集复用的（2026-11-15 实测：同一个身份连取 60 集全部成功），
         * 站方给同一台设备发号是有配额的，所以**不能**换得太勤 —— 每集换一个身份
         * 连打 60 集时，第 30 集起注册就被拒，10 分钟退避，表现正是「放不了下一集」。
         *
         * 但也不该用一个身份用到天荒地老：站方可能慢慢地不看它了。
         * 两小时换一次，一小时也就多花一次注册额度，摊得开。
         */
        const val PLAYBACK_IDENTITY_MAX_AGE_MS = 2*60*60*1000L
        /**
         * The user agent the playback request wears.
         *
         * It is not the one the signed requests use: the endpoint tells the two apart, so a
         * playback request that arrives in the signed request's clothes is refused with an empty
         * body.
         */
        const val PLAYBACK_UA = "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)"
        /**
         * How long a failed device registration is not retried.
         *
         * The failure is not remembered as a failure - only the attempt is not repeated - so
         * that a person turning the set on does not pay for a registration attempt on every
         * episode, while a single minute later the registration is tried again.
         *
         * The window used to be a minute. That was long enough for every attempt inside it to
         * be answered with the public page's ten-second sample: the box played ten seconds of
         * 360p, said "failed", and did it again - which is what "播放总是重试" looked like from
         * the sofa. Five seconds is long enough to keep a dead network from being asked on
         * every episode and short enough that the next attempt is a real one.
         */
        const val PLAYBACK_REGISTRATION_RETRY_MS = 5_000L
        /**
         * How long the site is left alone after it refused to hand out a device.
         *
         * The refusal is not a network hiccup and it does not go away by asking again: the
         * requests pile up on the same limit, and the window gets longer rather than shorter.
         * Measured 2026-11-05: eight registrations in a row all came back with `device_id` and
         * `install_id` zero, and a registration a while later was answered at once.
         */
        const val PLAYBACK_REGISTRATION_REFUSED_BACKOFF_MS = 10*60_000L
        /** What the refusal says, in words the person in front of the set can act on. */
        const val REGISTRATION_REFUSED_REASON = "站方暂时没有给这台设备发号，稍后会自动重试"
        /**
         * How many episodes one signed request may carry.
         *
         * Measured 2026-11-05: fifteen come back with the whole model for each of them, and
         * twenty are refused with 「video_id list len over limit:20」. Fifteen is the size that
         * fits, and it is what turns one registration per episode into one registration per
         * fifteen episodes.
         */
        const val PLAYBACK_BATCH_SIZE = 15
        /**
         * The device level the playback request declares.
         *
         * This is the knob that decides which codec the site hands over. Measured 2026-11-05 on
         * 《悍妇边军》第一季, fifteen episodes asked for at once:
         *
         *  - level 3 (what this client used to declare): six episodes came back with ByteVC1,
         *    nine with ByteVC2. The bytes behind the ByteVC2 addresses really are `bvc2` - the
         *    container says so - and no television can decode that.
         *  - level 0 and level 1: all fifteen came back with ByteVC1, and the bytes behind those
         *    addresses are `hvc1`, which is HEVC - the format a television does decode.
         *
         * So the nine episodes that could not be played were not a broken window: the request
         * was asking for the codec the site reserves for devices that can decode ByteVC2.
         * Level 1 is declared because it answers the same as level 0 - ByteVC1 - and 1 is the
         * level measured together with level 0 on the same episode.
         */
        const val PLAYBACK_DEVICE_LEVEL = 1
        /** How long an address stays usable. */
        const val ADDRESS_CACHE_TTL_MS = 2*60*60*1000L
        /** Safety margin subtracted from a CDN URL's embedded expiry timestamp. */
        const val ADDRESS_EXPIRY_MARGIN_MS = 60_000L
        /** How many addresses are kept at once. */
        const val ADDRESS_CACHE_MAX = 120
        /**
         * How long one device registration may take.
         *
         * It is a request the whole playback path depends on, and it happens once per session,
         * so it can afford to wait longer than an address lookup: the lookup's ten seconds were
         * measured against a stall of 10.04 s whose answer arrived 155 ms late - the request
         * was killed a moment before it would have succeeded, and the box was left without an
         * identity for the whole retry window.
         */
        const val REGISTRATION_CALL_TIMEOUT_S = 20L
        /**
         * The device parameters the playback request carries beside the registered identity.
         *
         * They are written in the order the app writes them, and they are written the way the
         * app writes them: `resolution` is the only value that is not a plain word, and the app
         * percent-encodes its `*` rather than leaving it as it is.
         */
        val PLAYBACK_DEVICE_PARAMS: Map<String, String> = linkedMapOf(
            "ac" to "wifi", "channel" to "update_64", "aid" to "8662", "app_name" to "novelread",
            "version_code" to "71332", "version_name" to "7.1.3.32", "device_platform" to "android",
            "os" to "android", "ssmix" to "a", "device_type" to "25053RT47C", "device_brand" to "Redmi",
            "language" to "zh", "os_api" to "36", "os_version" to "16", "manifest_version_code" to "71332",
            "resolution" to "1280*2772", "dpi" to "520", "update_version_code" to "71332",
            "host_abi" to "arm64-v8a", "dragon_device_type" to "phone", "pv_player" to "71332",
            "compliance_status" to "0", "need_personal_recommend" to "1", "player_so_load" to "1",
            "is_android_pad_screen" to "0"
        )
        /**
         * 取址这条 GET 用的客户端版本（73932 / 7.3.9.32）。
         *
         * 与注册 body 里的版本资料一致：站方 App 自己这条取址路就是这么发的，
         * UA、query 里的版本字段、注册 body 三处必须说同一个版本。
         * 下面那份 [PLAYBACK_DEVICE_PARAMS]（71332 / 7.1.3.32）是老 POST 门用的，两条路不能混用。
         */
        val VIDEO_TAB_DEVICE_PARAMS: Map<String, String> = linkedMapOf(
            "ac" to "wifi", "channel" to "update_64", "aid" to "8662", "app_name" to "novelread",
            "version_code" to "73932", "version_name" to "7.3.9.32", "device_platform" to "android",
            "os" to "android", "ssmix" to "a", "device_type" to "25053RT47C", "device_brand" to "Redmi",
            "language" to "zh", "os_api" to "36", "os_version" to "16", "manifest_version_code" to "73932",
            "resolution" to "1280*2772", "dpi" to "520", "update_version_code" to "73932",
            "host_abi" to "arm64-v8a", "dragon_device_type" to "phone", "pv_player" to "73932",
            "compliance_status" to "0", "need_personal_recommend" to "1", "player_so_load" to "1",
            "is_android_pad_screen" to "0"
        )
        /**
         * 取址这条 GET 戴的 UA：视频 UA，把客户端版本换成 73932。
         */
        const val PLAYBACK_TAB_UA = "com.phoenix.read/73932 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"
        /**
         * Percent-encoding for the playback query.
         *
         * 站方 App 自己的编码规则：`encodeURIComponent` 的语义，再把 `!'()` 显式转成 %XX。
         * 与 `encodeURIComponent` 只差一处：`*` **不转义** ——
         * `resolution=1280*2772` 里的星号原样留在 query 上。
         *
         * 签名是按 query 的字节算的，多编一个字符，服务端算出来的摘要就对不上，
         * 表现是 HTTP 200 + 0 字节，连错误码都没有。所以这里只能照抄，不能「顺手更严」。
         */
        fun playbackEncode(value: String): String {
            val out=StringBuilder()
            for(byte in value.toByteArray(Charsets.UTF_8)) {
                val v=byte.toInt() and 255
                if(v in 65..90 || v in 97..122 || v in 48..57 || v==45 || v==95 || v==46 || v==126 || v==42) out.append(v.toChar())
                else out.append('%').append("%02X".format(v))
            }
            return out.toString()
        }
        /** How long a connection to the site or the CDN may take. */
        const val CONNECT_TIMEOUT_S = 15L
        /** How long a single socket may sit without data. */
        const val READ_TIMEOUT_S = 30L
        /** How long one request may take from start to finish. */
        const val CALL_TIMEOUT_S = 45L
        /**
         * The transport every stream of this app uses.
         *
         * The client that prepares the next episode is the client that plays it afterwards, so
         * this carries the timeouts a whole download needs. The player pulls the video in 512 KiB
         * ranges and each of those is one call that has to finish inside [CALL_TIMEOUT_S]; a
         * timeout short enough for a preparation would be short enough to fail a slow chunk of
         * the episode it prepared.
         *
         * A preparation has its own deadline instead - see [PrefetchPolicy.BUDGET_MS] - which is
         * what keeps a stalled preparation from holding the uplink.
         */
        fun playbackHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_S,TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_S,TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_S,TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(16,5,TimeUnit.MINUTES))
            .pingInterval(30,TimeUnit.SECONDS)
            // The address order decides which path the box takes: IPv4 first, IPv6 still there.
            .dns(PreferIpv4Dns())
            .build()
        /**
         * How long one route of the address lookup may take.
         *
         * The player is a box in the living room, and the person is looking at 「正在获取播放地址…」.
         * The retry counter does not start until this call comes back, so every second spent
         * here is a second before the first retry. A dropped handshake used to sit there for the
         * whole 15-second connect timeout of the video transport - a transport that has to carry
         * 512 KiB chunks of a whole episode, and therefore cannot be tightened. An address lookup
         * is one small JSON, so it gets its own, much shorter leash.
         */
        const val ADDRESS_CONNECT_TIMEOUT_S = 5L
        /**
         * How long one address lookup may take from start to finish.
         *
         * This is the number the person actually waits, so this is the one that has to be small.
         * It bounds the whole lookup - every route, the DNS, the handshake and the response -
         * because it is the call timeout, not the connect timeout, that ends the call.
         */
        const val ADDRESS_CALL_TIMEOUT_S = 10L
        /**
         * The transport one playback attempt's address lookup uses.
         *
         * Derived from the transport it is given, so an injected client and its interceptors
         * still apply - only the deadlines change.
         *
         * OkHttp's own retry stays on. These hosts resolve to several addresses and not all of
         * them answer - measured on the phone: the same name came back as a working address and
         * as a black hole within a minute. One dead address must not kill the lookup, or the
         * episode stops playing for a reason nobody can see. The wait is bounded by
         * [ADDRESS_CALL_TIMEOUT_S] instead, which is the only bound the person watching the
         * screen can feel.
         */
        fun addressHttpClient(base: OkHttpClient = playbackHttpClient()): OkHttpClient = base.newBuilder()
            .connectTimeout(ADDRESS_CONNECT_TIMEOUT_S,TimeUnit.SECONDS)
            .callTimeout(ADDRESS_CALL_TIMEOUT_S,TimeUnit.SECONDS)
            .build()
        /** One screen of search results, matching the 30 rows the list renders. */
        const val SEARCH_PAGE_SIZE = 30
        /**
         * The most characters the site's search endpoint takes.
         *
         * Measured 2026-10-23 against the live endpoint: a longer query comes back
         * `400 {"code":"invalid_query","message":"Provide one non-empty search query of at most
         * 30 characters."}` - a refusal, not a failure, and it does not go away by waiting. So a
         * long word has to be cut before it is sent, and the cut has to be disclosed: the user
         * typed forty characters and the site was asked about thirty of them.
         */
        const val SITE_QUERY_LIMIT = 30
        /**
         * How many local matches a search keeps.
         *
         * The site carries 2400 shows, so this is a ceiling no index can reach; it is here so a
         * future one cannot make a keystroke hand back an unbounded list.
         *
         * It does **not** bound the work: [CatalogueIndex.search] sorts every match before it
         * takes any of them, so a smaller cap cost exactly the same time and did one thing
         * besides — it hid the rest of the library. The page counter and the 「共 N 部」 line
         * were then computed from what was left, so both under-reported and the pages past the
         * cap came up empty for a search that plainly had more.
         */
        const val SEARCH_LOCAL_LIMIT = 5000
        private const val APP_SEARCH_DRAMA_TAB = 29
        private const val APP_SEARCH_MAX_PAGES = 3
        private const val APP_SEARCH_FUZZY_PAGES = 2
        private const val SEASONS_APP_MAX_PAGES = 4
        private const val SITE_SEARCH_MAX_PAGES = 5
        private const val SITE_SEARCH_FUZZY_PAGES = 4
        private const val SEASONS_MAX_PAGES = 8
        private const val SEARCH_CACHE_TTL_MS = 5 * 60_000L
        private const val SUGGESTION_RETRY_DELAY_MS = 200L
        private const val SITE_CHALLENGE_MAX_ATTEMPTS = 4
        private const val SITE_CHALLENGE_RETRY_DELAY_MS = 150L
        internal fun isAcrawlerChallenge(html: String): Boolean =
            !html.contains("_ROUTER_DATA") && (html.contains("byted_acrawler") || (html.contains("__ac_nonce") && html.contains("__ac_signature")))
        fun extractRouter(html: String): JSONObject {
            val marker=html.indexOf("_ROUTER_DATA"); if(marker<0) throw IOException("页面没有内容数据")
            val first=html.indexOf('{',marker); if(first<0) throw IOException("页面数据格式错误")
            var depth=0; var quoted=false; var escaped=false
            for(i in first until html.length) {
                val ch=html[i]
                if(quoted) { if(escaped) escaped=false else if(ch=='\\') escaped=true else if(ch=='"') quoted=false; continue }
                when(ch) { '"' -> quoted=true; '{','[' -> depth++; '}',']' -> { depth--; if(depth==0) return JSONObject(html.substring(first,i+1)) } }
            }
            throw IOException("页面数据不完整")
        }
        fun qualityNumber(value: String): Int = Regex("2160|1440|1080|720|576|540|480|360").find(value)?.value?.toInt() ?: mapOf("1920" to 1080,"1280" to 720,"1024" to 576,"854" to 480,"640" to 360)[value] ?: value.toIntOrNull() ?: 0
    }
}
