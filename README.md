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
- 上面的 0.0.86 体验版需要自行配置 OpenAI 兼容服务的地址、模型和 API Key。项目不提供共享密钥。

### 开发预览 0.0.90：本机对话、沉浸聊天与角色形象

1. 进入「设置 → 对话模式与模型库 → 导入 GGUF」，选择可信来源的单文件对话模型。导入只创建应用内副本；**点选模型**后才启用本机对话，无需 API Key。推荐先试支持中文、带聊天模板的 1–3B Q4 模型。APK 不含权重。
2. 本机文字推理使用 llama.cpp CPU，支持 arm64-v8a 和 x86_64。其他架构仍可用云端。首次加载需要时间；可用内存、模型架构和上下文长度都会影响能否运行。删除副本前请切换模型，原文件不受影响。
3. 每个模型可选 1024、2048、4096 或 8192 词元的上下文，下一次请求生效。回复上限为所选长度的四分之一；实际可用空间还受模型训练长度限制。内存建议为估算，不能保证特定模型能运行。分片 GGUF 不能单独导入。
4. 在聊天页切换沉浸模式，查看角色与当前对白；返回即可切回完整消息列表，沿用同一段对话。打开「角色形象」可为当前角色设置静态立绘（PNG、WebP、JPEG，每张最多 12 MiB）或导入动态形象。两种形象可以共存、切换和分别移除。
5. 64 位设备可导入可信、授权的 Live2D ZIP：UTF-8 路径，一个 `.model3.json`、对应的 `.moc3`、PNG 贴图及可选动作、表情、物理文件。ZIP 最大 64 MiB，展开总计 96 MiB，单文件 32 MiB。使用独立开源兼容运行库 [Mochi2D Native](https://github.com/waifucave/Mochi2D-Native)，非官方 SDK，不保证所有模型兼容。离线软件渲染，不播放模型包音频。应用不附带角色模型。
6. 支持 `Idle` 待机和 `TapBody` 点击动作。心情与回复可触发同名表情和动作组：`Neutral`、`Replying`、`Happy`、`Sad`、`Anxious`、`Tired`，每组取第一条。眨眼、呼吸、视线与物理效果取决于模型绑定；关闭系统动画会停用连续播放。
7. 切换推理方式不会重建角色、清空记忆或改变关系设置。形象与权重请自行保留原文件，卸载后需重新导入。

开发预览包仅作为 GitHub Actions 的 `app-debug` 构建产物提供，不会自动发布到 Releases。已发布的体验版请使用 Release 附带的 `.sha256` 文件校验 APK。

## 隐私与选择

- 聊天记录、角色资料和记忆默认保存在设备本地。
- 本机模式仅支持文字，试聊、主动消息、定时回复与记忆反思使用本机模型；失败不自动转云端。立绘不作为图片消息发送。
- 显式切回云端后，后续请求可能包含此前的本地聊天历史和相关记忆，发送至你配置的服务商。项目不托管这些内容。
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

环境：JDK 17、Android SDK 34、NDK 26.1.10909125、CMake 3.22.1。首次构建需联网下载并校验固定版本的 [llama.cpp](https://github.com/ggml-org/llama.cpp) 和 [Mochi2D Native](https://github.com/waifucave/Mochi2D-Native)。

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
