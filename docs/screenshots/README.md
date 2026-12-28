# 界面截图

README 的「主界面」一节预留了截图位（`README.md` 里的 HTML 注释）。把真实截图放进这个目录后，
取消那段注释即可显示。

## 文件约定

| 文件名 | 内容 | 建议来源 |
| --- | --- | --- |
| `home.png` | 消息列表页（含未读筛选和置顶） | 消息 |
| `memory.png` | 记忆首页（脑图视图） | 记忆 → 脑图 |
| `immersive.png` | 沉浸聊天（有角色立绘时） | 聊天页 → 沉浸模式 |
| `character.png` | 角色详情（虚构日常或衣橱） | 角色 → 详情 |

## 规格

- 格式 PNG，宽度 **720 px** 即可（README 里按 240 px 显示）。
- 界面统一用同一套主题，推荐「星夜」，与上方四张流光图呼应。
- 裁掉状态栏和导航栏，只留应用内容。
- 截图前清空调试横幅，避免出现版本号或账号信息。
- 检查画面里没有 API Key、服务器地址、真实聊天记录、相册缩略图等私人内容。

`VisualRenderScreenshotTest` 会用统一的渲染快照生成同名图片，可作为基线：

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.companion.cc.ui.screens.VisualRenderScreenshotTest
```

导出的 PNG 在 `app/build/outputs/androidTest-results/` 下，挑定稿后拷进本目录。
