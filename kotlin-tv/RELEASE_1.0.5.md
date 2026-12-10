# Kotlin 1.0.5：搜索链路稳定性加固（身份轮换重试、缓存键隔离与联想 503 重试）

<!-- notes -->
加固搜索链路稳定性与翻页边界：
App v5 搜索在匿名身份被提前软封时自动按冷却规则换号重试，避免过早降级；
细化搜索短缓存键，消除跨分类与超长词翻页串缓存；
官网联想接口偶发 503 时自动短暂退避重试一次。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1000005。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可覆盖安装 1.0.4 及更早版本并保留本机收藏、观看记录和设置。

## 修复内容

1. **App v5 搜索补齐身份轮换重试**（`ContentRepository.appSearchPage()`）：
   - 当全部 host 返回空答或非预期响应（匿名设备身份在 2 小时有效期内提前被站方软封）时，复用与播放取址 `streamDoors()` 一致的冷却换号策略（`rotatePlaybackIdentity`）换号再试一轮；遇到断网等不可通过换号恢复的异常时立即返回，不误消耗发号配额。
2. **细化搜索短缓存键**（`ContentRepository.search()` / `searchCache`）：
   - 缓存键由原先截取前 30 字的 `siteKeyword` 改为包含完整关键词、服务端拉取页数上限与是否附带联想建议（`"$keyword|$maxPages|${if (askSuggestion) 1 else 0}"`），消除真人剧 / 漫剧切换时因本地命中数跨过 30 条阈值导致的缓存深度错配，以及超过 30 字但前 30 字相同的查询互相串缓存的问题。
3. **官网联想接口 503 退避重试**（`ContentRepository.suggestionSearch()`）：
   - 针对 `/api/search/suggestion/` 偶发 `HTTP 503 (signature_response_hook_unavailable)` 的瞬时抖动，增加 200ms 短退避后自动重试 1 次（线程被取消时立刻中断上抛），提升降级兜底路径的稳定性。

## 验证

- 回归测试（`ContentRepositoryTest.kt`）：新增 3 组单测覆盖身份轮换重试、长词/跨分类缓存隔离与联想 503 自动恢复。
- 全量校验：`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全部通过。
- 探针实测：`--search=凡人仙葫`、`--search=凡人葫芦` 均稳定通过 App v5 分页返回完整系列结果。
