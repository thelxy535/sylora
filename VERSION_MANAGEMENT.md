# 版本管理与发布检查表

| 要确认什么 | 以哪里为准 |
| --- | --- |
| 源码计划构建的版本号 | [`appVersionName`](app/build.gradle.kts)；Android `versionCode` 由它推导 |
| 用户可见的版本变化 | [更新日志](CHANGELOG.md)：先记「尚未发布」，发版时转入对应版本 |
| 已公开的安装包、校验值和发布状态 | [GitHub Releases](https://github.com/thelxy535/sylora/releases) 对应标签及附件 |
| 项目简介与安装入口 | [仓库首页](README.md)：使用固定的 Releases 入口，不逐版维护版本号或 APK 直链 |

## 版本、标签和覆盖升级

- `appVersionName` 使用 `X.Y.Z`；测试版可加 `-alpha.N`、`-beta.N` 或 `-rc.N`。主版本用于重大变化，次版本用于新增功能，修订版本用于兼容性与修复。
- `versionCode = X × 10000 + Y × 100 + Z`，不手填。仅修改测试版后缀不会提高 `versionCode`。如果希望应用内更新识别为新版，必须保证 **`versionCode` 高于上一份公开包**。
- 用 `v<appVersionName>` 作为公开版本标签，构建与发布提交应一致。历史 `preview-*` 标签也能触发工作流，但不被应用内更新识别。带预发布后缀的版本在 GitHub 标记为 **Pre-release**。
- 签名包 ID 为 `com.companion.cc`，Debug 包为 `com.companion.cc.debug`。后续签名包请继续用同一发行证书；不要用 Debug 包替代签名包。升级前建议备份，迁移步骤见[使用指南](docs/USER_GUIDE.md#安装升级与迁移)。

## 发布前检查

1. **整理变更。** 用户可见的变化先加入[「尚未发布」](CHANGELOG.md#尚未发布)。用「新增／改进／修复／升级须知」分组，写清过去怎样、现在怎样、从哪里进入；空分组省略。测试通过不等于已经发布。
2. **确定本次范围。** 修改 `appVersionName`，核对推导出的 `versionCode`。把本版实际交付的条目移到「已发布」顶部（标题 `### X.Y.Z[-beta.N]（versionCode: …）`），补发行链接；未交付的内容留在「尚未发布」。用[发行说明模板](docs/RELEASE_NOTES_TEMPLATE.md)准备一份面向用户的摘要。
3. **验证构建和迁移。** 运行 `:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`，按[测试指南](TESTING_GUIDE.md)回归本版涉及的页面与设备行为。若修改数据库，提交相应 Room schema、迁移代码及注册，并验证上一公开版覆盖安装后本地数据完整。未做的验证不写成已通过。
4. **检查签名配置和提交。** Actions 需要 `SYLORA_KEYSTORE_BASE64`、`SYLORA_STORE_PASSWORD`、`SYLORA_KEY_ALIAS`、`SYLORA_KEY_PASSWORD` 四个 Secrets，以及变量 `SYLORA_CERT_SHA256`（证书 SHA-256，64 位十六进制，不带冒号）。保留离线签名备份。确认没有提交密钥、数据库、日志、本地 APK 或其他无关产物。
5. **发布标签并确认产物。** 在实际通过验证的提交上创建 `v<appVersionName>` 标签并推送；等待 [Android 工作流](https://github.com/thelxy535/sylora/actions/workflows/android.yml)发布 `-android-release.apk` 和同名 `.sha256`，不要把自动生成的提交列表当成发行说明。

## 发布后复核

- 在 GitHub Release 补上本版用户说明；确认标题、Pre-release 标记和版本号正确。
- 从公开发行页重新下载 APK 和 `.sha256`，验证摘要、包名、版本号、签名及本次新增内容；检查更新日志中的发行链接。首页仍指向固定入口，仅在长期产品描述或系统要求变化时更新。
- **原则上发新版，不用旧标签冒充新构建。** 若必须同版本补包，不移动旧标签；在该版本的更新日志和发行页保留首发记录，另注明替换日期、变化、构建来源提交和新的校验值。应用内更新不会识别相同 `versionCode` 的附件，需明确告知已装同版的用户如何手动升级。
