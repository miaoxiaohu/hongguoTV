# 发布记录

按版本倒序。每个版本只留一句话和一处链接，**完整的变更、测量与验证在各自的 `RELEASE_<版本>.md` 里** —— 那份文件同时是 GitHub 发布页的正文，标签一推 CI 就按它出包。

电视「检查更新」弹窗里那句短说明，取自每份 `RELEASE_<版本>.md` 中 `<!-- notes -->` 与 `<!-- /notes -->` 之间的块，改文件别动标记。

## 1.1.5 · 电视端播放链路稳定性与体验全面优化

2026-12-22：全面优化电视端播放稳定性、起播速度与切集体验：新增 CDN 备用链无缝切换与分片瞬断自愈、失效地址自动清缓存刷新、全档位清晰度本地秒切与单档降清防空转、修复遥控器重连黑屏重播及多处取址并发竞态，并优化缓冲策略、片尾预取与 AES-CTR 解密热路径。
[完整说明](RELEASE_1.1.5.md)

- **`RemoteVideo.kt` / `ContentRepository.kt` / `MainActivity.kt`（CDN 容灾与过期地址刷新）**：保留并启用站方 `backup_url`；单分片遇瞬断/5xx/主链 403/410 自动切换备链或短重试；Media3 自定义 `LoadErrorHandlingPolicy` 跳过 401/403/404/410 约 6 秒无效原地重试，恢复与手动重试前按集失效 `addressCache`（不动共享注册身份与 30s 冷却）。
- **`ContentRepository.kt` / `NetworkFailure.kt`（取址并发加固与全档位缓存）**：取消预加载注册不再污染 5s 注册退避窗口；`streamDoors` 同轮透传身份 + CAS 换号；补齐 `SocketException`/`EOFException`/`SSLException`/`StreamResetException` 并遇 `fallbackCannotHelp` 早停；`addressCache` 改为按集 LRU 存全档位清晰度，新增 `nextLowerQuality()` 杜绝单档降清空转。
- **`MainActivity.kt` / `MediaCrypto.kt` / `PrefetchPolicy.kt`（防中断与低配提速）**：`onConfigurationChanged` 忽略非尺寸变更（如遥控器重连）；细分 Parsing/Decoding/AudioTrack 错误并修掉选集面板叠加与 `onPause` 倒计时停摆；`moov > 256 KiB` 头部去重、`decrypt()` 去 `BigInteger` 复用 `Cipher`、缓冲/回退缓冲/片尾预取与 OkHttp 连接池（16 + 30s ping）调优。
- 单测与验证：新增 `PlaybackResilienceTest` 等回归用例；`:core:test`（475 项）、`:app:testDebugUnitTest`（60 项）、`:app:lintRelease`、`:app:assembleRelease` 全绿；探针 `real-drama` 8/8、`comic-drama` 8/8 全通过。

## 1.1.4 · 修复进剧详情页高频卡在「正在加载剧集」需手动重试的问题

2026-12-16：修复进入剧集详情页时因官网高频返回 `byted_acrawler` 挑战页导致失败并残留在「正在加载剧集」需点重试的问题，增加官网挑战页自动清池重试与 App 目录接口详情回落。
[完整说明](RELEASE_1.1.4.md)

- **`ContentRepository.kt`（`siteHtml()` / `detail()` / `directoryDetail()`）**：识别 `byted_acrawler` / `__ac_nonce` 挑战页自动清连接池重试（最多 4 次，覆盖详情、首页分类、热播榜、网页播放页）；详情页重试仍失败时直接回落 `/reading/bookapi/directory/all_items/v/` 的 `book_info` + `item_data_list` 组装详情与分集。
- **`MainActivity.kt`（`openDetail()`）**：失败回调先清掉「正在加载剧集…」再渲染错误与重试按钮；回落接口返回 `.heic`/空封面时保留卡片原有封面兼容 Android 8。
- 单测与验证：新增 2 组回归单测；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:assembleRelease` 全绿；实网 `core.bat detail` 连续 5 次 5/5 一次成功。

## 1.1.3 · 接入站方同系列分组 ID，修复中途改名多季剧同系列不全

2026-12-13：修复中途改名前缀或带篇名副标题的多季剧（如《大明，李景隆的别样人生》第 1–7 季与《大明第一公，李景隆的别样人生》第 8–11 季、《魏家逆子成首辅》系列）在详情页「同系列剧」和搜索结果中漏季、拆散的问题；同步合入播放空集防御、动态降清对齐与手机搜索局域网绑定加固。
[完整说明](RELEASE_1.1.3.md)

- **`ContentRepository.kt`（`seriesGroupIds` / `seasons()` / `search()` / `orderSeriesBySeason()`）**：提取并缓存详情页 `season_info.series_group_id` 与 App v5 搜索卡片 `album_id`，同系列剧与搜索顺排优先按站方分组 ID 归并，缺少分组 ID 时回退精确基名匹配。
- 单测与验证：新增 `seasonsAndSearchMergeRenamedSeasonsViaServerGroupId`；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease`、`:app:compileReleaseKotlin` 全绿；实网验证《大明第一公，李景隆的别样人生》与《魏家逆子成首辅》均完整返回全部 11 季。

## 1.1.2 · 修复 Android 真机正则 `\p{IsHan}` 导致启动闪退

2026-12-12：修复 `1.0.8` / `1.1.1` 在 Android TV（红米电视等 Android ICU 正则引擎）上启动即闪退的问题。
[完整说明](RELEASE_1.1.2.md)

- **`ContentRepository.kt`（`SEASON_MARK_TRAILING_NUM`）**：将仅桌面 JVM 支持的 `\p{IsHan}` 替换为全平台兼容的显式汉字区间 `\u4E00-\u9FFF\u3400-\u4DBF`，彻底消除 Android ICU `PatternSyntaxException: U_ILLEGAL_ARGUMENT_ERROR`。
- 单测与验证：`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease`、`:app:compileReleaseKotlin` 全绿。

## 1.1.1 · 恢复经典界面，移植分集解码自动降清续播与虚标高清片源修复

2026-12-12：恢复 1.0.8 经典电视界面与交互架构，保留原有 App v5 搜索与多季解析能力，仅精选移植上游 0.16.36 的两项播放修复：虚标高清片源按编码短边封顶（#206）与单集解码失败自动临时降清并重建解码器续播（#213）。
[完整说明](RELEASE_1.1.1.md)

- **`ContentRepository.pickStream()`**：解析档位时结合 `vwidth`/`vheight` 实际编码短边封顶标称清晰度，避免虚标 `1080p` 压过真实 `720p` 或误导降清。
- **`MainActivity.playEpisode()` / `playerFailure()`**：单集遇解码错误（`3000..4999`）时自动按档位阶梯临时降清（最多 2 次，不改全局默认清晰度）并重建播放器与解码器从断点续播。
- 单测与验证：新增 `pickStreamCapsFakeHdDefinitionByCodedShortEdge`；`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease`、`:app:compileReleaseKotlin` 全绿。

## 1.0.8 · 季号解析支持末尾裸数字、括号数字与「第N部」

2026-12-12：修复末尾直接带数字的多季剧（如《天道余途：苍途问道》第 1–5 季）在详情页「同系列剧」显示「暂未找到其它季度」及搜索页季号乱序的问题。
[完整说明](RELEASE_1.0.8.md)

