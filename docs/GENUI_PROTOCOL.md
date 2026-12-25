# GenUI Protocol v1 规范文档

## 1. 流式封装（Stream Framing）
大模型可在同一条回答中自由混排 Markdown、LaTeX 与两类受控组件围栏：
- 声明式原生组件：使用 ```` ```genui-v1 ```` 包裹单个 JSON 对象（默认首选，原生 Compose 渲染，性能最佳）。
- 动态沙箱组件：使用 ```` ```genui-html-v1 ```` 包裹受限 HTML/CSS/JS 片段（用于 3D、物理碰撞、多步算法动画等复杂场景）。

客户端 `GenUiStreamParser` 在流式阶段检测到围栏开头后立即切入离屏缓冲并展示轻量骨架占位，待闭合围栏到达并通过 `GenUiValidator` 校验后再原子渲染，杜绝原始代码泄露与页面闪烁。

## 2. 声明式协议 Schema (`genui-v1`)
- `version`: `"1.0"`
- `title` / `subtitle`: 可选简短标题
- `state`: 局部状态字典 `{ name: { type: "number"|"boolean"|"string", initial, min?, max?, step? } }`
- `derived`: 派生计算字典 `{ name: "安全表达式" }`，每次状态变化在客户端本地实时重算，零 API 请求。
- `timer`: 可选动画驱动 `{ enabled: "表达式", fps: 5..60, onTick: { stateKey: "表达式(可用 dt)" } }`，组件滑出视口时自动暂停。
- `root`: 声明式节点树（最大深度 14，最大节点 180），支持 `visibleIf` 条件渲染：
  - 布局：`column`、`row`、`grid`、`card`、`collapsible`、`divider`、`spacer`
  - 内容：`heading`、`text`、`caption`、`metric`、`table`、`code`、`badge`、`legend`、`callout`（支持 `{{expr}}` 插值）
  - 图形：`plot`（`line`/`bar`/`scatter`，支持触摸十字线读取数值）、`canvas`/`svg`（`line`/`arrow`/`circle`/`rect`/`point`/`label`/`polyline`/`polygon`）
  - 交互：`slider`、`button`、`checkbox`、`radio`、`select`、`segmented`、`input`、`playback`

## 3. 安全表达式白名单 (`SafeExpressionEngine`)
纯 Kotlin 递归下降 Pratt 解析器，硬性限制：AST 最大深度 32、单数组上限 2048、单次求值预算 60,000 步。
内置函数：`sin, cos, tan, asin, acos, atan, atan2, sinh, cosh, tanh, exp, ln, log10, log2, sqrt, cbrt, abs, sign, floor, ceil, round, min, max, clamp, pow, mod, lerp, pi, e, tau, range, linspace, map, filter, sum, avg, len, get, fftMag`。

## 4. 动态组件沙箱安全红线 (`genui-html-v1`)
- 离线打包 KaTeX、Chart.js、Three.js 至 `/assets/genui/libs/`，通过 `WebViewAssetLoader` 提供服务。
- `shouldInterceptRequest` 仅放行 `https://appassets.androidplatform.net`，拒绝所有外网请求（返回 403）。
- 严格 CSP + 禁用文件/存储访问 + 禁用 `@JavascriptInterface`，仅通过 `WebMessagePort` 接收 `resize` 与 `error` 事件。
- 自动注入应用主题 CSS 变量（`--ui-fg`、`--ui-accent`、`--ui-border` 等），无缝融合深浅色界面。
