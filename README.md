# 弦曜 SYLORA

> 让每一次相遇，都有机会延伸成故事。

**弦曜是一款 Android AI 角色陪伴与创作应用。** 你可以创建有自己性格、习惯和生活节奏的角色，与 TA 聊天、一起经历一些事，再从熟悉的地方接着聊。哪些经历值得被记住，由你决定。

[![Android 构建状态](https://img.shields.io/github/actions/workflow/status/thelxy535/sylora/android.yml?branch=main&label=Android%20%E6%9E%84%E5%BB%BA)](https://github.com/thelxy535/sylora/actions/workflows/android.yml) [![公开版本（含 Beta）](https://img.shields.io/github/v/release/thelxy535/sylora?include_prereleases&sort=date&label=%E5%85%AC%E5%BC%80%E7%89%88%E6%9C%AC)](https://github.com/thelxy535/sylora/releases) ![Android 8.0 及以上](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)

**[↓ 下载 Android APK](https://github.com/thelxy535/sylora/releases)** · **[查看每版更新](CHANGELOG.md)** · [使用指南](docs/USER_GUIDE.md)

## ✨ 你可以在弦曜里做什么

| 体验 | 你能做什么 |
| --- | --- |
| **创建自己的角色** | 从模板起步，写下背景、说话方式和相处边界，先试聊再开始一段正式对话。也可以为角色设置声音、立绘或兼容的 Live2D 形象。 |
| **让对话接得上** | 角色的作息、近期经历和关系变化会影响下一次交流。聊天记录可搜索，想专注于当前对白时也可以切到沉浸模式。 |
| **自己决定记住什么** | 查看、确认、编辑记忆，或禁止某条记忆被再次引用；也可以回看它来自哪段对话。 |
| **和多位角色一起创作** | 在消息页点多人图标，可建日常群聊、故事接龙或角色扮演房间。 |
| **选择本机或云端模型** | 兼容设备可导入 GGUF，用本机模型做文字对话，不需要 API Key；也可以配置自己的 OpenAI 兼容服务。安装包不含模型权重。 |

弦曜中的角色是虚构的，不是真人，也不替代现实关系。

## 📦 下载与安装

1. 打开 [GitHub Releases](https://github.com/thelxy535/sylora/releases)，选择需要的版本。在 **Assets（附件）** 中下载 `-android-release.apk`，不要选 `Source code`。同名 `.sha256` 文件用于校验下载。
2. 在 Android 8.0 或以上的设备上打开 APK 安装。首次从浏览器或文件管理器安装时，系统可能要求单独授权该来源。
3. 首次使用时，可下载或导入 GGUF 并手动启用，或配置云端服务。本机推理仅支持 arm64-v8a 和 x86_64；其他受支持架构可使用云端。

**升级前建议备份。** 包名和签名一致的新版通常可直接覆盖安装，不必卸载。旧 Debug 预览包请先备份再迁移；如果发行页注明是同版本补包，请按该页说明手动安装。[查看升级与迁移步骤](docs/USER_GUIDE.md#安装升级与迁移)

## 🗂️ 这次改了什么？

| 想了解 | 去哪里看 |
| --- | --- |
| **现在能下载什么** | [GitHub Releases](https://github.com/thelxy535/sylora/releases)：安装包、校验文件、版本说明与升级提醒。带 **Pre-release** 标记的是测试版。 |
| **从旧版到新版改了什么** | [更新日志](CHANGELOG.md#已发布)：按版本倒序记录新增、改进、修复和升级须知。 |
| **源码已加入，但公开 APK 还没有什么** | [尚未发布](CHANGELOG.md#尚未发布)：已经实现、仍待随版本公开的改动。 |

仓库里的代码可能比公开 APK 更新。**以对应 Release 和更新日志的已发布条目判断手上的安装包包含什么。**

## 本机与云端的区别

聊天记录、角色资料和记忆保存在设备本地。使用本机模型时，文字生成不会在失败后自动转到云端；使用云端时，生成所需的内容会发送给你选用的服务。图片理解需要另行选择服务和授权。导出备份前，请留意其中可能包含的私人对话与角色信息。[查看隐私说明](docs/USER_GUIDE.md#隐私与选择)

## 文档与维护

- **使用：** [使用指南](docs/USER_GUIDE.md) · [测试指南](TESTING_GUIDE.md) · [提交问题](https://github.com/thelxy535/sylora/issues)
- **开发：** [技术栈与构建](docs/DEVELOPMENT.md) · [参与开发](CONTRIBUTING.md) · [安全报告](SECURITY.md)
- **发布：** [版本规则与发版检查表](VERSION_MANAGEMENT.md) · [发行说明模板](docs/RELEASE_NOTES_TEMPLATE.md)

弦曜为个人维护项目，仓库公开可读，不代表授予复制、再分发或商用许可。详见 [LICENSE](LICENSE)；第三方组件保留各自的许可。