- **`seasonNumber()` / `seriesBaseTitle()` / `findBareNumberSeasonMark()`**：在原有「季」字规则基础上，补充支持末尾裸数字（如 `苍途问道2`、`某剧2（番外篇）`）、括号数字（如 `某剧（2）`）与「第N部 /（N部）」，并加入 `1..50` 范围、中文/闭括号前置及年份/语义前缀防误判约束。
- 单测与验证：新增 2 组回归单测（含 11 组防误判用例与《天道余途：苍途问道》1–5 季搜索/同系列剧验证）；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；实网 `seasons()` 返回全部 5 季、漫剧搜索前 5 条按 1–5 季升序排齐。

## 1.0.7 · App v5 搜索结果按真人剧 / 漫剧精准分类过滤

2026-12-11：修复「漫剧」下搜出真人剧（以及真人剧搜出漫剧）的问题。解析 App v5 搜索卡片自带的 `video_category_type` / `ai_usage_type` 分类标记，目录外剧集与索引构建期间也可精准分流。
[完整说明](RELEASE_1.0.7.md)

- **`ContentRepository.appSearchCard()` / `search()`**：按 `video_category_type == "ai_video"` 或 `ai_usage_type > 0` 识别漫剧/AI 漫剧（`COMIC`）、其余识别真人剧（`SHORT`），优先本机索引路由、其次 App v5 标记过滤，官网降级无标记时仍放行。
- 单测与验证：新增 `searchFiltersAppV5ResultsByContentType`；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；实网搜「凡人仙葫」「总裁」真人剧与漫剧完全分离。

## 1.0.6 · 搜索结果多季剧按季号顺序排列与同系列剧稳定排序

2026-12-11：搜索结果新增「系列保序聚集 + 组内季号升序」排序，解决多季剧在搜索页跳季乱序的问题，并补齐「同系列剧」同季号多条目的稳定次序。
[完整说明](RELEASE_1.0.6.md)

- **`orderSeriesBySeason()` / `ContentRepository.search()`**：搜索未指定具体季号时，按系列基名首次出现位置保序聚集，组内按季号从第 1 季到最新季升序排列（覆盖字面命中、纠偏结果与本地+站方合并）；若搜索词明确带季号则保持目标季置顶。
- **`ContentRepository.seasons()`**：在季号升序基础上补齐无季号优先与标题/ID 稳定兜底。
- 单测与验证：新增 2 组排序回归单测；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；实网搜「凡人仙葫」「凡人葫芦」均按第 1 季至第 19 季连续升序排齐。

## 1.0.5 · 搜索链路稳定性加固（身份轮换重试、缓存键隔离、联想 503 重试）

2026-12-11：针对 1.0.4 全面排查发现的 3 处搜索边界问题进行加固：App v5 搜索补齐匿名身份软封时的冷却换号重试；细化搜索短缓存键消除跨分类与超长词串缓存；官网联想接口偶发 503 时短退避自动重试一次。
[完整说明](RELEASE_1.0.5.md)

- **`ContentRepository.appSearchPage()`**：全部 host 空答/非预期响应时按 `rotatePlaybackIdentity` 冷却规则换号再试一轮；断网等异常不误换号。
- **`ContentRepository.search()` / `searchCache`**：缓存键改为完整关键词 + 拉取深度 + 联想开关，避免跨分类和 >30 字同前缀查询串缓存。
- **`ContentRepository.suggestionSearch()`**：遇 `HTTP 503` 短退避 200ms 自动重试 1 次（响应取消中断）。
- 单测与验证：新增 3 组回归单测；`:core:test`、`:core:installDist`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿。

## 1.0.4 · 搜索切换至 App v5 签名接口（修复官网风控导致结果退化为 10 条）

2026-12-11：2026-12-10 起站方官网 `/api/search/result` 接入风控签名校验（无 `msToken`/`a_bogus` 回 HTTP 444），导致搜索高频退化为仅靠联想建议的 10 条结果。这一版改为优先走站方 App v5 签名剧集搜索接口 `/reading/bookapi/search/tab/v/`（`tab_type=29`），每页 20 部剧且游标稳定翻页，官网保留为降级兜底。
[完整说明](RELEASE_1.0.4.md)

- **`V5Playback.searchTab()`**：复用匿名设备注册与 v5 签名链路直连 App 剧集搜索接口，支持 `search_id` / `passback` / `offset` 游标翻页。
- **`ContentRepository.siteRows()` / `seasons()`**：优先走 App v5 搜索（主搜最多 3 页 60 条、同系列剧最多 4 页 80 条），补充多季聚类翻页判断（`suggestion` 偶发 503 时也能稳定续拉），App 接口不可用时自动降级官网路径。
- 单测与探针：新增 3 组 App v5 搜索与同系列剧回归测试；`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；探针 `--search=凡人仙葫` 稳定 `total=60`（`matched=32`）、`--search=凡人葫芦` 稳定 `total=40`。

## 1.0.3 · 修复多季剧搜索结果与同系列剧季数不全

2026-12-10：修复搜索「凡人葫芦」「凡人仙葫」等长系列多季剧时只出第 1 页 10 条、且详情页「同系列剧」漏掉无「第」季号或后置别名季数的问题。
[完整说明](RELEASE_1.0.3.md)

- **`ContentRepository.search()` / `siteRows()`**：第 1 页有字面命中（最多 5 页）或联想建议命中（最多 4 页）时按需向站方续拉多页并入内存短缓存，第 2 页起直接切片翻页；站内没有的词与本机已满页查询仍只问第 1 页。
- **`seasonNumber()` / `seriesBaseTitle()` / `seasons()`**：支持省略「第」（如 `十一季`、`11季`、`（三季）`）和季号后置括号别名（如 `十九季（灵葫仙缘）`），避开 `四季如春` 等误判；`seasons()` 改为合并本机索引、站方多页搜索与联想建议。
- **`MainActivity.loadSeasons()`**：查询同系列剧时传入 `library.catalogue()`。
- 单测与探针：新增 5 组回归测试；`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；探针 `--search=凡人葫芦` 第 1 页 30 条（`total=40`）、`--search=凡人仙葫` `total=49`（`matched=31`）。

## 1.0.2 · 适配站方官网详情页分集 ID 混淆（改走 App 目录接口）

2026-11-27：凌晨 00:08–00:43 站方把官网详情页 `seriesDetail.vid_list` 改成了仅 5 条的混淆串（`v1_...`），
导致所有剧集打开报「分集数据异常」（16/16 全失败）。这一版在官网 `vid_list` 非纯数字时自动回落站方 App 目录接口
`/reading/bookapi/directory/all_items/v/` 拉取全量纯数字 `item_id`（优先 v4 签名免注册，失败回退 v5 签名）。
[完整说明](RELEASE_1.0.2.md)

