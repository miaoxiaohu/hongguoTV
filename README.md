# hongguoTV（红果TV+）

面向 Android TV 的非官方红果短剧 **Kotlin 原生独立客户端**（Android 原生 View + Media3）。安装单个 APK、联网即可使用，**无需部署 Node / Docker，也无需填写服务器地址**。

**[下载最新正式版 APK (`kotlin-v1.1.5`)](https://github.com/miaoxiaohu/hongguoTV/releases/latest)** · [完整更新日志](kotlin-tv/CHANGELOG.md) · [原生版详细说明](kotlin-tv/README.md) · [自动更新与发版链路](kotlin-tv/AUTO_UPDATES.md)

## 核心特性

- **单包直连，零后端依赖**：纯 Kotlin 原生实现（源码位于 `kotlin-tv/`），不含 JNI 库，兼容 ARM32 / ARM64 / x86 / x86_64，最低 **Android 8.0（API 26）**。
- **全品类与 1080P 播放**：覆盖真人剧、漫剧（含 AI 漫剧）分类与热播榜，支持全集 1080P 播放、断点续播、自动连播与下一集预加载。
- **稳定搜索与多季顺排**：优先直连 App v5 签名剧集搜索接口并结合本机全库索引，支持游标翻页与纠偏搜索；多季剧自动按第 1 季到最新季升序排列，详情页支持「同系列剧」一键切换各季。
- **遥控器 + 触控双支持**：完整的电视遥控器焦点导航，播放页同时支持单击 HUD、双击播/停、左右拖进度与上下调音量。
- **弹幕与实用工具**：支持弹幕开关与高密度自动排版、本机收藏/历史记录、手机扫码局域网搜剧及本机数据备份导入导出。
- **在线更新与协议热更新**：应用内支持「检查更新」直接拉取 GitHub Release 升级；取址协议易变数据外置至 [`playback-profile.json`](playback-profile.json)，启动自动拉取更新。

## 安装与升级

1. 前往 **[最新发布页](https://github.com/miaoxiaohu/hongguoTV/releases/latest)** 下载 `hongguotv-kotlin-*-android8.apk`（每个正式版本均由 GitHub Actions 自动签名构建，附带 APK、源码 ZIP、`update.json` 与 `SHA256SUMS`）。
2. 通过 U 盘、局域网传输或 ADB 安装到电视：
   ```sh
   adb install -r hongguotv-kotlin-1.1.5-android8.apk
   ```

**安装注意：**
- **包名共存**：包名为 `com.hongguotv.nativeapp`（应用名「红果TV+」），与旧版 React Native 端（`com.hongguotv`）不同，可在同一台电视上共存。
- **覆盖升级**：本仓库所有正式版本均使用同一套发布签名（SHA-256 `4f4cf502…`），版本间可直接覆盖安装并保留本机收藏、观看记录与设置。若电视上安装过官方红果或其他渠道修改版，需先卸载再安装。

## 近期版本

| 版本 | 说明 |
| :--- | :--- |
| **kotlin-v1.1.5** | 电视端播放链路稳定性与体验全面优化：CDN 备链无缝切换与分片自愈、过期 URL 自动刷新、全档位清晰度本地秒切与防降清空转、修复遥控器重连黑屏重播与取址竞态，并优化缓冲、片尾预取与解密热路径 |
| kotlin-v1.1.4 | 修复进剧详情页高频返回官网反爬挑战页导致停在「正在加载剧集」需手动重试的问题（新增挑战页自动清池重试 + App 目录接口详情回落，修复加载提示残留） |
| kotlin-v1.1.3 | 接入站方同系列分组 ID（`series_group_id` / `album_id`），修复中途改名前缀或带篇名副标题的多季剧（如《大明第一公，李景隆的别样人生》全 11 季）同系列剧漏季与搜索拆散；含播放空集防御与动态降清加固 |
| kotlin-v1.1.2 | 修复 Android ICU 正则不支持 `\p{IsHan}` 导致的电视端启动闪退问题（改用显式汉字区间 `\u4E00-\u9FFF\u3400-\u4DBF`） |
| kotlin-v1.1.1 | 恢复 1.0.8 经典界面，移植上游 0.16.36 分集解码失败自动降清续播（#213）与虚标高清片源按编码短边封顶（#206） |
| kotlin-v1.0.8 | 季号与基础剧名解析支持末尾裸数字、括号数字与「第N部」（附防误判约束），修复如《天道余途：苍途问道》等剧「同系列剧」漏显与搜索乱序 |
| kotlin-v1.0.7 | App v5 搜索结果按 `video_category_type` / `ai_usage_type` 精准区分真人剧与漫剧/AI 漫剧，修复漫剧搜索混入真人剧的问题 |
| kotlin-v1.0.6 | 搜索结果新增多季剧「保序聚集 + 季号升序」排列（第 1 季到最新季连续展示，搜具体季号保持目标季置顶），补齐「同系列剧」同季号稳定次序 |
| kotlin-v1.0.5 | 搜索链路加固：App v5 搜索补齐匿名身份软封冷却换号重试、细化短缓存键隔离、官网联想接口 503 自动退避重试 |
| kotlin-v1.0.4 | 搜索与「同系列剧」切换为优先走 App v5 签名剧集接口（每页 20 部剧、游标翻页），修复官网风控导致结果退化为 10 条的问题 |
| kotlin-v1.0.3 | 多季剧按需多页搜索与缓存翻页，补全省略「第」与后置括号别名季号解析，合并本机索引查「同系列剧」 |
| kotlin-v1.0.2 | 适配官网详情页分集 ID 混淆，自动回落 App 目录接口拉取全集纯数字分集 ID，恢复全集 1080P 播放 |
| kotlin-v1.0.1 | 全量稳定性与边界缺陷修复（协议档案校验、单次请求快照、资源泄漏、局域网备份兼容等 15 项） |
| kotlin-v1.0.0 | 取址协议易变数据外置至 [`playback-profile.json`](playback-profile.json)，支持端上远端拉取热更新 |

完整版本记录（含 `0.9.x` 历史里程碑）见 [kotlin-tv/CHANGELOG.md](kotlin-tv/CHANGELOG.md)。

## 本地构建与验证

构建环境需要 **JDK 17**、**Android SDK Platform 36** / **Build Tools 36.0.0**：

```sh
# JVM 单元测试 + Android 单元测试 + Lint + Debug APK
./kotlin-tv/gradlew -p kotlin-tv :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

# 通过 ADB 安装到电视
adb install -r kotlin-tv/app/build/outputs/apk/debug/app-debug.apk
```

- **版本号与发版**：正式版版本号由 `kotlin-vX.Y.Z` 标签自动派生（`versionCode = major×1000000 + minor×1000 + patch`）；本地默认构建固定为 `0.0.0-dev`（`versionCode 1`），避免覆盖应用内更新检测。推送 `kotlin-v*` 标签后由 `.github/workflows/release.yml` 自动完成测试、签名构建与发布，详见 [自动更新与发布链路](kotlin-tv/AUTO_UPDATES.md)。

## 技术文档与研究资料

- [原生版详细说明](kotlin-tv/README.md) · [完整更新日志](kotlin-tv/CHANGELOG.md) · [自动更新与发布链路](kotlin-tv/AUTO_UPDATES.md)
- [协议外置档案 `playback-profile.json`](playback-profile.json)
- [站方取址接口实测](docs/research/2026-10-28-hongguo-playback-endpoint.md) · [站方搜索接口实测](docs/research/2026-10-23-hongguo-search-api.md) · [早期接口研究](docs/research/2026-09-21-hongguo-open-source.md)
- [架构说明](docs/ARCHITECTURE.md) · [项目状态](docs/PROJECT_STATUS.md)

<details>
<summary>历史归档：旧版 React Native 端与独立 Node / Docker 服务说明（已停止维护）</summary>

> ⚠️ **Node 内容服务的播放取址已失效**：站方自 2026-11-02 起调整签名校验，旧版 Node 服务的 `/api/episodes/:id/play|stream` 播放取址已不可用。当前交付形态为上方介绍的 **Kotlin 原生独立版（`kotlin-tv/`）**，不再依赖 Node / Docker。

早期版本采用 **React Native TV + TypeScript**（电视端）+ **独立 Node 服务**（内容接入与分段处理），最低 Android 8.0（API 26）：

- 旧版交付与部署资料：[v0.1.1 交付说明](docs/RELEASE_0.1.1.md) · [首版交付说明](docs/FIRST_RELEASE.md) · [Docker 部署指南](docs/DOCKER.md) · [旧版服务 API 说明](docs/API.md)
- 仅运行旧版 Node 服务：
  ```sh
  npm ci --prefix server
  # 对外监听家庭网络时必须设置口令
  BRIDGE_TOKEN=你的口令 node server/index.mjs --lan
  ```
- Docker Compose 部署：
  ```sh
  cp .env.example .env
  docker compose --env-file .env -f server/compose.yaml up -d --build
  ```
- 本地 RN 开发验证：
  ```sh
  npm ci && npm run typecheck && npm test
  ```

</details>

## 免责声明与许可证

- 本项目与红果官方无任何关联。内容接口均为非官方实现，站方接口调整可能导致功能暂时异常；异常时会直接提示错误，不会替换为虚假内容。
- 本项目代码基于 **[GPL-3.0](LICENSE)** 协议开源；历史 Node 服务引用的第三方源及 Android / tvOS 工程骨架保留各自原始许可，详见 [第三方说明](server/vendor/NOTICE.md)。
