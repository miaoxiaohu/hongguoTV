# Kotlin 1.1.3：接入站方同系列分组 ID，修复中途改名多季剧同系列不全

<!-- notes -->
修复中途改名前缀或带篇名副标题的多季剧（如《大明，李景隆的别样人生》第 1–7 季与《大明第一公，李景隆的别样人生》第 8–11 季、《魏家逆子成首辅》系列）在「同系列剧」和搜索结果中漏季、拆散的问题；同时包含播放空集防御与动态降清、手机搜索局域网绑定加固。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1001003。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可直接覆盖安装 1.1.2 及更早版本并保留本机收藏、观看记录和设置。

## 问题根因

- 部分长系列多季剧会在连载中途修改剧名前缀或附加篇名副标题（例如《大明，李景隆的别样人生》第 1–7 季与《大明第一公，李景隆的别样人生》第 8–11 季、《魏家逆子成首辅》各篇）。
- 此前 `ContentRepository.seasons()` 与 `orderSeriesBySeason()` 仅按去季号后的精确基名归并，导致改名前后的季数无法关联到同一系列。

## 修复内容

- **接入站方同系列分组 ID（`ContentRepository.kt`）**：
  - 从详情页 `_ROUTER_DATA` 的 `seriesDetail.season_info.series_group_id` 与 App v5 搜索卡片的 `cell_long_press_action.new_long_press_action_card_playlet[*].selection_dislike_report_extra.album_id` 提取并缓存站方分组 ID（`seriesGroupIds`）。
  - `seasons()` 优先按同分组 ID 归并与翻页判断：同组直接归并（完整覆盖改名前缀/篇名副标题），双方均有分组 ID 但不同组时绝不误并，仅当缺少分组 ID（本地索引/联想建议/官网降级）时回退精确基名匹配。
  - `search()`、`orderSeriesBySeason()` 与 `hasMultiSeasonCluster()` 同步接入分组 ID：未指定具体季号搜索时，同组旧名季数一并拉入命中区并按第 1 季到最新季升序排列。
- **播放与辅助链路加固（自 `1.1.2` 以来的提交）**：
  - 播放空集防御与解码失败动态降清续播，对齐短边封顶策略；手机扫码搜剧服务加固局域网绑定。

## 验证

- 回归单测：新增 `seasonsAndSearchMergeRenamedSeasonsViaServerGroupId`，验证详情页 `series_group_id` 与 App v5 搜索 `album_id` 联合归并、排序及无关剧防误并。
- 实网验证：
  - 《大明第一公，李景隆的别样人生》第 8 季与第 1 季详情页 `seasons()` 均返回完整 **11 季**（第 1–11 季升序）；漫剧搜索前 11 条按第 1–11 季连续排齐。
  - 《魏家逆子成首辅》实网 `seasons()` 返回全部 **11 季**（含 `分宗篇`、`折桂篇` 及第 3–11 季篇名副标题）。
- 全量校验：`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease`、`:app:compileReleaseKotlin` 全部通过。