- **`ContentRepository.detail()`**：官网 `vid_list` 为混淆串时走 `directoryEpisodes()`，支持 v4 免注册与 `V5Playback.directoryItems()` v5 兜底。
- 单测与探针：新增 `detailFallsBackToAppDirectoryWhenWebVidListIsObfuscated`；`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；real-drama 8/8、comic-drama 8/8 全通过（1080P）。

## 1.0.1 · 全量稳定性与边界缺陷修复

2026-11-27：对 `core` 和 `app` 模块做了一轮全面排查与修复：补齐 1.0.0 协议档案的严格校验与单次请求快照一致；
修复全库索引期间退出崩溃、`TvTools` / `DanmakuSession` / `EpisodePanel` 资源泄漏、局域网备份服务在 Chromium / iOS 上导入失败、
切清晰度命中旧缓存、断网/取消误触发换号兜底、APK 兼容提示字面量转义、索引脏行分类错位及多项页面生命周期问题。
[完整说明](RELEASE_1.0.1.md)

- **协议档案与取址**：`PlaybackProfile` 拆分 query 引用集、按阶段校验 `medusa` 类型与顺序、校验 `modelBody` JSON；
  `PlaybackProfiles` 加同步、`Signer`/`V5Playback` 透传单次快照；`ContentRepository` 拆分榜单与身份锁、缓存键带清晰度、取消/断网不再误换号。
- **传输与索引**：`LibraryTransferServer` 补标准状态行/`Date`/`same-origin` 并接受 `Origin: null`；`CatalogueIndexDisk` 过滤脏行保持 `routes` 对齐；`ApkCompatibility` 去掉 `\$` 转义。
- **端上生命周期**：修复 `Library` 退出写盘崩溃、`TvTools.destroy()` 关会话、`DanmakuSession` 防过期回调与关客户端、`EpisodePanel` 移除布局监听、`MainActivity` 统一收弹窗/暂停停弹幕/后台配置变化不重建播放器。
- 单测与探针：`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿；real-drama 8/8、comic-drama 8/8 全通过（1080P）。

## 1.0.0 · 取址协议里的数据抽成可远程下发的档案

2026-11-23：过去三个月站方改了三轮取址协议，每次都要发一版 APK。
回头看三次改的全是**数据**（medusa 字段表、magic/sbox、门地址、设备档案），
算法一次没动。这一版把会变的那部分抽成一份 JSON 协议档案，
端上启动时从远端拉取覆盖内置默认 —— 站方下次改字段不用发版，改一份 JSON 就行。
拉不到 / 解析不过 / 版本号不新，一律继续用内置默认，行为与改造前完全一致。
[完整说明](RELEASE_1.0.0.md)

- **新增协议档案**：`PlaybackProfile`（数据模型 + 内置默认 + 严格校验）、`ProtoCodec`（protobuf 编码）、
  `PlaybackProfileStore`（本地缓存）、`PlaybackProfileRepository`（远端拉取）。
- **签名改由档案驱动**：`Signer.medusaV5` 的字段表、magic/license/signKey/sbox、签名头集合，
  `V5Playback` 的门地址/UA/query 设备档案、正文模板，全部读档案。
- **端上接入**：`PlaybackProfileUpdater` 启动时读缓存、后台拉远端；`MainActivity` 挂上。
- **对照测试**：`PlaybackProfileTest` 断言档案驱动的签名与改造前那版 Signer **逐字节一致**
  （参照件是 test 目录里的 `LegacyV5Signer`），并守住「仓库下发的那份 == 内置默认」。
- 单测：core:test 440 项、app:testDebugUnitTest 60 项全绿；lint、assembleRelease BUILD SUCCESSFUL。
- 探针：real-drama 8 集、comic-drama 8 集全部成功、失败 0，每集实读 1048576 字节媒体、画质 1080P。

## 0.9.103 · 取址请求换成站方现行的那套 medusa 明文字段

2026-11-23 晚，用户报「现在不正常播放失败」：取址门整族空答（HTTP 200 + 0 字节，站方的软拦截），
每集只剩 10 秒试看。根因是**站方又改了签名内容** —— x-medusa 里那段 protobuf 明文换成了新的字段集
（flags 4480000000000000、device 补齐到 30 个字段、env 补齐到 9 个字段、nested 换成
305/4/694367/1621072674、message 加 f(16) 的 sec_device_token、f(21) 从 377 改成 312），
我们还在发旧的。同时 model 门的 query 只有 13 个字段，而 medusa 的身份字段是从 query 上取的，
签名编不出来 —— 两道门一起换成完整设备档案（上游 openhongguo 的 29 字段固定顺序）。
消融确认必需项是 medusa 字段集（头集合 3 个还是 7 个都行）。[完整说明](RELEASE_0.9.103.md)

- **medusa 明文换成站方现行字段集**：照搬上游 lvguo-tv 的 v5.go，含新增的 secDeviceToken()。
- **两道门共用完整设备档案**：新增 V5Playback.deviceProfile()，model 门 query 从 13 字段升到 29 字段。
- **带上 klink_egdi**：跟随上游从注册响应里取（实测非必需，注释里写明了）。
- 单测：core:test 423 项、app:testDebugUnitTest 60 项全绿；lint、assembleRelease BUILD SUCCESSFUL。
- 探针：real-drama 8 集、comic-drama 8 集全部成功、失败 0，每集实读 1048576 字节媒体、画质 1080P。

## 0.9.102 · tab 取址门改用 v5 签名（站方 11-23 又改了签名要求）

2026-11-23 14:00 的检测 real-drama 8/8 + comic-drama 8/8 全失败（当天 03:01 还全绿）。
根因是**站方又改了 video_tab 这条 GET 的签名要求**：现在只认 v5 签名
（只带 x-khronos / x-helios / x-medusa 三个头，medusa 吃的是 MD5(空字节) 而不是 16 个零字节，
query 的客户端资料也换成 v5 那一档）；旧的 551 Argus 与 v4 签名一律回 HTTP 200 + 0 字节。
这一版新增 v5 签名的 tab 门形态，并让 tab 门一次发三套形态挨个试。
→ [完整说明](RELEASE_0.9.102.md)

- **新增 `V5Playback.tabModel()`**：v5 签名 + 空字节摘要 + 只三个签名头 + 去掉 POST 的三个头。
- **tab 门一次发三套形态**：v5 签名（现行）→ 上游 0.16.10 的 v4 形态 → 我们自己那套 551 Argus 形态（后两套留作兜底）。
- 单测：新增 `theTabDoorAsksWithTheV5Signature`，并按新协议更新三个既有断言；`:core:test` 423 项全绿。
- 探针：real-drama 8 集、comic-drama 8 集全部成功、失败 0，每集实读 1048576 字节媒体、画质 1080P。

## 0.9.101 · 取址门同时发两套形态，换号加冷却不再烧配额

2026-11-20 14:00 的检测 real-drama 8/8 + comic-drama 8/8 全失败。根因是两层叠在一起：
**站方当天上午把取址这一族门整体软拦截了**（HTTP 200 + 0 字节，与请求形态无关 ——
九种形态实测全是同一个空答；上游 N3urda/hongguoTV 当天同样中招），
站方在 11-21 03:01 恢复放行；**另一层是我方的换号节奏会烧光站方的发号配额**
（一集最多换 8 个号，一次检测 16 集最多烧 128 次注册，配额打爆之后剩下的集数直接
「注册被拒」+ 10 分钟退避，整个 App 十分钟放不了）。这一版让 tab 门同时发两套形态，
并把换号改成「两道门都空答才换、两次换号之间至少隔 30 秒」。
→ [完整说明](RELEASE_0.9.101.md)

- **tab 门同时发两套形态**：上游 0.16.10 现行形态（完整设备 profile + signPlayback 签名 + PLAYER_UA + 注册 cookie）先发，我们自己 551 Argus 那一套后发。
- **换号改成链级 + 冷却**：v5 门空答只往 tab 门走，不再自己换号；一集最多 2 个身份，两次换号之间至少隔 30 秒。
- **会话 cookie 各归其位**：tab 门带、v5 门不带（上游就是这样）。
- 诊断代码撤干净：探针 jar 解压扫不到 `DIAG-TEMP` / `TabTrace`。
- 单测：`:core:test`（422 项）、`:app:testDebugUnitTest` 全绿；lint：`:app:lintRelease` BUILD SUCCESSFUL。
- 探针：real-drama 8 集、comic-drama 8 集全部成功、失败 0，每集实读 1048576 字节媒体。

