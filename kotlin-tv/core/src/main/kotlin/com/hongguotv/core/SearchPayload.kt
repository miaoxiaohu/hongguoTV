// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.text.Normalizer
import java.util.Locale

class SearchUnavailableException(message: String, cause: Throwable? = null): IOException(message, cause)

/** Parse one upstream tab without silently mixing comics and short dramas. */
internal object SearchPayload {
    private val SEASON_MARK_WITH_DI = Regex("[（(【\\[]?\\s*第\\s*([0-9零〇一二三四五六七八九十百两]+)\\s*[季部]\\s*[）)】\\]]?")
    private val SEASON_MARK_BRACKETED = Regex("[（(【\\[]\\s*([0-9零〇一二三四五六七八九十百两]+)\\s*[季部]\\s*[）)】\\]]")
    private val SEASON_MARK_SHORT = Regex("(?<![0-9零〇一二三四五六七八九十百两])([0-9]+|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九]百(?:[零〇][一二三四五六七八九]|[一二三四五六七八九]?十[一二三四五六七八九]?)?)\\s*季(?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
    private val SEASON_MARK_BRACKETED_NUM = Regex("[（(【\\[]\\s*([1-9][0-9]?)\\s*[）)】\\]](?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
    private val SEASON_MARK_TRAILING_NUM = Regex("(?<=[\\p{IsHan}）)】\\]])\\s*([1-9][0-9]?)(?=\\s*(?:$|[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$))")
    private val NON_SEASON_NUM_PREFIX = Regex("(?:重回|回到|重返|梦回|重生|穿越|零下|倒计时|年代|年|岁|号|楼|层|章|集|话|卷|回|分|秒|天|日|月|米|万|亿|折|倍|元|块|斤|度|点|名|强|强榜|第)\\s*$")
    private const val BARE_SEASON_MAX = 50
    private val TRAILING_ALIAS_BRACKET = Regex("^\\s*[（(【\\[][^）)】\\]]+[）)】\\]]\\s*$")
    private val EMPTY_BRACKETS = Regex("[（(【\\[]\\s*[）)】\\]]")
    private val CN_DIGITS = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)

    internal fun findBareNumberSeasonMark(title: String): MatchResult? {
        val match = SEASON_MARK_BRACKETED_NUM.find(title) ?: SEASON_MARK_TRAILING_NUM.find(title) ?: return null
        val n = match.groupValues[1].toIntOrNull() ?: return null
        if (n !in 1..BARE_SEASON_MAX) return null
        val before = title.substring(0, match.range.first).trim()
        if (normalized(before).length < 2) return null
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
        var total = 0
        var digit = -1
        var seen = false
        for (ch in raw) {
            when {
                ch == '百' -> {
                    val head = if (digit >= 0) digit else 1
                    total += head * 100
                    digit = -1; seen = true
                }
                ch == '十' -> {
                    val head = if (digit >= 0) digit else 1
                    total += head * 10
                    digit = -1; seen = true
                }
                ch in CN_DIGITS -> {
                    val d = CN_DIGITS[ch] ?: return null
                    if (d == 0) { seen = true; continue }
                    if (digit >= 0) return null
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
     * 跨剧顺序按每个系列首次出现的位置占位；组内无季号按第 1 季排在显式「第一季」之前，同季号按标题与 id 稳定兜底。
     */
    internal fun orderSeriesBySeason(items: List<Series>): List<Series> {
        if (items.size <= 1) return items
        val groups = LinkedHashMap<String, MutableList<Series>>(items.size)
        for (item in items) {
            val base = normalized(seriesBaseTitle(item.title))
            val key = if (base.isNotEmpty()) base else "\u0000${item.id}"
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

    data class Page(val items: List<Series>, val hasMore: Boolean, val searchId: String,
                    val passback: String, val nextOffset: Int?)

    fun parse(body: String, type: ContentType, keyword: String): Page {
        if (body.isBlank()) throw SearchUnavailableException("搜索服务返回空内容，请稍后重试；这不一定是电视网络故障")
        val data = try { JSONObject(body.removePrefix("\uFEFF")) }
            catch (e: Exception) { throw SearchUnavailableException("搜索服务返回了无法识别的内容，请稍后重试", e) }
        val code = data.optInt("code", data.optInt("Code", -1))
        if (code != 0) throw SearchUnavailableException("搜索服务暂不可用（错误码 $code），请稍后重试")
        val tabs = data.optJSONArray("search_tabs") ?: data.optJSONObject("data")?.optJSONArray("search_tabs")
            ?: throw SearchUnavailableException("搜索数据格式已变化，需要更新内容接口")
        val tab = tabs.objects().firstOrNull { it.optInt("tab_type") == type.searchTab }
            ?: throw SearchUnavailableException("${type.label}搜索暂不可用，请稍后重试")
        val rows = tab.optJSONArray("data")
            ?: throw SearchUnavailableException("搜索列表格式已变化，需要更新内容接口")
        val items = mutableListOf<Series>()
        for (cell in rows.objects()) {
            val cells = mutableListOf(cell)
            val embedded = when (val raw = cell.opt("lynx_data")) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            }
            embedded?.optJSONArray("cell_data")?.objects()?.let { cells.addAll(it) }
            for (row in cells) {
                val videos = when (val raw = row.opt("video_data")) {
                    is JSONArray -> raw.objects()
                    is JSONObject -> listOf(raw)
                    else -> emptyList()
                }
                for (video in videos) {
                    val detail = video.optJSONObject("video_detail")
                    // App v5 搜索卡片携带 video_category_type / ai_usage_type 时，严格按真人剧/漫剧过滤，避免混排。
                    val hasTypeSignal = detail != null || video.has("video_category_type") || video.has("ai_usage_type")
                    if (hasTypeSignal) {
                        val src = detail ?: video
                        val isComic = src.str("video_category_type").equals("ai_video", ignoreCase = true) ||
                            src.optInt("ai_usage_type", 0) > 0
                        if ((type == ContentType.COMIC) != isComic) continue
                    }
                    val id = video.str("series_id").ifEmpty { detail?.str("series_id_str").orEmpty() }
                        .ifEmpty { row.str("book_id").ifEmpty { row.str("search_result_id") } }
                    // A multi-season cell has one row heading but several distinct video titles.
                    val title = cleanTitle(video.str("series_name").ifEmpty { video.str("series_title") }
                        .ifEmpty { video.str("title") }.ifEmpty { detail?.str("series_title").orEmpty() }.ifEmpty {
                            row.optJSONObject("search_high_light")?.optJSONObject("title")?.str("text").orEmpty()
                        }.ifEmpty { row.str("cell_name") })
                    if (!id.matches(Regex("[0-9]{1,30}")) || title.isBlank()) continue
                    val count = video.optInt("episode_cnt").takeIf { it > 0 } ?: detail?.optInt("episode_cnt", 0) ?: 0
                    items += Series(
                        id,
                        title,
                        cleanUrl(video.str("cover").ifEmpty { video.str("cover_url") }
                            .ifEmpty { video.str("series_cover") }.ifEmpty { detail?.str("series_cover").orEmpty() }),
                        video.str("video_desc").ifEmpty { video.str("series_intro") }
                            .ifEmpty { detail?.str("series_intro").orEmpty() },
                        if (count > 0) "全 $count 集" else video.str("rec_text")
                            .ifEmpty { detail?.str("episode_right_text").orEmpty() },
                        video.str("sub_title")
                    )
                }
            }
        }
        val more = when (val raw = tab.opt("has_more")) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> raw == "1" || raw.equals("true", ignoreCase = true)
            else -> false
        }
        return Page(prioritize(items.distinctBy { it.id }, keyword), more,
            tab.str("search_id"), tab.str("passback"), tab.str("next_offset").toIntOrNull()?.takeIf { it >= 0 })
    }

    fun prioritize(items: List<Series>, keyword: String): List<Series> {
        val query = normalized(keyword)
        if (query.isEmpty()) return items
        // The server resolves pinyin/initials; Chinese titles cannot contain the Latin query.
        if (query.any { it in 'a'..'z' } && query.all { it in 'a'..'z' || it.isDigit() }) return items
        // Keep the requested title and its other seasons, not unrelated upstream recommendations.
        val seriesQuery = normalized(seriesBaseTitle(keyword))
            .replace(Regex("第[零〇一二三四五六七八九十百千万两0-9]+[季部集]"), "")
        val ranked = items.filter { item ->
            val title = normalized(item.title)
            title.contains(query) || (seriesQuery.length >= 2 && title.contains(seriesQuery))
        }.sortedBy { item ->
            val title = normalized(item.title)
            when { title == query -> 0; title.startsWith(query) -> 1; title.contains(query) -> 2; else -> 3 }
        }
        // 用户未指定具体季号时，同系列多季剧保序聚集并按季号升序排列；若已指明季号则保留相关度先后。
        return if (seasonNumber(keyword) == null) orderSeriesBySeason(ranked) else ranked
    }

    private fun cleanTitle(value: String): String = Jsoup.parse(value).text().trim()
    private fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
