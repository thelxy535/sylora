# 版本管理

## 当前版本

- `versionName`: `0.0.98-beta.1`（`app/build.gradle.kts` 里的 `appVersionName`，唯一来源）
- `versionCode`: 由 `versionName` 推导，`0.0.98` → `98`（`major*10000 + minor*100 + patch`）
- application id：`com.companion.cc`
- Debug application id：`com.companion.cc.debug`

## 版本规则

`versionName` 使用 `X.Y.Z`，开发验证版本可追加 `-vN` 或 `-beta.N`。不要再手写 `versionCode`：
它从 `versionName` 推导，这样覆盖安装不会因为忘记加一而被系统拒绝。CI 会用 `aapt` 断言 APK 里的
`versionCode`/`versionName` 与 `appVersionName` 一致，两者不会漂移。

- Major：架构或产品方向变化
- Minor：新增完整功能
- Patch：兼容性、稳定性或错误修复
- 后缀：尚未作为正式版本发布的开发构建

## 标签规则

应用内更新（`AppRelease.compatibleUpdate`）只认 `tag == "v${versionName}"` 且 `!debuggable` 的
Release。所以要发一个能被旧版自动识别、能原地覆盖升级的包，标签必须正好是 `v0.0.98-beta.1`。
`preview-*` 标签仍会触发 CI，但 `ref` 归一化后会写出同样一致的版本号；应用内更新只认 `v*` 拼写。

从 `0.0.97-beta.1` 起包名与签名密钥固定，`versionCode` 严格递增，因此**此后每一版都能直接覆盖安装**，
不需要卸载，本地数据库通过 Room 迁移保留。

## 发布前检查

1. 更新 `app/build.gradle.kts` 中的 `appVersionName`（`versionCode` 会跟着推导，不要手写）。
2. 检查 Room schema 和 migration 是否完整：`app/schemas/` 里要有当前 `APP_DATABASE_VERSION` 对应的
   JSON，且该迁移必须在 `AppDatabaseMigrations.kt` 的 `Migration(v, v+1)` 和 `AppDatabase.kt` 的
   `APP_MIGRATION_v_v+1` 两处同时注册（CI 会校验全链 13→当前版本）。
3. 运行 `testDebugUnitTest`、`lintDebug` 和 `assembleDebug`。
4. 在模拟器完成聊天、角色、记忆、导入导出和通知入口回归。
5. 真机只做系统行为最终确认，重点是「上一版 → 本版」的覆盖安装后数据是否完整。
6. 确认提交中没有 API Key、数据库、日志、截图和 APK。
7. 打标签推送：`git tag v0.0.98-beta.1 && git push origin v0.0.98-beta.1`，等 `release` job 产出
   `-android-release.apk`（不是 debug）。
8. 下载发布出来的 APK 复核：包名、`versionCode`、签名证书 SHA-256（应与 `SYLORA_CERT_SHA256` 一致）、
   本次新增的资源是否存在。

## 发版后需要同步的文档

版本号散落在多处，漏一处就会出现「README 写着旧版本」的情况。打标签后按这张表过一遍：

| 文件 | 需要更新的位置 |
| --- | --- |
| `README.md` | 顶部下载按钮的超链接与文字、`## 下载与安装` 里的直链与「版本说明」链接、表格里的 `versionCode`、`**本版新增（X.Y.Z）**` 一段 |
| `CHANGELOG.md` | 顶部新增一节，标题写成 `## 0.0.98-beta.1（versionCode: 98）` |
| `VERSION_MANAGEMENT.md` | 本文档「当前版本」两行，以及「标签规则」里举例的版本号 |
| GitHub Release | 标题与说明，`prerelease` 由工作流按标签里的 `-` 自动判断 |

不需要手改的地方：README 顶部的 `release` 徽章读取 GitHub 最新发布，会自动跟随；
`versionCode` 与 APK 内的版本号由 CI 断言，源码与产物不会脱节。

具体变化记录在 [CHANGELOG.md](CHANGELOG.md)。