## 0.9.100 · v5 取址门补上空答换号重试，device_level 改回 1

2026-11-20 凌晨的检测报了几集「只取到 10 秒试看片段」。查下来是两层原因叠在一起：
**一层是检测脚本不重编译探针**，跑的还是站方早已关停的旧取址接口（探针二进制停在 11-16 20:56，
比 v5 取址协议接入还早），报出来的是假故障 —— 检测脚本已改成每趟先增量编译一次探针；
**另一层是真缺陷**：v5 门照搬 tab 门时只搬了一半，站方偶尔的一次空答（HTTP 200 + 0 字节）
就把这一集判死，降级链一路退到公开页，用户只看到 10 秒试看片段。
这一版给 v5 门补上与 tab 门相同的「空答换号」机制，并把请求里写死的 `device_level:3` 改回 1。
→ [完整说明](RELEASE_0.9.100.md)

- **v5 门补齐换号重试**：同一个身份最多问两次（间隔 500 ms），整轮空答才丢掉它换一个新注册的，最多换 8 个；注册被拒仍然直接上抛走长退避。
- **device_level 改回 1**：`V5Playback` 的请求体原来照抄上游写死成 3（3 只给电视解不了的 ByteVC2），与老门和项目硬约定都不一致；改用 `ContentRepository.PLAYBACK_DEVICE_LEVEL`。
- **检测脚本不再跑过期探针**：`daily-source-check.ps1` 每趟检测前先增量编译探针，编译失败只警告、仍用现有探针跑。
- **诊断代码撤干净**：量取证据时临时加的 `[DIAG-TEMP]` 埋点已全部撤掉，探针二进制里也扫不到。
- 单测：`:core:test`（新增 3 个 v5 用例）、`:app:testDebugUnitTest` 全绿；lint：`:app:lintRelease` BUILD SUCCESSFUL。
- 探针：real-drama 8 集、comic-drama 8 集，全部成功、失败 0，每集实读 1048576 字节媒体。

## 0.9.99 · 修好小米电视上的在线升级

小米电视上点「检查更新」会提示「新版包名、版本或签名不匹配，已阻止安装」，于是永远升不了级。
根因不在包上：这台机器（MiTV-ASTP0 / Android 9）的系统接口读归档 APK 时读不出签名，
而 App 拿这个空结果跟已装包的签名硬比，就把自己拦下了 —— 包名、版本号、minSdk、证书其实全都对得上。
这一版改成「读不到就不算不匹配」：包名、版本号、版本名仍逐项严格比对；签名只有两边都读到才比，
读不到就放行给系统安装器（签名真不一致，系统自己会拒绝安装）。详见 [完整说明](RELEASE_0.9.99.md)

- **不是包的问题**：同一个 APK 用 `pm install -r` 装到这台电视上 Success，证书指纹与已装版本完全一致。
- **判定下沉到 core**：新增 `core/ApkCompatibility.kt`（`ApkFacts` + `ApkCompatibility.blocker()`），纯 JVM 可单测；app 层只负责把 `PackageInfo` 摊平成事实。
- **签名读不到就放行**：minSdk 同理。签名最终由系统安装器把关，不一致会返回 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
- **提示写清原因**：拦下时逐项说明是包名、版本号、版本名、minSdk 还是签名，不再一句笼统的「不匹配」。
- **已装版本号取系统真实值**：改用 `longVersionCode`，不再依赖编译期 `BuildConfig.VERSION_CODE`。
- 单测：`:core:test`（新增 `ApkCompatibilityTest` 8 个用例）、`:app:testDebugUnitTest` 全绿；lint：`:app:lintRelease` BUILD SUCCESSFUL。

## 0.9.98 · 站方换取址协议，v5 取址门上线

站方在 2026-11-16 下午换了取址协议：老的 GET `/reading/bookapi/video_tab/...` 与
POST `/novel/player/multi_video_model/v1/` 一律回 HTTP 200 + 0 字节（软拦截，连错误码都没有），
所以整部 App 取不到地址 —— 表现就是「又放不了了」。
这一版接进官方 App 现在真正在用的 v5 取址门，并把它放在取址门的第一位；老的两道门保留成兜底。→ [完整说明](RELEASE_0.9.98.md)

- **真正还在答的是 v5 那条**：`POST /novel/player/multi_video_model/player/v1`，
  body 是 gzip 过的 JSON，头里只带 `x-khronos` / `x-helios` / `x-medusa` 三个 v5 签名头。
- **换版本号没有用**：拿 73932 与 73970 两个版本号实测过，旧接口照样 0 字节 —— 原因只有一个，接口换了。
- **这一版怎么改**：新增 `V5Constants.kt`（v5 的 magic / 许可证号 / 签名 key / v5 专用 sbox）与
  `V5Playback.kt`（v5 请求与回答解析）；`AesV3.kt` 与 `Signer.kt` 加 v5 分支（老路逻辑一个字没动）；
  `ContentRepository.kt` 新增 `v5Stream()`，并把 v5 门放在取址门第一位。
- 单测：`:core:test`（410 个）、`:app:testDebugUnitTest` 全绿；lint：`:app:lintRelease` BUILD SUCCESSFUL。
- 探针：real-drama 8 集、comic-drama 8 集，全部成功、失败 0，每集实读 1048576 字节媒体。

## 0.9.97 · 放不了下一集的根因修掉了

不是地址过期 —— 是**每切一集就换一个设备身份去换地址**，而站方发下来的号有一半是坏的，
坏号对哪一集都只回空答复，那一集就永远取不到地址，正好是「有时候」。
这一版改成同一个身份一直用着，只有它连续几问都空才丢掉换一个。
另外还有一类剧集天生只给 ByteVC2（电视解不了），备用地址上带着站方两个「只给改良版」的参数，
去掉这两个参数再问，站方就改给电视能解的 ByteVC1 了。→ [完整说明](RELEASE_0.9.97.md)

- **站方发的号有一半是坏的**：注册响应里看不出好坏（好号坏号的 device_id / install_id / device_token 长得一样）。
  2026-11-15 实测 6 个新号各拿同一集连问 3 次，结果是 OKOKOK / 空空空 / OKOKOK / 空空空 / OKOKOK / 空空空 ——
  **每个号内部三次完全一致，号与号之间好坏交替**。坏号隔 30 秒再问还是全空（永久坏），好号隔 30 秒再问还是全通。
- **老代码每集换一个身份 = 每集抛一次硬币**：每集约 50% 概率踩到坏号 → 那一集永远取不到地址 →
  落到 10 秒试看片 → 报「播放失败」。这就是用户说的「有时候放不了下一集」。
- **每集换号还会打爆站方发号配额**：实测连打 60 集时第 30 集起注册被拒、退避 10 分钟，同样表现为「放不了下一集」。
- **这一版怎么改**：身份跨集复用（同一个身份连取 60 集全成功）；每个身份最多问 2 次（间隔 500ms）；
  整轮空答才换号，最多 8 个号；身份寿命 2 小时。老的 POST 门同样改成先复用、空答才换
  （`signedPlaybackWithFreshIdentity` → `signedPlaybackWithIdentity`）。
