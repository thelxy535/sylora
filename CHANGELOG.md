# 版本更新日志

## 0.1.1-beta.1（versionCode: 101）

- 修复签名版配置 API Key、验证模型列表时可能退出的问题。验证或安全存储失败时显示错误，支持重试。
- 修复部分面板在加载、读取失败或统计数据为空时的显示问题。

## 0.1.0-beta.1（versionCode: 100）

- 角色的日程、兴趣进度和已有经历可以接到下一次聊天；说过「准备去做」的事不会仅因时间过去就被当作已经完成。
- 日常群按入群时间区分谁见过哪些事。两位角色在群里的直接互动，会影响之后彼此接话的方式。
- 在「编辑群聊」里可以为单个日常群开启自主交流。默认关闭；开启后沿用所选模型，使用云端时可能产生请求。

## 0.0.98-beta.1（versionCode: 98）
- 换用新的自适应启动图标 `ic_launcher_sylora_new`（含圆形变体），移除旧的 blue 图标资源。
- 启动动画接入 `Theme.CC.Launch` 与 `SplashMotionPolicy`，按系统动画开关与省电设置决定时长；删除 `values-night`、`values-v31` 的 theme 覆盖，避免夜间与 Android 12+ 表现不一致。
- 记忆首页空态收敛，`MemoryHubViewModel.state` 改为 `stateIn(WhileSubscribed(5s))`，新增 `HomeHero` 与渲染回归测试。
- 补齐 release 混淆规则：`hiltViewModel()`、Hilt 生成的 `_HiltModules`/`_HiltComponents`、WorkManager 反射实例化、`ViewModelProvider.Factory`。0.0.97 是首个经过 R8 的正式包，缺少这些规则会让内联调用 `hiltViewModel()` 的页面在 release 下崩溃。
- 0.0.97 的正式包不含上述图标与动画（相关改动此前未提交），请以本版为准。

## 0.0.97-beta.1（versionCode: 97）— 首个可覆盖升级的签名版

- 改用固定签名身份发布 `com.companion.cc` 正式包。包名与签名此后不再变化，后续版本可通过系统安装器直接覆盖升级，不必卸载，也不再清空聊天与记忆。
- `versionCode` 由 `appVersionName` 推导（0.0.97 → 97），不会再因为手工忘记递增而被系统拒绝覆盖。CI 用 `aapt dump badging` 校验 APK 的版本号与源码一致。
- 标签改为 `v0.0.97-beta.1` 形式，`preview-*` 标签也纳入构建。此前签名 job 只在 `refs/tags/v*` 下触发，`preview-0.0.95`／`preview-0.0.96` 两次发版根本没有触发 CI，上传的是手工打的 Debug 包。
- CI 新增 Room 迁移全链校验：13→22 每一级必须同时出现在 `AppDatabaseMigrations.kt` 的 `Migration(v, v+1)` 和 `AppDatabase.kt` 的 `APP_MIGRATION_v_v+1` 注册表里。
- 修复 `ResolvedCharacterPrompt` 的 `rhythm` 构造器默认值在 Mockito 打桩期间解引用 `config.id`，导致 `CompanionTimelineTest` 抛 `UnfinishedStubbingException`（main 上 835 个测试挂 1 个）；同时修好 `copy(config = …)` 会保留旧角色节奏的问题。
- 自建视觉服务地址不再硬编码进 APK。此前 `https://154-217-251-47.sslip.io` 把运维 IP 明文分发给每个下载者；现在改为在设置页填写并存入本地，强制 HTTPS 且主机名须含点。
- Room schema 提交检查改为从 `AppDatabase.APP_DATABASE_VERSION` 推导路径。此前写死 21.json 而数据库已是 22，这项检查恒定通过。
- 联网的 SyntheticFlow 探针移出默认单测，需加 `-PsyloraLiveProbe` 显式开启，避免普通 `./gradlew test` 触发真实计费请求。
- 移除无实际作用的 `android.enableJetifier`。

**从 0.0.96-beta.1 等 Debug 预览版迁移：** 预览版包名是 `com.companion.cc.debug`，与本版 `com.companion.cc` 不同，两者可以并排安装。先在旧版「设置 → 数据与备份」导出加密备份，装好本版后导入并核对角色、聊天和记忆，确认无误再卸载旧版。旧版导出的文件可能含 API Key，请勿分享。

## 0.0.96-beta.1（versionCode: 30）

- 沉浸星核随输入、思考、回复、录音和朗读变化。动态背景可以独立关闭，本机推理时暂停背景、降低星核刷新频率。
- 玻璃、雾面、液态、织物、磨砂可实时预览。支持横屏和大字号；退出精简材质后恢复原选择。
- 消息页和聊天菜单可直接打开本机模型下载面板。记忆候选逐条确认，切换分支后不再展示旧分支的待办。
- 修复头像、背景、语音、触感、通知和备份设置。更换云端地址不沿用旧密钥，图片理解按角色授权。

## 0.0.95-beta.1（versionCode: 29）

