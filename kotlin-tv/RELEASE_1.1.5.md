# Kotlin 1.1.5：电视端播放链路稳定性与体验全面优化

<!-- notes -->
全面优化电视端播放稳定性、起播速度与切集体验：新增 CDN 备用链无缝切换与分片瞬断自愈、失效地址自动清缓存刷新、全档位清晰度本地秒切与单档降清防空转、修复遥控器重连误触发黑屏重播及多处取址并发竞态，并优化缓冲策略、片尾预取与 AES-CTR 解密热路径。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1001005。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可直接覆盖安装 1.1.4 及更早版本并保留本机收藏、观看记录和设置。

## 优化内容

- **CDN 备链容灾、分片瞬断自愈与过期地址刷新（`ContentRepository.kt` / `RemoteVideo.kt` / `MainActivity.kt`）**：
  - `StreamInfo` 保留站方下发的 `backup_url`；`RemoteVideo` 细分 HTTP 状态码（`StreamHttpStatusException`）与资源变化（`StreamResourceChangedException`），单分片遇瞬断/5xx/超时或主链 403/410 时优先无缝切换 `backupUrl`（严校总长一致），无备链时自动短重试 1 次，避免单个分片抖动就黑屏重建播放器。
  - `ProgressiveMediaSource` 配置自定义 `LoadErrorHandlingPolicy`，对 401/403/404/410、资源变化、试看片段立刻跳过 Media3 约 6 秒原地无效重试；自动恢复与「立即重试」前按集调用 `invalidateAddress(id)` 刷新地址（不动共享注册身份与 30 秒换号冷却）。
- **取址并发竞态修复与弱网快速止损（`ContentRepository.kt` / `NetworkFailure.kt`）**：
  - 修复取消后台预加载注册误记入 5 秒注册失败退避窗口的问题；`streamDoors` 同轮透传同一身份给 v5 与 tab 门，换号加入旧身份 CAS 防止多线程踩踏误删好号。
  - `isNetworkFailure()` 补齐 `SocketException`、`EOFException`、`SSLException`、`StreamResetException`、`ConnectionShutdownException`（排除已取消异常，保持 HTTP 502/503 不误判降级）；`v5VideoModel` 与 `tabVideoModelOnce` 遇 `fallbackCannotHelp` 立即早停，`tabVideoModelOnce` 优先用现行 v5 签名扫完所有域再试旧兜底。
- **全档位清晰度缓存与防降清空转（`ContentRepository.kt` / `MainActivity.kt`）**：
  - `addressCache` 改为按 `episodeId` 存储全档位清晰度的 LRU 缓存（防时钟回拨并兼容 URL 过期时间收紧），手动切画质与自动降清 0ms 本地筛选；新增 `nextLowerQuality()` 与 `excludeUrls`，杜绝单档/缺档资源反复降清选回同一条坏流。
- **电视端播放中断与恢复边界修复（`MainActivity.kt`）**：
  - `onConfigurationChanged` 仅在窗口宽高或方向真正变化时重建，彻底避免蓝牙遥控器休眠重连或外设插拔导致看剧突然黑屏重载。
  - 收窄解码失败判定范围，避免容器解析脏块（3001/3002）误触发降清，并将解析脏块与 AudioTrack 异常（5000..5999）纳入自动恢复；出错时先收起打开中的选集面板；自动恢复倒计时改用单调绝对截止时间，并修复半透明弹窗 `onPause`→`onResume` 后自动恢复停摆的问题。
- **起播提速与低配电视防卡顿（`RemoteVideo.kt` / `MediaCrypto.kt` / `PrefetchPolicy.kt` / `MainActivity.kt`）**：
  - `moov > 256 KiB` 时保留补拉头部到 `prefix`，消除首播与预热重复拉取。
  - `MediaCrypto.decrypt()` 单次调用内复用 `Cipher`、`SecretKeySpec` 与临时缓冲，并以纯字节 128 位进位替代逐样本 `BigInteger`，显著降低低端电视解密 CPU 与 GC 抖动。
  - `DefaultLoadControl` 开启 `prioritizeTimeOverSizeThresholds(true)`、低内存自适应缓冲上限（24MB/12MB）与回退缓冲（15s/5s），将 `rebuffer` 门槛调至 3 秒；`PrefetchPolicy` 放行已缓冲到片尾的剧集，修复高码率 1080P 与片尾续播不触发下一集预取的问题；命中已预热流直接主线程绑定免绕 `io` 线程；OkHttp 连接池扩容至 16 并开启 30 秒 HTTP/2 `pingInterval`。

## 验证

- 回归单测：新增 [PlaybackResilienceTest.kt](core/src/test/kotlin/com/hongguotv/core/PlaybackResilienceTest.kt) 并补充 `RemoteVideoRangeTest`、`MediaCryptoTest`、`NetworkFailureTest`、`LowEndPlaybackTest`。
- 全量校验：`:core:test`（475 项）、`:app:testDebugUnitTest`（60 项）、`:app:lintRelease`、`:app:assembleRelease` 全部通过。
- 探针端到端实测：`real-drama` **8/8**、`comic-drama` **8/8** 全部 1080P 且每集实读 1 MB 通过。