- **ByteVC2 兜底**：备用地址带 `encode_user_tag=only_roi_vcube_improve_1` 与 `force_fids` 两个参数时，
  站方只给字节家的 ByteVC2；**两个一起去掉**（只去掉一个无效）就改给 ByteVC1。
  `codec_type` 换成 0/1/2/3/4/5/bytevc1/hevc 全都无效 —— 真正起作用的是去掉这两个参数。
- **顺手加固**：`addressCache` 的读写加锁 —— 播放线程与预取线程并发读写 `LinkedHashMap` 会损坏内部结构，
  表现是随机的「刚存进去的地址又找不到了」。
- 单测：`:core:test`、`:app:testDebugUnitTest` 全绿；lint：`:app:lintRelease` BUILD SUCCESSFUL。
- 探针：连打短剧《修仙满级回现代，我让全家横着走！》前 60 集 —— **成功 60、失败 0**，每集实读 1048576 字节；
  此前唯一失败的那一集（第 40 集）现在是 720P、实读 1048576 字节（修复前 59/60）。
  第 30 集往后全部正常 —— 老代码每集换号时正是从第 30 集起被站方拒发号。
## 0.9.96 · 取址随机拦截修掉了，自动连播也不再自己冒出进度条

站方在按请求随机拦截取址接口：一半的时候只回空内容，地址就落到了网页上那段 10 秒试看片，
播十秒就报「播放失败」—— 而且失败的是哪几集**每轮都换**。这一版改成空答就换一个新身份再问，
一直问到问出真地址为止。
自动连播切到下一集时，屏幕底部会自己冒出一条进度条和一行状态字，像是有人在按遥控器。
其实没人按过 —— 那是切集那一瞬 HUD 自己弹了出来，而进度条此时进度还是 0。
这一版让自动连播切集保持安静；手动切集照旧弹 HUD，但进度条要等真的有进度了才出现。→ [完整说明](RELEASE_0.9.96.md)

- **取址空答要换身份重试**（这一版的主因）：站方对 `video_tab` 这条 GET 是**按请求随机**回空答
  （HTTP 200 + 0 字节）。2026-11-14 实测：主域 10/10 全空、备用域 42% 空答，
  单次尝试成功率只有 58%；老代码一个集只试 2 次 → 每集 17.6% 的概率两连败 → 16 集里每轮掉 2~3 集。
  现在 `PLAYBACK_TAB_ATTEMPTS = 8`，命中即停，**期望注册数几乎不变**（≈1.7 次/集），
  八次全空的概率 0.42⁸ ≈ 0.09%。
- **注册被拒不再被空答盖住**：注册被拒是站点现在不发设备（长退避），以前被当成普通失败继续重试、
  最后以「空内容」掉到公开页，电视放 10 秒试看再报「播放失败」，看不出是注册的事；现在立刻上抛。
- **自动连播切集不弹 HUD**：`playEpisode(..., chained=true)` → `PlaybackHudPolicy.showStatusOnSwitch(chained)` 为 false，
  HUD 保持隐藏；连 `STATE_BUFFERING` 的 `showHud()` 也跳过。**出错时照旧弹**（`playerFailure` 带出失败原因）。
- **进度条只在就绪后出现**：以前切集那一行硬写 `progressBar.visibility=View.VISIBLE`，
  进度条在「正在获取播放地址…」阶段就出来了，那时 progress=0 —— 一条什么都不说明的 0% 进度条。
- **顺手修掉老隐患**：老 `hideHud` 要求 `isPlaying==true` 才收，缓冲中永远满足不了 → **HUD 一直挂在画面上收不掉**。
  现在按 `shouldAutoHide(isPlaying, buffering)`：播放中 4.5 秒收、缓冲中 12 秒收、**用户自己按的暂停不收**。
- 决策全在 core `PlaybackHudPolicy`（纯函数、可单测），app 层只负责执行；新增 7 项单测。
- 实机（投影 XGIMI_TV，0.9.96）：自动连播全程采样 55 次（跨两次切集），**HUD 与进度条 55 次全部不在场**；
  0.9.95 的对照证据里同一条 `ProgressBar bounds=[96,979][1824,985]` 整条在场。

## 0.9.95 · 切集时画面正中那个转圈没有了

切到下一集时屏幕正中会冒出一个转圈的等待图标，叠在上一集的最后一帧上，看着像卡住了。
那是 Media3 自带的缓冲圈，画在画面正中；切集要重建解码器、重新拉流，必然经过缓冲状态，
它就转在那儿。这一版把它关掉，缓冲的提示改到底部 HUD 的文字上。→ [完整说明](RELEASE_0.9.95.md)

- **关掉系统那个圈**：`PlayerView.setShowBuffering(SHOW_BUFFERING_NEVER)` —— 画面正中不再有任何图标。
  不用 `SHOW_BUFFERING_WHEN_PLAYING`：切集时 `playWhenReady` 就是 true，它照样显示。
- **提示挪到底部 HUD**（`showPlaybackStatus()`）：切集/起播时 HUD 留在屏幕上，
  文字是「正在获取播放地址…」/「正在缓冲…」；播放中遇到抖动进入 `STATE_BUFFERING` 也会亮一下。
- **没有正中图标也不丢反馈**：恢复播放后 HUD 自动收起。
- 单测：`:app:testDebugUnitTest` 全绿；lint：`:app:lintDebug` BUILD SUCCESSFUL（0 error）。

## 0.9.94 · 站方又收紧了签名校验，换上真的 551 Argus / Ladon

上一版改走的那条 GET 路本身是通的，但签名头一直是**占位的** —— `x-ladon`/`x-argus`
只是把时间戳做了 base64，没有跟设备、跟 query 绑定。站方 2026-11-11 收紧校验之后，
这种签名一律被软拦截成 HTTP 200 + 0 字节，电视上表现为「播放失败，已自动重试 3 次」。
这一版把真的 551 Argus / Ladon 签名移植进电视端（纯 Kotlin，不加任何新依赖），取址一次成功。→ [完整说明](RELEASE_0.9.94.md)

- **真签名**：protobuf → Simon（128 位密钥、64 位分组、72 轮）→ AES-CBC；Ladon 34 轮 ARX。
- **签名头只有四个**：`x-ss-req-ticket` / `x-khronos` / `x-ladon` / `x-argus`；无正文所以不带 `Content-Type`/gzip/`x-ss-stub`。
- **query 照抄 App 的编码规则**：`encodeURIComponent` 语义 + 显式转 `!'()`，**`*` 不转义**。
  签名按 query 字节算，多编一个字符就是 HTTP 200 + 0 字节。
- **身份带上 `cdid`**：取址 query 有 `device_id`/`iid`/`cdid` 三个字段，`cdid` 必须与注册 body 里那个相同。
- **tab 取址用独立版本资料**（73932 / 7.3.9.32 + 对应 UA）；老 POST 门那份（71332）原样保留，两条路不混用。
- 探针：`--play=real-drama` 与 `--play=comic-drama` 各 8 集全通过，全部 1080P、实读 1 MB 媒体字节。
- 媒体编码：三个真实 streamUrl 扫 moov，全部 `moov/hvc1/mp4a` 为真（HEVC + AAC，电视能解）。
- 单测：`:core:test` 全绿（396 项）；lint：`:app:lint` BUILD SUCCESSFUL。

