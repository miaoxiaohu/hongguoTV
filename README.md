# hongguoTV

当前分支提供 **Kotlin 原生独立 APK**：安装后联网即可使用，无需 Node / Docker。最低 Android 8.0，电视遥控器操作。

原生工程位于 `kotlin-tv/`，包名 `com.hongguotv.nativeapp`，可与旧版并存。

---

## ⚠️ 0.8.0 及更早版本的播放故障（已在 0.9.3 修复）

红果服务端改了接口，0.8.0 及更早版本**无法播放第 4 集及以后的任何一集**（前三集来自另一个已降级的网页来源，只到 360p）。从 0.9.3 起恢复全集 1080p HEVC，当前版本不受影响。

真正的原因不是签名接口整体被封，而是**调用方用错了端点名**：代码打的是
`novel/player/multi_video_model/v1/`，该路径服务端已停止服务（对所有 host 和 payload 一律返回
`Code 110001` 或 0 字节空包）。仍然可用的是**没有 `multi_` 前缀**的
`novel/player/video_model/v1/`，且参数必须是顶层的 `video_id` 字符串。

另有一个易被误判的坑：同一时期写死的设备指纹（`iid` / `device_id`）被服务端静默拉黑，
表现为 **HTTP 200 + 0 字节空包**，不报任何错误码，从外面看与「接口整体挂了」完全一样。
0.9.3 起每次签名生成新的随机设备身份。

## 当前可用版本

| 版本 | 内容 |
|---|---|
| **kotlin-v1.0.6** | 最新出包，已发布（`versionCode 1000006`）。搜索结果新增同系列多季剧「保序聚集 + 季号升序」排列（第 1 季到最新季连续展示，跨剧不打乱相关度、搜具体季号保持目标季置顶），并补齐「同系列剧」同季号稳定次序 |
| kotlin-v1.0.5 | 已发布（`versionCode 1000005`）。搜索链路稳定性加固：App v5 搜索补齐匿名身份软封时的冷却换号重试、细化搜索短缓存键消除跨分类与超长词串缓存、官网联想接口偶发 503 自动退避重试一次 |
| kotlin-v1.0.4 | 已发布（`versionCode 1000004`）。搜索与「同系列剧」切换为优先走 App v5 签名剧集接口 `/reading/bookapi/search/tab/v/`（每页 20 部剧、游标稳定翻页），修复官网 `/api/search/result` 接入风控校验后高频 HTTP 444 导致搜索退化为 10 条结果的问题，官网保留降级兜底 |
| kotlin-v1.0.3 | 已发布（`versionCode 1000003`）。修复多季剧搜索结果（如「凡人葫芦」「凡人仙葫」）与详情页「同系列剧」季数不全的问题：站方搜索按需多页拉取并缓存翻页，补全省略「第」与后置括号别名的季号解析，并合并本机索引查同系列剧 |
| kotlin-v1.0.2 | 已发布（`versionCode 1000002`）。适配站方 2026-11-27 官网详情页 `vid_list` 混淆改动（改走 App 目录接口 `/reading/bookapi/directory/all_items/v/` 拉取全集纯数字分集 ID，恢复 1080P 全集播放） |
| kotlin-v1.0.1 | 已发布（`versionCode 1000001`）。全量稳定性与边界缺陷修复：补齐 1.0.0 协议档案的严格校验与单次请求快照一致；修复全库索引期间退出崩溃、手机会话/弹幕客户端/选集面板泄漏、Chromium/iOS 备份导入失败、切清晰度命中旧缓存、断网或取消误触发换号兜底等 15 项问题 |
| kotlin-v1.0.0 | 已发布（`versionCode 1000000`）。把取址协议中站方会改的数据（medusa 字段表、magic/sbox、门地址、设备档案）抽成仓库根 `playback-profile.json`，端上启动时远端拉取覆盖内置默认，后续站方改字段集无需发版 |
| kotlin-v0.9.98 – 0.9.103 | 已发布。接入站方现行 v5 取址协议与 medusa 明文字段集，补齐 tab 门 v5 签名、空答换号冷却，并修复小米电视在线升级签名误拦 |
| kotlin-v0.9.83 | 已发布。播放页新增触控手势（单击 HUD、双击播/停、左右拖进度、上下调音量），遥控器行为不变 |
| kotlin-v0.9.81 | 已发布。弹幕排版重构：固定像素速度、尾随入场不再叠字、轨道轮转铺满、高密度自动降字号 |
| kotlin-v0.9.70 | 已发布。适配站方匿名设备注册与取址三道门降级 |
| kotlin-v0.9.64 | 已发布。预加载提前到详情页与首页续播，冷启动降到 1.6 秒左右 |

