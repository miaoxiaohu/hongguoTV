# Kotlin 1.0.7：App v5 搜索结果按真人剧 / 漫剧精准分类过滤

<!-- notes -->
修复在「漫剧」分类下搜索会混入真人剧（以及真人剧搜索混入漫剧）的问题：
解析 App v5 搜索卡片自带的 `video_category_type` 与 `ai_usage_type` 分类标记，
即使剧集不在本机 2400 部目录索引内（或索引尚未建完），也能精准区分真人剧与漫剧/AI 漫剧；
降级官网搜索且无分类信息时仍保持未知放行，避免误杀新剧。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1000007。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可覆盖安装 1.0.6 及更早版本并保留本机收藏、观看记录和设置。

## 问题根因

- 站方搜索接口本身没有按「真人剧 / 漫剧」过滤的请求参数，返回全站混合结果。
- 此前客户端只能依赖本机目录索引（覆盖约 2400 部）判分类，对目录外的剧一律放行（`?: true`），导致在「漫剧」下搜索仍会混入真人剧，反之亦然。

## 修复内容

- **解析并缓存 App v5 搜索卡片分类标记**（`ContentRepository.kt`）：
  - 实测与首页三条目录（`REAL_DRAMA` / `COMIC_DRAMA` / `AI_DRAMA`）18/18 交叉核对确认：App v5 `video_detail` 中 `video_category_type == "ai_video"` 或 `ai_usage_type > 0` 对应漫剧/AI 漫剧（`ContentType.COMIC`），其余为真人剧（`ContentType.SHORT`）。
  - 在 `appSearchCard()` 中记录每条剧的分类至内存 LRU 映射（上限 1024 条，与 `searchCache` 共享 `searchLock`）。
- **搜索分类过滤升级**（`ContentRepository.search()`）：
  - 优先采用本机索引路由归属，目录外或索引未建完时回退使用 App v5 记录的分类精准过滤；仅当两侧均无分类信息（如降级官网搜索的目录外剧集）时继续放行。

## 验证

- 回归测试（`ContentRepositoryTest.kt`）：新增 `searchFiltersAppV5ResultsByContentType`，覆盖真人剧、漫剧、AI 漫剧在无本机索引时的精准分离。
- 全量校验：`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全部通过。
- 实网对比探测：
  - 搜「凡人仙葫」：`COMIC` 返回 `total=54, matched=31`（全为漫剧且按第 1 季起升序）；`SHORT` 返回 `total=6, matched=1`（仅真人版），互不混杂。
  - 搜「总裁」：`SHORT` 返回 `total=29, matched=7`（真人剧）；`COMIC` 返回 `total=38, matched=17`（漫剧/AI 漫剧）。