## 0.9.93 · 站方把播放地址的接口关了，改走 App 现在用的那条路

投影上放不了，界面上是「播放失败，已自动重试 3 次」。查下来目录、详情、搜索都正常，
Wi-Fi VALIDATED、ping 零丢包，只有取播放地址这一下过不去 —— **站方把取址的 POST 接口关掉了**：
带签名的请求一律回 HTTP 200 + 0 字节，响应头 `server: volc-dcdn`，是软拦截，跟网络和代理都无关。
这一版改走官方 App 自己现在用的那条 GET 路（参数全在 query、body 为空、模型内联在回答里），取址一次成功。→ [完整说明](RELEASE_0.9.93.md)

- **新门优先**：`GET /reading/bookapi/video_tab/multi_video_model/v1/` 答得出来就直接播，一个老门都不问。
- **参数全在 query、body 为空**：少一个参数站方回 `100103 PARAM_INVALID`；六个签名头照旧，body 的 md5 记 16 个零字节。
- **身份是一次性的**：同一个注册身份第二次取流就回 0 字节，所以每一集都要新注册一次身份。
- **老三门退成回退**：新门空答才走「注册身份 → 签名 POST → 公开页」；网络死了/被取消/身份注册不到则不回头。
- **全档 ByteVC2 的集换 codec_type 再要一次备用地址**：只有 `codec_type=3` 给 bytevc1（HEVC），电视才解得了。
- 探针：`--play=real-drama` 与 `--play=comic-drama` 各 8 集全通过，全部 1080P、实读 1 MB 媒体字节。
- 实机（投影 192.168.1.26，Android 8.0）：**《小江神豪》**从第 63 集播到第 67 集 00:11（连播四集全部取址成功）；
  全新一集《觉醒伪神》第 1 集正常播放，进度推进到第 2 集 01:01；无「播放失败/重试」节点。
- 单测：`:core:test` 全绿（396 项）；lint：`:app:lint` BUILD SUCCESSFUL。

## 0.9.92 · 码是活的，但屏幕上那张会自己作废

`Date` 头补上之后 iPhone 能开页面了，用户却报「还是打不开」。查下来网络全程是通的：
同一个地址手机打不开、PC `curl` 拿 200。真凶是**上一张码的过期定时器** ——
换过码之后旧码到点无条件让电视「换一张」，关掉的却是屏幕正显示的那张，用户手里刚扫的当场变死地址。
这一版让过期回调先认身份，只有过期的正是当前这张才允许换码。
顺带撤回上一版「iPhone 入站被路由器隔离」的错误结论：那是手机锁屏省电时采的样。→ [完整说明](RELEASE_0.9.92.md)

- **过期回调认身份**：`PhoneSessionPolicy.expire(candidate){}` —— 别人家的闹钟不许收走你手上的码。
- **旧码提交照样送到**：`deliverPhoneQuery(query, from)` 只在提交的是当前码时才收掉屏幕上的弹窗。
- **换新码仍不关旧会话**：保留宽限期，手机扫到旧码会看到「已失效」那句中文提示。
- 实机（小米电视 192.168.1.25）：连开两次码，两张都返回 200；当前码 `200 OK` + `Date` 头正常；
  iPhone Safari 打开新码正常显示输入页。
- 单测：`:core:test`、`:app:testDebugUnitTest` 全绿；新增「旧码过期不许动当前码」。

## 0.9.91 · iPhone 上打不开的那个网页，根因找到了

iPhone 扫码打开手机输入页一直转圈到超时。根因是**我们发出去的响应里少了一个 `Date` 头** ——
RFC 7231 要求 origin server 必须发它，iOS 的网络库会把缺 `Date` 的响应判成非法，页面根本不显示。
取证办法很干净：在 PC 上起两个只差这一个头的服务，iPhone 下一个能开、一个打不开。
顺手还修了个真 bug：电视一开始播放就把手机输入的会话关了，扫完码还没输剧名码就作废。→ [完整说明](RELEASE_0.9.91.md)

- **补 `Date` 头**：格式按 IMF-fixdate（日子补零）；状态行也从非标准的 `HTTP/1.1 200 Response` 改成标准原因短语。
- **电视开播不再掐会话**：会话的生命周期改跟 App 走，弹窗被收起（关掉 / 退后台 / 开播放 / 换页）一律不碰会话。
- **换新码不急着关旧会话**：服务端本来就有宽限期，手机扫到旧码会看到一句中文提示，而不是对着死地址转圈。
- 实机（小米电视 192.168.1.25，Android 9）：响应头与在 iPhone 上能打开的对照服务逐项一致；
  开码 200 → 关弹窗 200 → 返回 200 → 进详情 200；`POST query=love` 后电视上立刻出结果。
- 单测：`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease` 全绿。
- 已知限制：iPhone 的**入站**被路由器按客户端隔离挡掉了（能访问有线设备上的服务，访问不了无线设备上的）——
  从 Palm 和电视 ping iPhone 都是 `Destination Host Unreachable`，代码侧无解，要从路由器侧解决。
  **（0.9.92 更正：这条判断是错的 —— 那是手机锁屏省电时采的样，手机醒着时电视能 ping 通它、Safari 也能打开新码。）**

## 0.9.90 · 手机输入的二维码不会「悄悄失效」了

二维码开着开着就不好使了：会话只有 5 分钟，手机上打开网页却一直转圈到超时，屏幕上什么线索都不留。
这一版把会话拉长到 30 分钟，过期后电视上自动换一张新码，手机扫到过期的码会看到一句中文提示。
另外 0.9.89 有个修漏的地方：搜索框的按键监听装在了「有搜索结果」的判断之后，刚打开搜索页时右键仍然到不了工具条。→ [完整说明](RELEASE_0.9.90.md)

- **会话 5 分钟 → 30 分钟**：掏手机、开浏览器、输剧名常常正好踩在 5 分钟边上。
- **过期后端口再留 10 分钟宽限期**：手机扫到过期的码拿到的是 HTTP 410 + 中文提示
  （「二维码已失效，请在电视上重新打开「手机输入」。」），而不是对着没人监听的地址转圈到超时。
- **电视上自动换新码**：会话到期就在原位置生成新二维码，用户不用自己回搜索页重新找按钮。
- **补上 0.9.89 的修漏**：搜索框的按键监听装在 `displayed.isEmpty()` 提前 return 之后，
  刚打开搜索页时根本没装上。这一版提到空结果分支之前，右键落点改成候选链。
- 实机（小米电视 192.168.1.25，Android 9）：右键依次走到「搜索」「历史」「手机输入」；
  新会话 GET 200；`POST query=love` 后电视上立刻出结果（已搜索全库 2400 部）；
  前台 / 后台 / 回前台会话均存活。
- 单测：`:core:test` 与 `:app:testDebugUnitTest` 全绿。

## 0.9.89 · 遥控器终于能走到「手机输入」按钮了

上一版把手机输入的会话和手机键盘都修好了，可真机走查时发现按钮根本走不到：焦点停在搜索框上按右键，焦点纹丝不动 —— 搜索框把方向键当成挪光标自己吃掉了。
这一版让搜索框自己接管方向键：右 = 走到工具条第一个按钮，下 = 结果第一条，上 = 回到「搜索」页签。→ [完整说明](RELEASE_0.9.89.md)

- **右键走不到工具条**：`EditText` 把 `DPAD_RIGHT` 当成移动文本光标自己处理掉了，不往外派发 —— 上一版已接管「下」「上」，**「右」漏了**。
  这一版补上：右 = 焦点图算出来的右邻居（算不出就退回「搜索」按钮）。
