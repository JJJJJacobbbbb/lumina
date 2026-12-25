<p align="center">
  <img src="docs/assets/social-preview.png" alt="Lumina — Generative UI AI Learning Companion for Android" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/JJJJJacobbbbb/lumina/releases/latest">
    <img src="https://img.shields.io/github/v/release/JJJJJacobbbbb/lumina?display_name=tag&color=C9684A" alt="GitHub Release" />
  </a>
  <a href="https://github.com/JJJJJacobbbbb/lumina/actions/workflows/android-ci.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/JJJJJacobbbbb/lumina/android-ci.yml?label=Android%20CI" alt="Android CI" />
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg" alt="License: AGPL-3.0" />
  </a>
  <a href="app/build.gradle.kts">
    <img src="https://img.shields.io/badge/Android-API_26%2B-3DDC84.svg?logo=android&logoColor=white" alt="Android API 26+" />
  </a>
  <a href="https://github.com/JJJJJacobbbbb/lumina/discussions">
    <img src="https://img.shields.io/github/discussions/JJJJJacobbbbb/lumina?label=Discussions" alt="GitHub Discussions" />
  </a>
</p>

<p align="center">
  <a href="#简体中文"><strong>简体中文</strong></a> · <a href="#english"><strong>English</strong></a> · <a href="https://github.com/JJJJJacobbbbb/lumina/releases/latest"><strong>下载 APK / Download APK</strong></a>
</p>

---

## 简体中文

**面向 Android 的开源生成式交互界面（Generative UI）AI 学习伴侣。**

Lumina（LuminaLearn）不止输出静态文本。大模型可以在同一条回答中自由混排 Markdown、数学公式与**实时可交互教学组件**——支持滑动参数本地即时重算曲线（零额外 API 请求）、离线沙箱 3D/物理动画，以及系统级**悬浮球 + 区域框选截屏提问**，配合极简 **Ivory Tide** 排版美学，让手机端成为随身交互式学习工作台。

### 下载安装

