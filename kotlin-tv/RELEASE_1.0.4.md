# Kotlin 1.0.4：搜索切换至 App v5 签名接口，修复官网风控拦截导致结果退化为 10 条

<!-- notes -->
修复搜索高频退化为 10 条结果（无法翻页）的问题：
站方官网搜索接口接入风控校验后，改由 App v5 签名剧集接口直连拉取（每页 20 部剧、游标稳定翻页），官网保留为降级兜底；
同步升级「同系列剧」查询与别名多季聚类翻页，稳定覆盖全系列各季。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1000004。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可覆盖安装 1.0.3 及更早版本并保留本机收藏、观看记录和设置。

## 问题根因

1. **官网 `/api/search/result` 接入风控网关（HTTP 444）**：2026-12-10 起站方给官网搜索接口加上了前端风控签名校验（要求 `sdk-glue.js` 生成的 `msToken` + `a_bogus`），未带签名的裸请求在边缘节点大部分会被直接拦成 `HTTP 444`（`X-TT-System-Error: 3`）。
2. **退化为 10 条联想建议**：`ContentRepository.siteRows()` 中 `publicSearchPage()` 遇 444 被捕获后，页面仅剩 `/api/search/suggestion/` 返回的最多 10 条结果且无法翻页，导致用户反馈「90% 几率只搜到 10 个结果，偶尔才显示两页」。详情页「同系列剧」`seasons()` 同样受影响。

## 修复方案

- **新增 App v5 签名剧集搜索接口**（`V5Playback.searchTab()`）：
  - 复用现有匿名设备注册与 v5 签名链路（与 1.0.2 已验证稳定的目录接口同源），直连 `/reading/bookapi/search/tab/v/`（`tab_type=29` 剧集专用页签），每页返回 20 部剧并通过 `search_id` / `passback` / `offset` 游标稳定翻页，不受官网 `a_bogus` 拦截。
- **主搜与「同系列剧」优先走 App v5 搜索，官网保留为降级兜底**（`ContentRepository.kt`）：
  - `siteRows()` 优先调用 `appSearchPage()`：字面命中最多拉 3 页（60 条），别名/纠偏或同系列多季聚类拉 2 页（40 条），并复用内存短缓存支持无缝翻页；即使 `suggestion` 接口偶发 503，像「凡人葫芦」这类纠偏查询也能通过多季聚类稳定翻出第 2 页。
  - `seasons()` 优先通过 App v5 剧集搜索拉取最多 4 页（80 条）并与本机索引、联想建议聚合；当设备注册或 App 接口不可用时自动降级回官网路径。
- **回归测试补齐**（`ContentRepositoryTest.kt`）：
  - 保留原有官网降级路径单测，新增 3 组 App v5 游标翻页与缓存、别名多季聚类（含 `suggestion` 失败场景）及 `seasons()` 聚合单测。

## 验证

- 单测与 Lint：`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全部通过。
- 探针实测：
  - `--search=凡人仙葫`：服务端稳定返回 `total=60, matched=32`，第 1 页 30 条、完整 2 页覆盖全系列各季（修复前仅返回 10 条）。
  - `--search=凡人葫芦`：服务端稳定返回 `total=40`，第 1 页 30 条，自动纠偏覆盖全系列。