完整版本历史见 [kotlin-tv/CHANGELOG.md](kotlin-tv/CHANGELOG.md)。

下载：**[最新发布页](https://github.com/miaoxiaohu/hongguoTV/releases/latest)**（每个 release 都带 APK、源码 ZIP、`update.json` 和 `SHA256SUMS`）

（`kotlin-v0.9.4` 已删除：那一版的「同系列剧」按钮放在独立区块里，不在任何焦点链上，遥控器走不到。）

（`kotlin-v0.9.59` 从未公开发布：那一版只有首页海报的修复，合并进来后跟 0.9.60 的连接修复一起出了 0.9.60。）

版本号由 `kotlin-vX.Y.Z` tag 派生，`versionCode = major×1000000 + minor×1000 + patch`。0.9.14 起按此派生（0.9.46 → 9046）；0.9.9 及更早用的是旧的一串连号（0.9.9 → 18），其中 0.9.3 和 0.9.5 没有 `update.json` 附件。发版与自动更新的完整说明见 [自动更新与发布链路](kotlin-tv/AUTO_UPDATES.md)。

### 安装注意

各版本使用**同一套本地自签证书**（SHA-256 `4f4cf502…`），互相之间可直接覆盖安装，收藏和观看记录保留。
但它与官方红果、网上其它修改版**证书不同**，装本仓库的包必须**先卸载**电视上已有的其它签名版本。

## 「同系列剧」是怎么实现的

官方 App 有这个 tab，但**服务端没有任何端点暴露这层关系** —— `/novel/series/`、`/novel/bookapi/series_*`
全部 404，官网详情页也没有 series 字段，参考 APK 的 DEX 里连 `season` 字符串都没有。
每一季本质上就是独立的 `series_id`，区别只在标题里的季号。

因此采用的做法：剥掉当前剧名的季号得到基名 → 搜索基名 → 只保留标题去掉季号后**完全相同**的条目。
刻意不做模糊匹配：「变废为宝…」和「捡废为宝…」都有第二季，但它们是两部不同的剧。

季号支持阿拉伯数字、中文数字和全角/半角/方头括号，覆盖「第七季」「（第二季）」「第一百零二季」等写法；
无季号者视为第一季。查询按需触发 —— 进详情页才发请求，**结果不缓存**，每次都重新查一遍：不缓存是为了避免进别的剧再回来时看到的是上次那份快照。

## 应用内更新的状态

0.9.0 起应用内就带了「检查更新」功能，`AppUpdates.REPOSITORY` 从 0.9.6 起指向本仓库
`miaoxiaohu/hongguoTV`。**这条通道此前一直是不通的**，2026-10-16 起本仓库已从私有改为公开，
电视端才能匿名拉到更新元数据：

- 根因不是地址写错，而是**仓库私有**。GitHub 对私有仓库的 release 附件对未登录请求一律返回
  **404**，而电视上的应用不带任何 GitHub 凭据，所以 `releases/latest/download/update.json`
  永远拿不到。0.9.6 的「修自动更新通道」只改了地址，没解决可见性。
- 转公开后实测：`update.json` 与 APK 附件匿名访问均返回 200，且线上 manifest 逐条通过
  `AppUpdates.parse()` 的格式断言。**从 GitHub 下载安装的用户，现在可以正常收到更新提示。**
- **CI 发布链路已启用**：`kotlin-v0.9.43` 起的 release 由 GitHub Actions 打 tag 后自动签名构建并上传，
  每个都带 APK、源码 ZIP、`update.json` 和 `SHA256SUMS` 四个附件（此前是手工上传的）。
  双仓库同步模式（`N3urda/hongguoTV-updates`）已停用，脚本也加了护栏，不再是发布路径。

⚠️ **版本号已于 2026-10-17 统一**：tag `kotlin-vX.Y.Z` 里的版本号就是 `versionName`，
`versionCode` 由它派生（`major×1000000 + minor×1000 + patch`，例：`0.9.10` → `9010`），
任何环节都不手填数字。本地默认构建为 `0.0.0-dev` / versionCode 1，**故意压到低于任何已发布版本**——
`AppUpdates.kt:16` 按 versionCode 严格递增比较，如果本地默认值填成看似合理的数字，
电视装了本地包后会判定「已是最新」，从此再也不提示更新。

发版方式见 [自动更新与发布链路](kotlin-tv/AUTO_UPDATES.md)：
`git tag kotlin-v0.9.10 && git push origin main kotlin-v0.9.10`，由 `.github/workflows/release.yml`
完成测试、签名构建与发布。

另需注意：如果把仓库改回私有，通道会立刻重新失效。

以下为保留的 React Native 版说明。

---

用于自家电视的非官方红果短剧客户端。首版采用 **React Native TV + TypeScript**，最低 Android 8.0（API 26）。电视负责界面和播放，独立 Node 服务负责内容接入与媒体分段处理，便于后续其他平台复用。

**下载：[v0.1.1 APK、源码及 Docker 部署包](https://github.com/N3urda/hongguoTV/releases/tag/v0.1.1)** · [Docker 部署指南](docs/DOCKER.md)

## 当前功能

- 推荐、关键词搜索、分页、详情和选集。
- 遥控器焦点、方向键、确定键和返回键操作。
- 原比例播放、暂停、前后跳转、上下集及自动连播。
- 本地收藏、最近观看、断点续播。
- 服务地址 / 可选访问口令设置，连接检测及播放失败重试。

v0.1.1 改善 TV 焦点滚动、返回恢复、遥控器播放按键、安全边距与选集分组，见 [本版交付说明](docs/RELEASE_0.1.1.md)。Android 8.0 的最低版本配置不等于目标电视已经验收；Apple TV 工程骨架保留，移动端和 Web 还未交付。

## 在电视上使用

1. 在电脑或 NAS 安装 Node.js 22 或更新版本，在本目录运行：

   ```sh
   npm ci
   # 对外监听必须带口令：不设 BRIDGE_TOKEN 时服务拒绝启动
   BRIDGE_TOKEN=你的口令 npm run bridge -- --lan
   ```

2. 从 Release 下载 APK，拷贝到电视安装。本地构建产物为 `outputs/hongguotv-0.1.1-android8.apk`，也可以通过已连接的 ADB 安装：

   ```sh
   adb install -r outputs/hongguotv-0.1.1-android8.apk
   ```

3. 电视和服务所在设备连接同一家庭网络。在应用「设置」中输入启动日志显示的 `http://电脑局域网IP:8787`，选择「连接并保存」。电视上不能把 `127.0.0.1` 当成电脑地址。
4. 进入推荐或搜索，打开剧集开始播放。观看期间内容服务需保持运行，电脑不能休眠。

首次启动默认没有内容服务地址，也不会用测试数据冒充真实内容。「测试播放器」仅播放明确标注的 Big Buck Bunny 公开样片。

服务默认仅监听 `127.0.0.1`；`--lan` 显式开放家庭网络访问，**此时必须设置 `BRIDGE_TOKEN`**：服务在本机完成 CENC 密钥派生并返回已解密的 MP4，没有口令的开放监听等于把整站内容开放给同网段任意主机，所以监听地址不是回环地址而口令为空时服务拒绝启动。电视端要填入相同口令。此服务按家庭网络使用设计，未实现公网部署所需的完整访问控制。手机 / 浏览器不要假定可直接使用原生端的媒体和请求头配置。

## 独立服务部署

只部署服务时不需要安装 React Native 依赖：

```sh
npm ci --prefix server
BRIDGE_TOKEN=你的口令 node server/index.mjs --lan
```

电脑 / NAS 可使用 Docker，从源码或 Release 的 Docker 部署包根目录执行：

```sh
cp .env.example .env
docker compose --env-file .env -f server/compose.yaml up -d --build
```

也提供 `ghcr.io/n3urda/hongguotv-bridge:0.1.1` 的 AMD64 / ARM64 镜像，以及根目录的镜像部署 Compose；私有镜像登录、更新和排查见 [Docker 部署指南](docs/DOCKER.md)。服务参数为 `BRIDGE_HOST`、`PORT`、`BRIDGE_TOKEN`；Node 进程不会自动读取 `.env`，应由 shell 或部署工具传入环境变量。

> ⚠️ **Node 内容服务的播放取址已失效**（2026-11-06 实测）：站方自 2026-11-02 起重新要求签名，
> 而本服务用写死的设备身份 + 纯 JS 签名请求，站方一律回「未知异常」。
> 首页 / 搜索 / 详情仍可用，只有 `/api/episodes/:id/play|stream` 这一段坏了。
> **当前交付形态是 Kotlin 独立版（`kotlin-tv/`），不依赖这个服务**，见 [原生版说明](kotlin-tv/README.md)。

## 开发与验证

**当前交付的是 Kotlin 原生独立版**（`kotlin-tv/`）。构建它需要 JDK 17、Android SDK Platform 36 / Build Tools 36.0.0：

```sh
# JVM 单元测试 + Android lint + 可安装的 debug APK
./kotlin-tv/gradlew -p kotlin-tv :core:test :app:lintDebug :app:assembleDebug
adb install -r kotlin-tv/app/build/outputs/apk/debug/app-debug.apk
```

正式签名包走 `scripts/build-kotlin.sh`，版本号由 `kotlin-vX.Y.Z` tag 派生。构建、签名、覆盖安装和
应用内更新的完整说明见 [原生版说明](kotlin-tv/README.md) 与 [自动更新与发布链路](kotlin-tv/AUTO_UPDATES.md)。

**以下是保留的 React Native 版与 Node 内容服务** —— 只有仍按旧方式部署的人才需要：

```sh
npm ci
npm run typecheck
npm test
npm run bridge
# 另一个终端：访问真实平台，结果写入 outputs/probe.json
npm run probe
# 需要 JDK 17、Android SDK 36、Build Tools 36.0.0、NDK 27.1.12297006
npm run build:android
```

`build:android` 生成包含 JavaScript 的 release APK，运行时不需要 Metro。首版使用本地开发签名供自用安装；签名文件被 Git 忽略，换机器构建需保留同一密钥才能直接覆盖已有安装。对外发布前应配置自己的正式签名。

服务 API 与部署边界见 [接口说明](docs/API.md)。

## 项目资料

- [v0.1.1 交付与验收](docs/RELEASE_0.1.1.md)
- [首版交付与验收](docs/FIRST_RELEASE.md)
- [Docker 部署](docs/DOCKER.md)
- [项目状态](docs/PROJECT_STATUS.md)
- [React Native 与多平台架构](docs/ARCHITECTURE.md)
- [接口研究](docs/research/2026-09-21-hongguo-open-source.md)
- [站方搜索接口实测](docs/research/2026-10-23-hongguo-search-api.md)
- [站方取址接口实测（注册身份 + 无签名）](docs/research/2026-10-28-hongguo-playback-endpoint.md)

## 来源与许可证

项目与红果官方无关联。内容接口为非官方实现，平台变化可能导致失效；错误会明确显示，不会替换为虚假内容。

Node 服务使用固定提交的 `drpys` 源，保留原文件、GPL-3.0 许可证和来源记录，见 [第三方说明](server/vendor/NOTICE.md)。Android / tvOS 工程骨架源于 MIT 许可的 RN TV 模板。本项目代码按 [GPL-3.0](LICENSE) 提供，第三方部分保留各自许可。