- **没搜索结果时也走得到**：上一版在没有结果时把按键监听整个撤掉，导致刚打开搜索页时右键同样到不了「手机输入」——
  而这是手机输入唯一的入口。现在只清落点、监听留着，「下」在没有结果时不抢焦点。
- 实机（小米电视 192.168.1.25，Android 9）：右键依次走到「搜索」「历史」「手机输入」，按确认正常弹出二维码弹窗；
  搜索结果页按下键仍落在第一条（0.9.88 行为未退化）。
- 单测：`:app:testDebugUnitTest` 全绿，新增右邻链断言。

## 0.9.88 · 手机上能真正打字了，电视切后台也不再被拒连接

上一版修完搜索页的焦点落点之后，手机输入还有两个问题：手机上打开网页打不了字，提交时电视上还会弹「连接被拒绝」。
这一版把两个根因都挖出来了：网页输入框没声明文字键盘，浏览器拿原生气泡挡在提交前面；电视一退到后台就把手机输入的小服务关掉了，
页面能开、提交却已经没人接。→ [完整说明](RELEASE_0.9.88.md)

- **手机上打不了字**：输入框补齐 `inputmode="text"` / `enterkeyhint="send"` / `autofocus`，
  去掉 `required`（空提交改由服务器回中文提示，不再被浏览器英文原生气泡挡在前面）。
- **提交 ERR_CONNECTION_REFUSED**：`onStop()` 不再关掉手机输入的会话，只收弹窗；回前台再重摆二维码弹窗，
  会话最长 5 分钟。后台发来的搜索词先记着，回前台再搜。没加前台服务、没加开机自启。
- **并入 0.9.87（未发布）**：搜索页工具条往下，焦点一律落在结果列表的第一条，不再按屏幕几何对齐落到中间那列。
  附带修掉「卡片按上出不了结果区」「输入框按上下不动」两个既有缺陷。
- 状态：本地签名包 0.9.87-dbg（9087）已在 Palm 替身机实机验证 —— 退后台后同一 URL 仍能 GET 200；
  端到端提交 `love` 后电视上搜索框出现该词并列出同类推荐（已搜索全库 2906 部）；`tcpdump` 抓到 POST 到达服务端。
- 已知限制：中文拼音上屏受这台 Palm 的 IME 限制没法自动验证（`input text` 不支持中文、ADBKeyboard 在这台 Android 17 上注不进文本），
  需人工在真机键盘上敲一次确认。
## 0.9.86 · 电视端「又播不了」的根因修好了

站方按我们请求里的 `device_level` 决定发什么编码，我们把它写死成了 3，站方就一直发电视解不了的 ByteVC2；
改成 1 之后站方发的是真 HEVC，电视能硬解。附带把「每集注册一次」的取址方式改成「一次注册换一整批剧集」，
根治了另一条导致大面积播放失败的链路。→ [完整说明](RELEASE_0.9.86.md)

- 状态：2026-11-05 正式版已出包并发布，versionCode 9086 / versionName 0.9.86，签名沿用同一张发布证书。
Palm 替身机与投影 XGIMI TV 实机验收通过 ——《悍妇边军第一季》EP1 / EP3 都是真 HEVC（`hvc1,mp4a`），
投影上确认能正常播放。
- 探针端到端复测：真人剧 8/8、漫剧 8/8 全部成功，每集实读 1 MiB 媒体字节，抓容器为 `hvc1` + `mp4a`，
**没有 `bvc2`**（即电视解不了的那种编码不再出现）。

## 0.9.85 · 左右滑不再跟系统返回手势打架

播放页的横滑拖进度跟系统返回手势撞车了：从屏幕边缘起手往里滑，进度拖一半、页面同时又退回上一页。
这一版把系统手势区（屏幕左右边缘）整个让给系统 —— 边缘起手的滑动 App 不接管，系统照常返回；
屏幕中间起手的横滑照旧拖进度。让位与否由系统手势区宽度自动判定（三键导航、电视上宽度为 0，行为与以前一致），
不加设置项。→ [完整说明](RELEASE_0.9.85.md)

- 状态：2026-11-05 正式版已出包，versionCode 9085 / versionName 0.9.85（dex 与 manifest 双回读确认），
签名沿用同一张发布证书，9084 → 9085 覆盖安装成功。Palm 替身机（`192.168.1.30`）实机验收十项全通过：
左右边缘起手进度不动 / 中间横滑 ±76 秒 / 纵滑 −9 档 / 单击切 HUD / 遥控器四项 —— 
逐项证据见 [播放页触控实测记录](../docs/PLAYER_TOUCH_VERIFICATION.md)。
- 遥控器路径**一行没改**（`dispatchKeyEvent` 未动），零回归。

## 0.9.83 · 播放页也能用手点了

播放页加上触控：单击切 HUD、双击播放/暂停、左右拖进度、上下拖系统媒体音量。

- **单击画面** → 显示 / 隐藏 HUD 控制条。
- **双击画面** → 播放 / 暂停。
- **左右拖动** → 跟手拖进度，拖动过程中实时预览目标时间，**松手才真正跳转**（拖到片头 / 片尾会被夹在有效区间内）。
- **上下拖动** → 增减**系统媒体音量**（STREAM_MUSIC），与遥控器音量键一致。
- **遥控器行为不变**：遥控器仍走原有的按键逻辑（确认 / 左右 / 下 / 返回），与触控并存，两条路互不影响。
- 状态：2026-11-04 正式版已出包，versionCode 9083 / versionName 0.9.83（dex 与 manifest 双回读确认），签名沿用同一张发布证书。Palm 替身机（`192.168.1.30`）实机验收五项全通过：单击 / 双击 / 横滑 / 纵滑 / 遥控器照旧 —— 逐项证据见 [播放页触控实测记录](../docs/PLAYER_TOUCH_VERIFICATION.md)。验收包内不含任何埋点、读数条或上报代码，正式包同样干净。
- 触控只在播放页接管，且仅在没有错误面板 / 选集面板时生效；其余页面与遥控器路径一律照旧。

## 0.9.81 · 弹幕读得完、排得开，同轨不再叠字

弹幕的像素速度改成固定，长句自动多飘 2430 毫秒（4 个字 8.108 秒 → 20 个字 10.538 秒，速度相同）；轨道改成尾随入场，同轨两条弹幕相接但不叠字；弹幕铺满全部 7 条可用轨道；密度「多」时字号自动降一档，描边加粗、「淡」档描边抬实、超长弹幕截断。→ [完整说明](RELEASE_0.9.81.md)