- 首次打开可按设备内存和空间选择本机模型、导入 GGUF 或配置云端。消息页支持置顶、未读、免打扰和搜索原文。
- 聊天支持引用、编辑、重新生成、切换分支和语音互动。可查看角色日常、共同故事、约定、相册和每周回忆。
- 可导入导出角色、世界书、主题和形象，支持加密备份、恢复前快照、应用锁、通知隐私和检查更新。
- 已删除消息和非当前分支不参与记忆提取、确认和回忆。备份仍保留可切回的分支。

## 0.0.94-beta.1（versionCode: 28）

- 新增流光星空、玻璃导航和沉浸星核。星光随触摸轻微偏移，节电、减弱动态或系统关闭动画时保持静止。
- 重新布局消息、角色、聊天与记忆。星夜、月白、冰川、曙光各有独立的动态背景，可在设置中预览，也可跟随系统。默认不附带人物插画。
- 内置和自定义角色都可以在记忆页或收件箱选择自动记住日常偏好。长按消息「整理为记忆」不再打断聊天。收件箱攒够条数且过了提醒间隔才通知，敏感内容、冲突、纠错和承诺仍需单独确认。
- 批量处理普通记忆时防止重复提交，部分失败会显示成功与失败条数，并保留可重试的片段。切换账号或角色会停止上一份列表的操作。
- 消息、角色、记忆、设置和聊天共用主题配色、按钮反馈与页面转场。大字号下操作区可以随内容增高，减弱动态或省电时减少装饰动画。

## 0.0.93-beta.1（versionCode: 27）

- 调整玻璃材质、昼夜配色、中文字号与动效。聊天状态栏、消息列表和底部导航更易辨认，记忆页按所选角色显示数量，收件箱优先展示需逐条核对的内容。

- 长期记忆按话题查找，不只看最近的记录。简短追问可承接上一轮，普通寒暄不再带出无关个人信息。
- 可长按自己的消息送到记忆收件箱，核对原话后再决定是否保留，无需再次调用模型。
- 整理记忆时检查用户原话，减少重复提议和把猜测当事实的情况。新旧信息冲突时交给用户审核。
- 聊天菜单新增「本次记忆召回」，可查看相关细节、反馈是否有帮助，或进入详情禁止召回。

## 0.0.92-beta.1（versionCode: 26）

- 聊天顶部可展开查看角色心情、关系阶段和作息。日常兴趣、节日、距离上次交谈的时间参与回复；不会因为重开聊天或重试而重复计算互动。
- 关系随完成的对话逐步变化，区分倾诉和冲突。主动联系考虑关系、作息和近期互动，保留免打扰和通知开关。
- 角色立绘和动态形象会根据新回复中的动作或对白短暂切换表情，再恢复当前心情。

## 0.0.91-beta.1（versionCode: 25）

- 本地模型库新增八款单文件模型，按可用内存推荐，显示用途、限制、来源与许可。支持应用内暂停、续传、取消，校验成功后自动导入，仍需手动点选启用。
- 新导入模型按可用内存选择初始上下文。可查看设备状态、运行本机性能测试；设备升温时自动减少推理线程。

## 0.0.90-beta.1（versionCode: 24）

- 本机模型可单独选择上下文长度，查看可用内存和量化建议；对不完整的分片给出提示。连续对话可复用相同的提示词前缀，后台或内存紧张时释放模型。
- 支持在沉浸陪伴和完整消息列表之间切换，保留同一对话、草稿与输入栏。
- 64 位设备可为角色导入本机 Live2D ZIP，播放模型提供的表情和动作。动态形象与原有立绘可分别保留、隐藏或移除。

## 0.0.87-beta.1（versionCode: 23）

- 可导入单文件 GGUF、取消导入、切换本机与云端、删除非使用中的副本。本机文字生成支持 arm64-v8a 和 x86_64，不内置权重。
- 聊天、试聊和后台生成遵守模型选择。移除回复前多余的一次云端请求；本机模式禁用图片理解，失败不会转发到云端。
- 聊天页支持按账户和角色设置本机立绘，按回复状态和心情切换，可随时隐藏或清除。换模型不清空角色与记忆。
- 修复并行对话取消相互影响，以及部分云端流式服务的非正文事件处理。

## 0.0.86-beta.1（versionCode: 22）

### ✦ 本次整理

- 仓库首页以弦曜的长期相处愿景为主线，收起实现细节，补充 Android 体验版入口
- 推送 `v*` 版本标签后，GitHub Actions 在测试、Lint 和构建通过后发布 Android Debug APK 与 SHA-256 校验文件
- 图片消息重试保留原始图片 URI 和用户消息 ID，避免重试时丢图或重复消息
- 空回复不再作为助手消息写入聊天历史与记忆
- 长对话上下文、消息写入和消息时间排序继续加固

### 验证（发布前在具备 JDK 17 与 Android SDK 的机器运行）

- `:app:testDebugUnitTest`
- `:app:lintDebug`
- `:app:assembleDebug`
- 模拟器启动回归

## v2.1.0-beta.2 (versionCode: 3) - 2026-08-14

