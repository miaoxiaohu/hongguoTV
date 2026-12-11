package com.hongguotv.core

import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.InterruptedIOException

class SearchPayloadTest {
    private fun video(id: String, title: String) = JSONObject().put("series_id", id).put("title", title)
    private fun body(rows: JSONArray, more: Any = false) = JSONObject().put("code", 0)
        .put("search_tabs", JSONArray().put(JSONObject().put("tab_type", 19).put("data", rows).put("has_more", more)))

    @Test fun everySeasonInOneCellIsReturnedWithItsOwnTitle() {
        val row = JSONObject().put("search_high_light", JSONObject().put("title", JSONObject().put("text", "大佬，你该出手了")))
            .put("video_data", JSONArray().put(video("123", "大佬，你该出手了第四季")).put(video("124", "大佬，你该出手了第五季")))
        val result = SearchPayload.parse(body(JSONArray().put(row)).toString(), ContentType.COMIC, "大佬，你该出手了第五季")
        assertEquals(listOf("124", "123"), result.items.map { it.id })
        assertEquals("大佬，你该出手了第五季", result.items.first().title)
    }

    @Test fun objectVideoAndObjectLynxPayloadAreSupported() {
        val row = JSONObject().put("video_data", video("123", "测试漫剧"))
        val wrapper = JSONObject().put("lynx_data", JSONObject().put("cell_data", JSONArray().put(row)))
        assertEquals("123", SearchPayload.parse(body(JSONArray().put(wrapper)).toString(), ContentType.COMIC, "测试").items.single().id)
    }

    @Test fun stringLynxPayloadAndNestedTabsRemainSupported() {
        val row = JSONObject().put("video_data", JSONArray().put(video("123", "测试漫剧")))
        val wrapper = JSONObject().put("lynx_data", JSONObject().put("cell_data", JSONArray().put(row)).toString())
        val response = JSONObject().put("code", 0).put("data", body(JSONArray().put(wrapper)))
        assertEquals("123", SearchPayload.parse(response.toString(), ContentType.COMIC, "测试").items.single().id)
    }

    @Test fun malformedCellDoesNotHideTheRemainingValidSeasons() {
        val bad = JSONObject().put("lynx_data", "invalid")
        val row = JSONObject().put("video_data", JSONArray().put("not-an-object").put(video("bad", "无效"))
            .put(video("123", "有效标题")).put(video("123", "重复")))
        assertEquals(listOf("123"), SearchPayload.parse(body(JSONArray().put(bad).put(row)).toString(), ContentType.COMIC, "有效").items.map { it.id })
    }

    @Test fun highlightMarkupIsRemovedWithoutTruncatingSeasonSuffix() {
        val row = JSONObject().put("video_data", video("123", ""))
            .put("search_high_light", JSONObject().put("title", JSONObject().put("text", "<em>凡人百世书</em>第八季")))
        assertEquals("凡人百世书第八季", SearchPayload.parse(body(JSONArray().put(row)).toString(), ContentType.COMIC, "凡人").items.single().title)
    }

    @Test fun numericAndStringPaginationDoNotStopAtFirstPage() {
        for (more in listOf(1, "1", true, "true")) {
            val response = body(JSONArray(), more)
            response.getJSONArray("search_tabs").getJSONObject(0).put("search_id", "session").put("passback", "cursor").put("next_offset", "40")
            val result = SearchPayload.parse(response.toString(), ContentType.COMIC, "测试")
            assertTrue(result.hasMore)
            assertEquals("session", result.searchId)
            assertEquals("cursor", result.passback)
            assertEquals(40, result.nextOffset)
        }
    }

    @Test fun emptyMalformedOrRejectedResponseIsAnActionableError() {
        for (payload in listOf("", "  ", "<html>error</html>", "{\"code\":110001}")) {
            val error = assertThrows(SearchUnavailableException::class.java) { SearchPayload.parse(payload, ContentType.COMIC, "测试") }
            assertFalse(error.message.orEmpty().contains("End of input"))
            assertTrue(error.message.orEmpty().contains("搜索"))
        }
    }

