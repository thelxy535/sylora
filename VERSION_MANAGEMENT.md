# 版本管理

## 当前版本

- `versionName`: `0.0.97-beta.1`（`app/build.gradle.kts` 里的 `appVersionName`，唯一来源）
- `versionCode`: 由 `versionName` 推导，`0.0.97` → `97`（`major*10000 + minor*100 + patch`）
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
Release。所以要发一个能被旧版自动识别、能原地覆盖升级的包，标签必须正好是 `v0.0.97-beta.1`。
`preview-*` 标签现在仍会触发 CI，但它只产出 workflow artifact，不会被应用内更新识别。

## 发布前检查

1. 更新 `app/build.gradle.kts` 中的版本号。
2. 检查 Room schema 和 migration 是否完整。
3. 运行 `testDebugUnitTest`、`lintDebug` 和 `assembleDebug`。
4. 在模拟器完成聊天、角色、记忆、导入导出和通知入口回归。
5. 真机只做系统行为最终确认。
6. 确认提交中没有 API Key、数据库、日志、截图和 APK。
7. 开发分支手动运行 Android 工作流，校验 `android-apk` 后可将其和 SHA-256 文件作为单独的 Debug 预览发布。`v*` 标签只用于已配置正式签名的 Release。
8. Debug 体验包之间签名可能不同，升级前先导出本地备份。正式版与 Debug 包名不同，保留旧版，导入核对后再处理旧数据。

具体变化记录在 [CHANGELOG.md](CHANGELOG.md)。