### ✨ 新功能

**头像系统**
- ✅ 添加用户头像自定义功能
- ✅ 添加 AI 伴侣头像自定义功能
- ✅ 支持从相册选择图片作为头像
- ✅ 支持清除自定义头像，恢复默认
- ✅ 头像数据持久化保存

**名称更新**
- ✅ 统一"小灿"改名为"小璨"（19处）
- ✅ 所有界面、注释、文档已更新

### 🔧 技术实现

**数据层**:
- `SettingsManager.kt` 添加头像管理方法
  - `userAvatarFlow`: 用户头像 Flow
  - `saveUserAvatar()`: 保存用户头像
  - `getCompanionAvatarFlow()`: 获取 AI 头像
  - `saveCompanionAvatar()`: 保存 AI 头像

**UI 组件**:
- `AvatarSettings.kt` 新建
  - `AvatarSettingsDialog`: 头像设置对话框
  - `AvatarSettingItem`: 设置页面头像项
  - 集成图片选择器（PickVisualMedia）

**数据模型**:
- `Companion.kt` 添加 `avatarUrl` 字段
  - 支持自定义头像 URL
  - 默认使用 emoji 作为头像

### 📋 文件清单

**新建文件**:
1. `AvatarSettings.kt` - 头像设置 UI 组件

**修改文件**:
1. `SettingsManager.kt` - 添加头像管理方法
2. `Companion.kt` - 添加 avatarUrl 字段
3. 所有包含"小灿"的文件（批量替换为"小璨"）

### 🎯 使用方式

**用户头像**:
```kotlin
// 读取
val userAvatar by settingsManager.userAvatarFlow.collectAsState(initial = null)

// 保存
settingsManager.saveUserAvatar("file:///path/to/avatar.jpg")

// 清除
settingsManager.saveUserAvatar(null)
```

**AI 伴侣头像**:
```kotlin
// 读取
val companionAvatar by settingsManager.getCompanionAvatarFlow("xiaocan").collectAsState(initial = null)

// 保存
settingsManager.saveCompanionAvatar("xiaocan", "file:///path/to/avatar.jpg")

// 清除
settingsManager.saveCompanionAvatar("xiaocan", null)
```

**UI 组件使用**:
```kotlin
var showAvatarDialog by remember { mutableStateOf(false) }

AvatarSettingItem(
    title = "用户头像",
    avatarUrl = userAvatar,
    onClick = { showAvatarDialog = true }
)

if (showAvatarDialog) {
    AvatarSettingsDialog(
        currentAvatarUrl = userAvatar,
        title = "设置用户头像",
        onDismiss = { showAvatarDialog = false },
        onAvatarSelected = { uri ->
            // 保存头像 URI
            settingsManager.saveUserAvatar(uri.toString())
        },
        onClearAvatar = {
            settingsManager.saveUserAvatar(null)
        }
    )
}
```

### 🔄 覆盖安装验证

✅ 从 versionCode 2 升级到 3 成功
✅ 用户数据保留（收藏、标签等）
✅ 头像设置独立存储，不影响其他数据

---

## v2.1.0-beta.1 (versionCode: 2) - 2026-08-14

### ✨ 新功能
- ✅ 完整数据库迁移策略（版本 1→7）
- ✅ 标签系统（创建、管理、为消息添加标签）
- ✅ 收藏夹独立页面
- ✅ 全局动态字体大小支持

### 🔧 技术改进
- 移除 `fallbackToDestructiveMigration()`，保护用户数据
- 完整的标签 UI 集成到聊天界面
- 收藏夹加入导航系统
- 字体大小全局响应

---

## 待实现功能

### 头像系统完善（后续版本）
- [ ] 在设置页面添加头像设置入口
- [ ] 在聊天界面显示自定义头像
- [ ] 头像缓存优化
- [ ] 支持头像裁剪功能

### 其他增强功能
- [ ] 通知系统（WorkManager）
- [ ] 高级搜索后端（日期范围查询）

---

## 安装说明

**覆盖安装**（推荐）:
```bash
cd D:/CC-Switch/cc-native-android
./gradlew installDebug
```

**手动安装**:
APK 位置: `app/build/outputs/apk/debug/app-debug.apk`

**卸载重装**:
```bash
adb uninstall com.companion.cc
./gradlew installDebug
```

---

## 版本对比

| 版本 | versionCode | 主要更新 |
|-----|-------------|---------|
| 2.1.0-beta.2 | 3 | 头像系统 + 小璨改名 |
| 2.1.0-beta.1 | 2 | 标签、收藏夹、字体、迁移 |
| 2.0.0 | 1 | 基础功能 |

---

**当前已安装版本**: v2.1.0-beta.2 (versionCode: 3)

**测试要点**:
1. ✅ "小灿"已全部改为"小璨"
2. ✅ 头像 API 已就绪（SettingsManager）
3. ✅ 头像 UI 组件已创建（AvatarSettings.kt）
4. ⏳ 需要在设置页面集成头像设置入口
5. ⏳ 需要在聊天界面使用自定义头像