- 状态：2026-11-04 **正式版已出包**，versionCode 9081 / versionName 0.9.81（`BuildConfig.java` 与 `output-metadata.json` 双回读确认），签名与已发布包同一张证书（SHA-256 `4f4cf502…853cf08`）。产物 `app/build/outputs/apk/release/app-release.apk`，从干净源码构建、不含任何诊断/探针开关，已在 Palm 替身机上覆盖安装通过（9080 → 9081，收藏/记录/设置全保留）。
- **2026-11-04 实机验收完成**：替身机（`192.168.1.30`）上功能面全过（首页/详情/选集/搜索/收藏/最近观看/播放偏好/弹幕设置面板/版本检查），**弹幕密度「中 / 多」两档的像素差也量到了** —— 字高 24 px → 21 px、轨道间距 38 px → 33 px，与字号 ×0.85 的算式吻合。测完 `am force-stop` 退出，密度档复原为默认「中」。
- **2026-11-03 用户决定：本版暂不发布** —— 实机验收还没做（设备离线），等另行安排时间做完完整验收再连同代码一起发。分支不推、tag 不推、Release 不发。**（2026-11-04 验收已完成；推 tag / 发 Release 待用户拍板。）**
- 密度「多」时字号降到 0.85 倍，**行高跟着变小、自动行数变多**：720p 的自动行数从 7 行变 9 行，弹幕带从屏高 37% 变 41%（1080p：7 行 406 px 变 9 行 441 px）。
- 像素判据（速度一致 / 不叠字 / 铺开）原先是在**离屏渲染**上量的；2026-11-04 已在**实机录屏**上补测了密度档，字高与轨道间距两项都是真机像素。量法与数字见发布说明的「验证记录」。
- **电视端**：2026-11-04 19:44 正式版 9081 已推到投影（XGIMI TV，覆盖前是 0.9.79 / 9079，判据是电视上出现 9081），并已远程拉起 App。**弹幕在电视上的实际观感还没有人看过一眼**（投影没有 adb over network，只能人眼看）。

## 0.9.70 · 站方改了取址规矩，这次换个身份就能拿到全部剧集

站方把播放取址的规矩改了：旧的「带签名 + 现造一个临时身份」不再被接受。0.9.70 改成先用一次匿名设备注册换一个正式身份，再拿这个身份不带签名去取址 —— 整部剧都能取到地址，不再只剩前 3 集。旧签名那条路留作后备。→ [完整说明](RELEASE_0.9.70.md)

- 状态：2026-10-28 按 tag `kotlin-v0.9.70` 由 CI 出包发布，CI 的测试、lint 与签名校验全绿；线上包 versionCode 回读 9070。Palm 手机实机复验 0.9.70 正式包：冷启动进首页 → 点海报 → 连续切集，第 68–73 集全部出首帧，取址全部落在 1080p，零解析失败、零播放失败。**电视上的播放对照数据还没取到** —— 验证时电视（192.168.1.26）不可达。

## 0.9.69 · 备好的那一集，按下播放时不再被自己丢掉

切到「正在准备」的那一集时，已经问好的播放地址不再作废，按播放直接接着用；离开详情页、退后台、内存吃紧时后台准备立刻停下；那 1 MB 预热前缀读过去就释放。→ [完整说明](RELEASE_0.9.69.md)

- 状态：2026-10-27 按 tag `kotlin-v0.9.69` 由 CI 出包发布，CI 的测试、lint 与签名校验全绿；电视上的播放对照数据还没取到。

## 0.9.68 · 播放接口偶尔拒答时，不再冤枉「这部剧只有 3 集」

站方接口空回不再被当成「这一集不存在」，改成换设备身份重新签名再问，最多 6 次、4 秒以内；地址改为 IPv4 优先、IPv6 兜底。→ [完整说明](RELEASE_0.9.68.md)

- 状态：已被 0.9.69 取代。2026-10-27 补推到电视，回读 9068；电视上的播放效果未实测。

## 0.9.64 · 预加载不再等「按播放」那一刻

用户马上要看的那一集，在首页和详情页就备好地址和首包；下一集预取改走同一个热连接池。→ [完整说明](RELEASE_0.9.64.md)

## 0.9.62 · 手机输入不再被「来源不匹配」拦下

页面自己的 `Referrer-Policy: no-referrer` 让 Chrome 把 Origin 抹成 null，服务器比对 null 就拒收；改成 `same-origin`。→ [完整说明](RELEASE_0.9.62.md)

## 0.9.61 · 站上新剧，搜得到

搜索多一条按剧名找的路，新剧输半截词也搜得到；本机索引改成一天重建一次。→ [完整说明](RELEASE_0.9.61.md)

## 0.9.60 · 连不上的时候，不用再等一分钟

取地址的连接超时收紧，断网不再重复问第二遍；自动重试三轮加起来不到半分钟。→ [完整说明](RELEASE_0.9.60.md)

## 0.9.59 · 首页海报不再被压成一条线

首页剧海报恢复成完整竖版；矮屏（720p）顶部大标题收紧，把竖向空间让给海报。→ [完整说明](RELEASE_0.9.59.md)

## 0.9.58 · 切集时不再多盖一层黑幕

播放器自带黑幕改成透明；切集瞬间的黑屏来自解码器重建，这一版没有根治。→ [完整说明](RELEASE_0.9.58.md)

## 0.9.52 · 自动连播不再跟画面抢带宽，长关键词也能搜到

下一集等本集缓冲填到位才动手，且自带期限；超长关键词截到 30 字去问；「暂时不可用」和「用不了」分开说。→ [完整说明](RELEASE_0.9.52.md)

## 0.9.51 · 弹幕的大小和行数可以自己调，搜索也修好了

→ [完整说明](RELEASE_0.9.51.md)

## 0.9.50 · 画面上开始有弹幕了

→ [完整说明](RELEASE_0.9.50.md)

## 0.9.49 · 遥控器的选中按位置算，不再按第几个

→ [完整说明](RELEASE_0.9.49.md)

## 0.9.48 · 首页的页码能跳了

→ [完整说明](RELEASE_0.9.48.md)

## 0.9.47 · 搜索能翻到全部结果了

→ [完整说明](RELEASE_0.9.47.md)

## 0.9.0 · 应用内更新与公开发布渠道

应用内检查更新与下载安装；仓库转为公开。→ [完整说明](RELEASE_0.9.0.md)

## 0.8.0 · 安静连播与竖版海报界面

开播、连播、换集都不再主动弹进度浮层；首页改用完整竖版海报。→ [完整说明](RELEASE_0.8.0.md)

## 0.7.0 · 面向低配电视的性能与交互优化

换集复用播放器；图片与请求可取消；本机查询走内存索引；片尾前预解析下一集。→ [完整说明](RELEASE_0.7.0.md)

## 0.6.0 · 更直观的首页与更快的换集

首页改横向剧架；自动连播时预解析下一集并保留最多 1 MiB 开头数据。→ [完整说明](RELEASE_0.6.0.md)

## 0.5.0

定时停止、手机备份与恢复、全局画面模式、系统媒体控制。→ [完整说明](RELEASE_0.5.0.md)

## 0.4.0

播放故障恢复、播放中选集、首页一键续播、收藏更新提示。→ [完整说明](RELEASE_0.4.0.md)

## 0.3.0

漫剧/短剧类型、倍速、排行榜、跳转集数、手机输入、记录管理。→ [完整说明](RELEASE_0.3.0.md)

---

## 发一个新版本时

1. 建 `kotlin-tv/RELEASE_<版本号>.md`，标题写在第一行，`<!-- notes -->` 块写电视弹窗那句话。**少了这个文件，CI 只会告警并给电视推一句通用说明**，不会中断出包。
2. 本文件顶部加一条（一句话 + 链接），并把它下面那条的「当前线上最新版」挪过来。
3. 推 tag `kotlin-v<版本号>`，CI 会用 `kotlin-tv/RELEASE_<版本号>.md` 作为发布页正文，并从中抽 `notes` 块写进 `update.json`。

发布证书由 `scripts/publish-tv-update.py` 的 `RELEASE_CERT` 在发布时断言，不在文档里维护；换证书会让老用户无法就地升级。