    @Test fun comicRequestNeverReturnsTheShortDramaTab() {
        val response = body(JSONArray().put(JSONObject().put("video_data", video("123", "短剧"))))
        response.getJSONArray("search_tabs").getJSONObject(0).put("tab_type", 11)
        assertThrows(SearchUnavailableException::class.java) { SearchPayload.parse(response.toString(), ContentType.COMIC, "测试") }
    }

    @Test fun exactTitleWinsAndOtherSeasonsRemainWithoutUnrelatedRecommendations() {
        val items = listOf(Series("1", "其他推荐一"), Series("2", "大佬，你该出手了第四季"),
            Series("3", "大佬,你该出手了第五季"), Series("4", "其他推荐二"))
        assertEquals(listOf("3", "2"), SearchPayload.prioritize(items, "大佬，你该出手了第五季").map { it.id })
    }


    @Test fun pinyinSearchKeepsServerMatchesWithChineseTitles() {
        val items = listOf(Series("1", "重生之路"), Series("2", "重生归来"))
        assertEquals(items, SearchPayload.prioritize(items, "cs"))
        assertEquals(items, SearchPayload.prioritize(items, "chongsheng"))
    }

    @Test fun websiteSearchFiltersGenresAndKeepsPagination() {
        val repo=ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/api/search/result",chain.request().url.encodedPath)
            assertNotNull(chain.request().header("Referer"))
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body(okhttp3.ResponseBody.create(null,
                    """{"pageNum":1,"hasMore":true,"searchList":[{"video_data":{"series_id":"123","series_title":"漫剧","genre":"205"}},{"video_data":{"series_id":"456","series_title":"短剧","genre":"203"}}]}""")).build()
        }.build())
        assertEquals("123",repo.searchAll("剧",type=ContentType.COMIC).items.single().id)
        assertEquals("456",repo.searchAll("剧",type=ContentType.SHORT).items.single().id)
        val unrelated = repo.searchAll("测试")
        assertTrue(unrelated.items.isEmpty())
        assertTrue(unrelated.hasMore)
    }

    @Test fun appSearchFiltersShortDramaAndComicByVideoDetailType() {
        fun typedVideo(id: String, title: String, aiUsageType: Int, videoCategoryType: String = "") =
            JSONObject().put("series_id", id).put("title", title).put(
                "video_detail",
                JSONObject().put("series_id_str", id).put("series_title", title)
                    .put("ai_usage_type", aiUsageType)
                    .apply { if (videoCategoryType.isNotEmpty()) put("video_category_type", videoCategoryType) }
            )
        val rows = JSONArray()
            .put(JSONObject().put("video_data", JSONArray().put(typedVideo("1", "总裁归来", 0))))
            .put(JSONObject().put("video_data", JSONArray().put(typedVideo("2", "总裁仙葫", 1))))
            .put(JSONObject().put("video_data", JSONArray().put(typedVideo("3", "总裁保镖", 0, "ai_video"))))
        val shortBody = JSONObject().put("code", 0).put(
            "search_tabs",
            JSONArray()
                .put(JSONObject().put("tab_type", ContentType.SHORT.searchTab).put("data", rows).put("has_more", false))
                .put(JSONObject().put("tab_type", ContentType.COMIC.searchTab).put("data", rows).put("has_more", false))
        ).toString()

        assertEquals(listOf("1"), SearchPayload.parse(shortBody, ContentType.SHORT, "总裁").items.map { it.id })
        assertEquals(listOf("2", "3"), SearchPayload.parse(shortBody, ContentType.COMIC, "总裁").items.map { it.id })
    }

    @Test fun prioritizeOrdersMultiSeasonSeriesAscendingWhilePreservingCrossShowOrder() {
        val items = listOf(
            Series("11", "凡人仙葫十一季"),
            Series("90", "凡人仙葫外传"),
            Series("1", "凡人仙葫第一季"),
            Series("303", "凡人仙葫之仙帝第三季"),
            Series("2", "凡人仙葫第二季"),
            Series("0", "凡人仙葫"),
            Series("301", "凡人仙葫之仙帝第一季"),
            Series("19", "凡人仙葫十九季（灵葫仙缘）"),
        )
        assertEquals(
            listOf("0", "1", "2", "11", "19", "90", "301", "303"),
            SearchPayload.prioritize(items, "凡人仙葫").map { it.id }
        )
    }

    @Test fun seasonNumberAndBaseTitleHandleTrailingNumbersBracketsAndBu() {
        assertEquals(2, SearchPayload.seasonNumber("天道余途：苍途问道2"))
        assertEquals(5, SearchPayload.seasonNumber("天道余途：苍途问道 5"))
        assertEquals(2, SearchPayload.seasonNumber("某剧（2）"))
        assertEquals(3, SearchPayload.seasonNumber("某剧(3)"))
        assertEquals(4, SearchPayload.seasonNumber("某剧【4】"))
        assertEquals(2, SearchPayload.seasonNumber("某剧2（番外篇）"))
        assertEquals(2, SearchPayload.seasonNumber("某剧第二部"))
        assertEquals(3, SearchPayload.seasonNumber("某剧（三部）"))
        assertEquals("天道余途：苍途问道", SearchPayload.seriesBaseTitle("天道余途：苍途问道2"))
        assertEquals("天道余途：苍途问道", SearchPayload.seriesBaseTitle("天道余途：苍途问道 5"))
        assertEquals("某剧", SearchPayload.seriesBaseTitle("某剧（2）"))
        assertEquals("某剧", SearchPayload.seriesBaseTitle("某剧2（番外篇）"))
        assertEquals("某剧", SearchPayload.seriesBaseTitle("某剧第二部"))

        // 防误判：年份、年代、语义前缀数字、英文后缀、前导零与小数不应被当成季号
        assertNull(SearchPayload.seasonNumber("重回1980"))
        assertNull(SearchPayload.seasonNumber("重回18"))
        assertNull(SearchPayload.seasonNumber("重返20"))
        assertNull(SearchPayload.seasonNumber("重回80"))
        assertNull(SearchPayload.seasonNumber("零下50"))
        assertNull(SearchPayload.seasonNumber("我爱520"))
        assertNull(SearchPayload.seasonNumber("VIP2"))
        assertNull(SearchPayload.seasonNumber("Top 10"))
        assertNull(SearchPayload.seasonNumber("特工007"))
        assertNull(SearchPayload.seasonNumber("星际3D"))
        assertNull(SearchPayload.seasonNumber("某剧3.5"))
        assertEquals("重回18", SearchPayload.seriesBaseTitle("重回18"))
        assertEquals("重回1980", SearchPayload.seriesBaseTitle("重回1980"))
        assertEquals("VIP2", SearchPayload.seriesBaseTitle("VIP2"))

        val trailingItems = listOf(
            Series("1", "天道余途：苍途问道"),
            Series("5", "天道余途：苍途问道5"),
            Series("2", "天道余途：苍途问道2"),
            Series("3", "天道余途：苍途问道3"),
            Series("4", "天道余途：苍途问道4"),
            Series("9", "天道余途之凡人修仙"),
        )
        assertEquals(
            listOf("1", "2", "3", "4", "5", "9"),
            SearchPayload.prioritize(trailingItems, "天道余途").map { it.id }
        )
        val related = listOf(
            RelatedWork(Series("2", "天道余途：苍途问道2"), "", false),
            RelatedWork(Series("3", "天道余途：苍途问道3"), "", false),
        )
        assertEquals("2", RelatedWorks.nextSeason(Series("1", "天道余途：苍途问道"), related)?.series?.id)
        assertEquals("3", RelatedWorks.nextSeason(Series("2", "天道余途：苍途问道2"), related)?.series?.id)
    }
}