- **直接下载 APK**：前往 [GitHub Releases](https://github.com/JJJJJacobbbbb/lumina/releases/latest) 下载最新安装包（支持 Android 8.0 / API 26 及以上）。
- **Obtainium 自动更新**：在 [Obtainium](https://github.com/ImranR98/Obtainium) 中添加仓库地址 `https://github.com/JJJJJacobbbbb/lumina` 即可自动跟踪后续版本更新。

### 核心特性（v2.9.2 · Ivory Tide）

- **双层生成式 UI 引擎（`GenUI Protocol v1`）**：
  - **声明式原生组件（`genui-v1`）**：纯 Jetpack Compose 原生渲染，支持 `slider`、`plot`（折线/柱状/散点 + 触摸十字线读数）、`canvas/svg`、3D 绘图（`Plot3DRenderer`）与 `playback` 动画驱动；内置纯 Kotlin 递归下降安全表达式引擎（`SafeExpressionEngine`，支持 `sin/cos/fftMag/linspace` 等数学与数组运算，硬限 AST 深度与求值步数），拖动滑块时本地实时重算，零额外 API 请求。
  - **离线加固沙箱（`genui-html-v1`）**：离线内置 **KaTeX、Chart.js、Three.js** 至应用资源，零外网 CDN 依赖；`WebViewAssetLoader` 拦截所有外部网络请求（返回 403），严格 CSP、禁用 `@JavascriptInterface`，仅通过 `WebMessagePort` 通信并自动注入应用深浅色主题变量。
- **多供应商流式 LLM 与学习增强**：
  - 原生支持 **OpenAI（及兼容接口）、Anthropic、Gemini** SSE 流式对话，支持推理强度（Reasoning Effort）调节、模型列表动态拉取、内置联网检索（`WebSearchEngine`）、上下文窗口管理与长期记忆提取。
  - API Key 采用 **Android Keystore AES-256-GCM** 本地加密存储；本地 Room 数据库持久化（预留 UUID 与软删除墓碑字段）及 SHA-256 附件去重。
- **全局悬浮窗与框选截屏提问**：
  - 可拖动吸边悬浮球 + 复用同一 GenUI 引擎的紧凑悬浮窗，支持区域框选截屏（Android 14+ 兼容）与连续多图提问、内联拍照（`InlineCameraSheet`）以及后台生成保活服务（`GenerationKeepAliveService`）。
- **Ivory Tide 极简阅读美学**：
  - 去气泡化书页式排版，手机单栏与平板双栏自适应布局，集成原生 JLaTeXMath 数学排版与代码块高亮。

### 模块架构

| 模块 | 职责 |
| :--- | :--- |
| `:core-design` | Ivory Tide 设计系统、去气泡排版规范、思考态光球、原生 `JLatexMathEngine` 与 WebView 主题变量导出 |
| `:core-llm` | OpenAI / 兼容接口 / Anthropic / Gemini 流式适配、推理强度控制、模型拉取与联网搜索 |
| `:core-genui` | 流式围栏状态机、纯 Kotlin 安全表达式引擎、Compose 声明式 GenUI 渲染器、原生 3D 绘图与离线加固 WebView 沙箱 |
| `:core-data` | Room 本地持久化、Android Keystore AES-256-GCM 密钥存储、DataStore 偏好与 SHA-256 图片去重存储 |
| `:feature-chat` | 进程共享 `ChatCoordinator`、Markdown/数学公式渲染、手机/平板自适应界面、内联拍照、上下文管理与长期记忆 |
| `:feature-overlay` | 吸边悬浮球、悬浮聊天与 GenUI 渲染、区域框选截屏与无障碍截屏助手 |
| `:app` | 应用入口、后台生成保活服务、权限引导与离线前端库（KaTeX / Chart.js / Three.js）打包 |

延伸阅读：[架构说明](docs/ARCHITECTURE.md) · [GenUI Protocol v1 规范](docs/GENUI_PROTOCOL.md) · [设计规范](DESIGN.md) · [已知限制](docs/KNOWN_LIMITATIONS.md) · [第三方开源致谢](THIRD_PARTY_NOTICES.md)

### 本地构建与测试

环境要求：JDK 17、Android Studio Ladybug (2024.2+) 或 Gradle 8.9+、Android SDK 35（`minSdk = 26`）。

```bash
# 运行 LLM、GenUI 协议/表达式引擎与聊天模块单元测试
gradle :core-llm:testDebugUnitTest :core-genui:testDebugUnitTest :feature-chat:testDebugUnitTest

# 构建 Debug APK
gradle :app:assembleDebug

# 构建 Release APK
gradle :app:assembleRelease
```

> 提示：当前仓库使用系统 Gradle 8.9 构建；如需使用 `./gradlew`，可在本地执行一次 `gradle wrapper --gradle-version 8.9` 生成启动脚本。

### 开源许可与致谢

本项目采用 [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE) 开源许可，相关开源组件与架构致谢详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English

**An open-source Generative UI (GenUI) AI learning companion for Android.**

Lumina (LuminaLearn) goes beyond static chat walls. Models can seamlessly mix Markdown, math notation, and **live interactive teaching widgets** in a single response—with instant local parameter recalculation on slider drags (zero extra API calls), offline sandboxed 3D/physics visualizations, and a system-wide **floating overlay with on-demand region screenshot Q&A**, wrapped in the calm **Ivory Tide** editorial design language.

### Download & Install

- **Direct APK**: Grab the latest APK from [GitHub Releases](https://github.com/JJJJJacobbbbb/lumina/releases/latest) (Android 8.0 / API 26+).
- **Obtainium**: Add `https://github.com/JJJJJacobbbbb/lumina` in [Obtainium](https://github.com/ImranR98/Obtainium) to track and install future updates automatically.

### Key Features (v2.9.2 · Ivory Tide)

- **Dual-Tier Generative UI Engine (`GenUI Protocol v1`)**:
  - **Native Declarative Widgets (`genui-v1`)**: Rendered natively in Jetpack Compose (`slider`, interactive `plot` with touch crosshair readout, `canvas/svg`, native 3D plotting via `Plot3DRenderer`, `playback` animation timers). Powered by a pure Kotlin recursive-descent `SafeExpressionEngine` (`sin/cos/fftMag/linspace`, bounded AST depth & evaluation step budget) so scrubbing sliders recalculates locally with zero extra LLM requests.
  - **Hardened Zero-CDN Sandbox (`genui-html-v1`)**: Bundles **KaTeX, Chart.js, and Three.js** offline inside app assets. `WebViewAssetLoader` blocks all external network requests (HTTP 403), enforces strict CSP, disables `@JavascriptInterface`, communicates strictly via `WebMessagePort`, and injects light/dark theme CSS variables automatically.
- **Multi-Provider Streaming LLM & Study Memory**:
  - Native SSE streaming for **OpenAI (and OpenAI-compatible endpoints), Anthropic, and Gemini**, with reasoning effort controls, dynamic model fetching, built-in web search (`WebSearchEngine`), context window management, and long-term memory extraction.
  - API keys encrypted locally via **Android Keystore AES-256-GCM**; Room persistence (with sync-ready UUID & soft-delete tombstones) and SHA-256 deduplicated attachment storage.
- **System-Wide Floating Overlay & Region Screenshot Q&A**:
  - Edge-snapping floating orb and compact overlay sharing the exact same chat & GenUI engine, Android 14+ compatible region screenshot capture, inline camera capture (`InlineCameraSheet`), and foreground generation keep-alive (`GenerationKeepAliveService`).
- **Ivory Tide Editorial UI**:
  - Bubbleless bookish typography, adaptive phone single-pane & tablet split-pane layouts, native JLaTeXMath rendering, and syntax-aware code blocks.

### Module Architecture

| Module | Responsibility |
| :--- | :--- |
| `:core-design` | Ivory Tide design system, bubbleless typography, thinking orb, native `JLatexMathEngine`, and WebView CSS token export |
| `:core-llm` | OpenAI / Compatible / Anthropic / Gemini SSE providers, reasoning effort, model fetcher, and built-in web search |
| `:core-genui` | Streaming fence parser, pure Kotlin `SafeExpressionEngine`, Compose declarative GenUI renderer, 3D plot renderer, and offline WebView sandbox |
| `:core-data` | Room database, Android Keystore AES-256-GCM secret storage, DataStore preferences, and SHA-256 deduplicated attachment store |
| `:feature-chat` | Process-shared `ChatCoordinator`, Markdown/math rendering, phone/tablet adaptive UI, inline camera, context window & long-term memory |
| `:feature-overlay` | Edge-snapping floating orb, overlay chat & GenUI stage, region screenshot overlay, and accessibility screenshot helper |
| `:app` | App entry point, foreground keep-alive service, permission onboarding, and offline frontend libraries (KaTeX / Chart.js / Three.js) |

Further reading: [Architecture](docs/ARCHITECTURE.md) · [GenUI Protocol v1 Spec](docs/GENUI_PROTOCOL.md) · [Design System](DESIGN.md) · [Known Limitations](docs/KNOWN_LIMITATIONS.md) · [Third-Party Notices](THIRD_PARTY_NOTICES.md)

### Build & Test Locally

Requirements: JDK 17, Android Studio Ladybug (2024.2+) or Gradle 8.9+, Android SDK 35 (`minSdk = 26`).

```bash
# Run unit tests for LLM providers, GenUI parser/expression engine, and chat modules
gradle :core-llm:testDebugUnitTest :core-genui:testDebugUnitTest :feature-chat:testDebugUnitTest

# Build Debug APK
gradle :app:assembleDebug

# Build Release APK
gradle :app:assembleRelease
```

> Note: This repository builds with system Gradle 8.9. If you prefer `./gradlew`, run `gradle wrapper --gradle-version 8.9` locally to generate the wrapper scripts.

### License & Attribution

Licensed under the [GNU Affero General Public License v3.0 (AGPL-3.0)](LICENSE). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for open-source attributions.
