# 弦曜 SYLORA

> **让每一次相遇，都有机会延伸成故事。**

有些对话，不该在屏幕关闭后就归零。

弦曜是一场关于长期相处的尝试：让一个角色带着自己的来处、性格和边界走进日常；让重要的共同经历被谨慎留下；让下一次相遇时，前一次的故事仍有回声。

我们不想把陪伴做成提醒、打卡或更快的问答。我们更在意：相处久了以后，TA 是否仍像同一个人；记忆是否自然，而不是机械复述；靠近是否温柔，沉默是否也能被尊重。

弦曜不承诺替代现实关系，也不把模型包装成真实的人。它为创作、想象和长期交流留出一块安静的地方——让你亲手写下一个角色，也让这个角色在一次次相遇中慢慢变得熟悉。

<p align="center">
  <a href="https://github.com/thelxy535/sylora/releases/tag/v0.0.86-beta.1"><strong>下载 Android 体验版</strong></a>
  ·
  <a href="https://github.com/thelxy535/sylora/releases">查看所有版本</a>
</p>

---

## 一段关系，怎样慢慢长出来

### 先有一个真实的来处

你可以遇见弦曜中的角色，也可以创造自己的角色。背景、习惯、说话方式、关系边界和生活线，共同组成一个有来处的人，而不只是换了头像的同一种回答。

### 重要的事会留下，不重要的事可以过去

对话、共同经历、情绪和长期记忆在本地逐渐积累。记忆可以被查看、审核、编辑和整理；角色会尝试在合适的时候想起，而不是把所有旧话题一股脑摆出来。

### 再见面时，仍然接得上

时间、场景和未完成的话题会帮助交流延续。没有发生转场时，不该突然换房间、换衣服或换成另一个性格；有了新的经历，关系也应该有机会慢慢变化。

### 靠近，也要有分寸

角色可以拥有自己的节奏和主动性，但主动不等于刷屏。作息、关系状态和免打扰设置共同决定什么时候联系；连续没有回应时，主动也会退后一步。

---

## 这份尝试适合你，如果你……

- 喜欢创造角色，愿意为一个人写下背景、习惯、矛盾和成长空间。
- 想让聊天不止于一次问答，希望熟悉感能随着时间累积。
- 在意角色之间真正不同，而不是所有人都说着同一种温柔。
- 希望自己的聊天记录和记忆留在设备上，并由自己选择模型服务。

## Android 体验版

**[前往 Releases 下载最新 APK](https://github.com/thelxy535/sylora/releases/tag/v0.0.86-beta.1)**

- 支持 Android 8.0（API 26）及以上版本。
- 当前发布的是 Android Debug 体验构建，安装包名为 `com.companion.cc.debug`。
- 首次安装时，Android 可能要求允许浏览器或文件管理器安装应用。
- 当前尚未配置长期稳定的发布签名。不同 CI 构建的签名可能不同，升级时可能需要先导出应用内备份，再卸载旧体验版后安装新版；卸载会清除本地数据。
- 首次使用需要自行配置 OpenAI 兼容服务的地址、模型和 API Key。项目不提供共享密钥，也不会替你选择服务商。

每个版本的 APK 与 SHA-256 校验文件会附在 GitHub Release 中。下载时请使用对应版本的 `.sha256` 文件校验 APK。

## 隐私与选择

- 聊天记录、角色资料和记忆默认保存在设备本地。
- 模型请求发送到你自行配置的服务商；项目不收集或托管这些聊天内容。
- API Key 只应保存在应用的本地设置或安全环境变量中，不要写入源码、截图、日志或 Git 提交。
- 角色删除前会生成本地记忆胶囊；你也可以通过备份与导入迁移资料。
- 导出前请检查备份内容，并自行保管文件。备份可能包含私人对话和角色信息。

## 仍在生长

弦曜还没有完成。角色是否足够鲜明，记忆是否记得恰到好处，主动是否刚好不打扰——这些都不是一张功能清单能回答的问题，需要在真实的相处里持续修正。

我们希望最后留下的不是“又一个聊天应用”，而是一段由你参与写下、值得回来的故事。

---

<details>
<summary>开发与技术信息</summary>

### 技术栈

| 层面 | 技术 |
| --- | --- |
| 界面 | Kotlin、Jetpack Compose、Material 3 |
| 架构 | MVVM、分层领域逻辑、StateFlow、Coroutines |
| 依赖注入 | Hilt |
| 本地数据 | Room、DataStore |
| 网络 | Retrofit、OkHttp、OpenAI 兼容 API |
| 后台任务 | WorkManager |
| 测试 | JUnit、Mockito、Robolectric、AndroidX Test、Compose Test |

主要代码位于 `app/src/main/java/com/companion/cc/`：

```text
├── data/       Room、DataStore、网络 API、数据映射和仓储实现
├── domain/     角色、记忆、情绪、关系、消息和后台任务逻辑
├── ui/         Compose 页面、导航、主题和交互组件
├── di/         Hilt 依赖注入模块
└── util/       通知、日志、加密和通用工具
```

### 本地构建

环境：JDK 17、Android SDK 34、Android Studio Hedgehog 或更高版本。

Windows：

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :app:assembleDebug
```

macOS / Linux：

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

GitHub Actions 会运行单元测试、Lint 和 Debug 构建。推送 `v*` 版本标签时，成功构建的 Debug APK 会作为 GitHub Release 资产发布。

### 文档

- [测试指南](TESTING_GUIDE.md)
- [版本管理](VERSION_MANAGEMENT.md)
- [变更记录](CHANGELOG.md)
- [视觉网关说明](server/vision-gateway/README.md)

</details>

## 许可

私人项目，当前代码仅供个人开发和测试使用。未经许可，不得分发或商用。
