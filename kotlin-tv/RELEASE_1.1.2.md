# Kotlin 1.1.2：修复 Android 真机正则 `\p{IsHan}` 导致启动闪退

<!-- notes -->
紧急修复安装后在电视端启动即闪退的问题：将季号正则中 Android ICU 不支持的 `\p{IsHan}` 替换为全平台兼容的显式汉字区间 `\u4E00-\u9FFF\u3400-\u4DBF`。
<!-- /notes -->

最低 Android 8.0 / API 26，versionCode 1001002。单 APK，安装后联网使用，无需额外服务。
沿用发布签名，可直接覆盖安装 1.1.1 及更早版本并保留本机收藏、观看记录和设置。

## 问题根因

- `1.0.8` 引入的末尾裸数字季号正则 `SEASON_MARK_TRAILING_NUM` 使用了 Java 桌面 JVM 风格的 Unicode 脚本写法 `\p{IsHan}`。
- 该写法在桌面 JVM 单元测试中可以通过，但在 Android 真机的 ICU 正则引擎（`Pattern.compileImpl`）中会直接抛出 `PatternSyntaxException: U_ILLEGAL_ARGUMENT_ERROR`，导致 `ContentRepositoryKt` 静态初始化失败并引发应用启动闪退。

## 修复内容

- **`ContentRepository.kt`**：将 `SEASON_MARK_TRAILING_NUM` 中的 `\p{IsHan}` 改为显式汉字区间 `\u4E00-\u9FFF\u3400-\u4DBF`，并全仓排查确认无其他不兼容的 `\p{Is...}` 正则写法。

## 验证

- 全量校验：`:core:test`、`:app:testDebugUnitTest`、`:app:lintRelease`、`:app:compileReleaseKotlin` 全部通过。