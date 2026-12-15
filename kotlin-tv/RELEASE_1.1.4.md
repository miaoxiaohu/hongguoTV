# Kotlin 1.1.4：修复进剧详情页高频卡在「正在加载剧集」需手动重试的问题

<!-- notes -->
修复进入剧集详情页时因官网高频返回反爬挑战页导致失败、停在「正在加载剧集」需点重试才正常显示的问题：新增官网挑战页自动清理连接池重试，并在官网页不可用时直接回落站方 App 目录接口组装详情与分集。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1001004。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可直接覆盖安装 1.1.3 及更早版本并保留本机收藏、观看记录和设置。

## 问题根因

- 实测官网详情页（`hongguoduanju.com/detail?series_id=...`）约 50% 的请求会返回 `byted_acrawler` / `__ac_nonce` JS 挑战页（不含 `_ROUTER_DATA`），原先 `ContentRepository.router()` 未识别重试，直接抛出 `IOException("页面没有内容数据")`，需用户手动点「重试」落到未触发挑战的节点才能打开。
- `MainActivity.openDetail()` 失败回调未先清空容器视图，导致「正在加载剧集…」仍残留在错误提示和「重试」按钮上方。

## 修复内容

- **官网 WAF 挑战页自动重试（`ContentRepository.kt`）**：
  - 新增 `isAcrawlerChallenge()` 与 `siteHtml()`：识别 `byted_acrawler` / `__ac_nonce` 挑战页后自动清理连接池并短退避重试（最多 4 次），统一覆盖详情页、首页分类、热播榜和网页播放页。
- **详情页 App 目录接口回落（`ContentRepository.kt`）**：
  - `detail(id)` 在官网页重试仍失败时，自动回落站方 App 目录接口 `/reading/bookapi/directory/all_items/v/`（`directoryDetail()`），直接从 `book_info` 与 `item_data_list` 组装剧集详情与全量分集，绕开官网 WAF。
- **详情页加载失败与封面兼容修复（`MainActivity.kt`）**：
  - `openDetail()` 失败回调先调用 `body.removeAllViews()` 再显示错误与重试按钮，消除「正在加载剧集…」残留。
  - 当回落接口返回空封面或 `.heic` 封面时优先保留卡片原有封面，确保 Android 8 电视正常显示海报。

## 验证

- 回归单测：新增 `detailRetriesOnAcrawlerChallengeAndSucceeds` 与 `detailFallsBackToDirectoryApiWhenWebPagePersistsAcrawlerChallenge`。
- 实网验证：`core.bat detail` 修复前连续 5 次失败 3 次，修复后连续 5 次 **5/5 全部一次成功**（76 集 + 1080P 播放地址正常）。
- 全量校验：`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:assembleRelease` 全部通过。
