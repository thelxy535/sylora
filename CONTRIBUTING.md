# 参与开发

弦曜 SYLORA 当前是个人持续开发项目。提交修改前，请先确认改动属于真实功能、稳定性、可访问性或文档改进，并避免提交本地运行产物。

## 开发流程

1. 从最新的 `origin/main` 创建功能分支。GitHub 首页展示 `main`；推送版本分支或发布 APK 不会自动同步首页。
2. 使用 JDK 17、Android SDK 34、NDK 26.1.10909125 和 CMake 3.22.1。使用仓库自带的 Gradle Wrapper，首次构建需下载原生依赖，不需要下载模型或配置 API Key。
3. 数据库变化须同时提交迁移和 `app/schemas/` 下的 Room schema。不要用清空数据代替升级验证。
4. 先运行改动涉及的测试，例如 `sh ./gradlew :app:testDebugUnitTest --tests '*.VisionResponseParserTest'`。涉及界面或设备行为时按[测试指南](TESTING_GUIDE.md)回归。
5. 提交前的 Android 检查（macOS / Linux 将 `.\gradlew.bat` 换成 `sh ./gradlew`）：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

修改[视觉网关](server/vision-gateway/README.md)时，在其目录使用独立的 Python 3.11 环境，按 `requirements-dev.txt` 安装测试依赖后运行 `python -m pytest`。不需要真实设备令牌或 Ollama 服务。

## 合并与发布

- PR 描述应包含用户可见的变化、所做验证及未覆盖的平台。合入 `main` 前确认差异不含无关文件。
- PR 和推送到 `main` 会触发 Android 构建。需要模拟器时，在 Actions 手动运行 Android 工作流并选定目标分支；普通分支推送不触发这一步。
- 按[版本管理](VERSION_MANAGEMENT.md)区分 `preview-*` 体验版与 `v*` 签名版。确认发布标签指向实际构建的提交，重新下载 APK 核对 SHA-256，再按[发版后需要同步的文档](VERSION_MANAGEMENT.md#发版后需要同步的文档)更新首页安装链接与 CHANGELOG。

## 不要提交

- API Key、设备令牌、数据库和个人聊天记录
- APK、截图、UI dump、日志和模拟器数据
- `local.properties`、签名文件和本地服务配置
- 临时脚本、编辑器缓存和源码备份文件

## 代码约定

- 优先使用现有的 Compose、Room、Flow 和 Hilt 模式。
- UI 展示限制不能成为模型记忆限制；需要限制时，应在明确的上下文预算层处理。
- 角色行为应由角色配置和内在状态共同决定，避免把所有角色写成同一种固定规则。
- 任何用户可见的行为变化都要考虑加载、失败、空数据和后台恢复状态。
