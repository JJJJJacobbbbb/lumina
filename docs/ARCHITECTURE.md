# LuminaLearn 项目架构与开发说明

## 模块划分
- `:core-design`：极简商业级设计系统（浅暖白 / 深炭灰、去气泡化排版规范、WebView CSS 变量导出）。
- `:core-llm`：多供应商流式适配（OpenAI / 兼容 / Anthropic / Gemini），借鉴 RikkaHub `:ai` 分层思想。
- `:core-genui`：生成式 UI 引擎（流式分块状态机、纯 Kotlin 安全表达式引擎、Compose 声明式渲染器、离线加固 WebView 沙箱、状态作用域隔离）。
- `:core-data`：Room 本地持久化（预留 UUID 主键、`updatedAt`、`deletedAt` 软删除墓碑以便后续无缝扩展局域网/WebDAV 增量同步）、SHA-256 去重图片存储、Android Keystore AES-256-GCM 密钥存储。
- `:feature-chat`：进程共享 `ChatCoordinator`、去气泡聊天正文、Markdown/LaTeX/代码块渲染、手机单栏与平板双栏自适应布局、供应商设置页。
- `:feature-overlay`：可拖动吸边悬浮球、复用同一聊天与 GenUI 引擎的紧凑悬浮窗、Android 14+ 兼容的 `MediaProjection` 区域框选截屏与连续多图提问。
- `:app`：应用入口、权限引导与离线前端库资源打包。

## 后续扩展多设备同步
当前按需求暂缓同步实现，但数据库已预留 UUID 主键、`updatedAt`、`deletedAt` 及附件 SHA-256 内容寻址，后续新增 `:feature-sync` 模块即可在不破坏现有数据结构的前提下接入局域网 NSD 增量同步与 WebDAV 分设备增量日志。
