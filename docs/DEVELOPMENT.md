# 弦曜 SYLORA 开发指南

[返回仓库首页](../README.md) · [参与开发](../CONTRIBUTING.md) · [测试指南](../TESTING_GUIDE.md) · [版本管理](../VERSION_MANAGEMENT.md)

## 技术栈

| 层面 | 技术 |
| --- | --- |
| 界面 | Kotlin、Jetpack Compose、Material 3 |
| 架构 | MVVM、分层领域逻辑、StateFlow、Coroutines |
| 依赖注入 | Hilt |
| 本地数据 | Room、DataStore |
| 网络 | Retrofit、OkHttp、OpenAI 兼容 API |
| 后台任务 | WorkManager |
| 本机推理 | C++ / JNI、llama.cpp（CPU） |
| 测试 | JUnit、Mockito、Robolectric、AndroidX Test、Compose Test |

主要代码位于 `app/src/main/java/com/companion/cc/`：

```text
├── data/       Room、DataStore、网络 API、数据映射和仓储实现
├── domain/     角色、记忆、情绪、关系、消息和后台任务逻辑
├── ui/         Compose 页面、导航、主题和交互组件
├── di/         Hilt 依赖注入模块
└── util/       通知、日志、加密和通用工具
```

## 本地构建

环境：JDK 17、Android SDK 34、NDK 26.1.10909125、CMake 3.22.1。首次构建需联网下载并校验固定版本的 [llama.cpp](https://github.com/ggml-org/llama.cpp) 和 [Mochi2D Native](https://github.com/waifucave/Mochi2D-Native)。

Windows：

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :app:assembleDebug
```

macOS / Linux：

```bash
sh ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

发版前请核对 [发布流程和签名要求](../VERSION_MANAGEMENT.md)，不要把密钥、连接配置、本地 APK 或构建缓存写入仓库。
