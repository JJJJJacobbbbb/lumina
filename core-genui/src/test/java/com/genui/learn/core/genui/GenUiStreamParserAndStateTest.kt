package com.genui.learn.core.genui

import org.junit.Assert.*
import org.junit.Test

class GenUiStreamParserAndStateTest {
    private val validSignalJson = """
        {
          "version": "1.0",
          "title": "拍频与频谱演示",
          "state": {
            "f1": { "type": "number", "initial": 2.0, "min": 1.0, "max": 10.0 },
            "f2": { "type": "number", "initial": 5.0, "min": 1.0, "max": 10.0 }
          },
          "derived": {
            "beat": "abs(f2 - f1)",
            "xs": "linspace(0, 1, 64)",
            "ys": "map(xs, x -> sin(2*pi*f1*x) + sin(2*pi*f2*x))"
          },
          "root": {
            "type": "column",
            "children": [
              { "type": "plot", "series": [{ "kind": "line", "x": "${'$'}xs", "y": "${'$'}ys" }] },
              { "type": "slider", "label": "f1", "bind": "f1" },
              { "type": "metric", "label": "拍频", "value": "beat", "unit": "Hz" }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun streamingHidesPartialComponentAndPreventsCodeLeakage() {
        val partial = "先看公式：\n```genui-v1\n{\"version\":\"1.0\",\"title\":\"未完成"
        val segs = GenUiStreamParser.parse(partial, isStreaming = true)
        assertEquals(2, segs.size)
        assertTrue(segs[0] is MessageSegment.Markdown)
        assertEquals("先看公式：", (segs[0] as MessageSegment.Markdown).content)
        assertTrue(segs[1] is MessageSegment.PendingComponent)
    }

    @Test
    fun parsesMixedMarkdownDeclarativeAndDynamicHtml() {
        val full = """
            前文说明 ${'$'}f_{beat} = |f_2 - f_1|${'$'}
            ```genui-v1
            $validSignalJson
            ```
            再看一个 3D 沙箱示例：
            ```genui-html-v1
            <!-- title: 3D 向量演示 -->
            <canvas id="c" width="240" height="160"></canvas>
            ```
            总结完成。
        """.trimIndent()

        val segs = GenUiStreamParser.parse(full, isStreaming = false)
        assertEquals(5, segs.size)
        assertTrue(segs[0] is MessageSegment.Markdown)
        assertTrue(segs[1] is MessageSegment.DeclarativeComponent)
        assertTrue(segs[2] is MessageSegment.Markdown)
        assertTrue(segs[3] is MessageSegment.DynamicComponent)
        assertEquals("3D 向量演示", (segs[3] as MessageSegment.DynamicComponent).title)
        assertTrue(segs[4] is MessageSegment.Markdown)
    }

    @Test
    fun rejectsUnsafeDynamicHtmlAndDegradesGracefully() {
        val malicious = """
            正文不受影响
            ```genui-html-v1
            <script>fetch('file:///etc/passwd')</script>
            ```
        """.trimIndent()
        val segs = GenUiStreamParser.parse(malicious, isStreaming = false)
        assertEquals(2, segs.size)
        assertTrue(segs[0] is MessageSegment.Markdown)
        assertTrue(segs[1] is MessageSegment.ComponentError)
    }

    @Test
    fun stateStoreIsolatesComponentScopes() {
        val res = GenUiValidator.validateDeclarative(validSignalJson) as ValidationResult.Valid
        val spec = res.value
        val store = GenUiStateStore()

        store.update("msg1:comp0", spec, "f1", ExprValue.Num(8.0))
        val env1 = GenUiStateStore.computeFullEnv(spec, store.scopeFlow("msg1:comp0", spec).value)
        val env2 = GenUiStateStore.computeFullEnv(spec, store.scopeFlow("msg2:comp0", spec).value)

        assertEquals(8.0, env1["f1"]!!.asDouble(), 1e-6)
        assertEquals(3.0, env1["beat"]!!.asDouble(), 1e-6)
        assertEquals(2.0, env2["f1"]!!.asDouble(), 1e-6)
        assertEquals(3.0, env2["beat"]!!.asDouble(), 1e-6)

        store.reset("msg1:comp0", spec)
        assertEquals(2.0, store.scopeFlow("msg1:comp0", spec).value["f1"]!!.asDouble(), 1e-6)
    }

    @Test
    fun parsesFinitePlaybackAndPlot3DWithAliases() {
        val json = """
            {
              "version": "1.0",
              "title": "三维正弦螺旋与有限播放",
              "state": {
                "playing": { "type": "boolean", "initial": false },
                "angle": { "type": "number", "initial": 0.0, "min": 0.0, "max": 360.0 },
                "yaw": { "type": "number", "initial": 38.0, "min": 0.0, "max": 360.0 }
              },
              "derived": {
                "ts": "linspace(0, 12.56, 80)",
                "xs": "map(ts, t -> cos(t))",
                "ys": "map(ts, t -> sin(t))",
                "zs": "map(ts, t -> t / 4)"
              },
              "timer": {
                "enabled": "playing",
                "fps": 24,
                "duration": 6,
                "stopWhen": "angle >= 360",
                "onTick": { "angle": "min(360, angle + dt * 90)" }
              },
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "3d_plot",
                    "title": "正弦螺旋",
                    "bindYaw": "yaw",
                    "upAxis": "z",
                    "series": [
                      { "kind": "curve", "label": "螺旋线", "xs": "${'$'}xs", "ys": "${'$'}ys", "zs": "${'$'}zs" }
                    ]
                  },
                  {
                    "type": "playback",
                    "bindPlaying": "playing",
                    "playLabel": "播放一周",
                    "duration": 6,
                    "stopWhen": "angle >= 360",
                    "onReset": { "set": { "angle": 0 } }
                  }
                ]
              }
            }
        """.trimIndent()

        val res = GenUiValidator.validateDeclarative(json)
        assertTrue("Expected valid spec, got $res", res is ValidationResult.Valid)
        val spec = (res as ValidationResult.Valid).value
        assertEquals(6.0, spec.timer!!.duration!!, 1e-6)
        assertEquals("angle >= 360", spec.timer!!.stopWhen)

        val plot3dNode = spec.root.children[0]
        assertEquals("plot3d", plot3dNode.type)
        assertEquals("yaw", plot3dNode.bindYaw)
        assertEquals(1, plot3dNode.series3d.size)
        assertEquals("curve", plot3dNode.series3d[0].kind)

        val playbackNode = spec.root.children[1]
        assertEquals("playback", playbackNode.type)
        assertEquals("播放一周", playbackNode.playLabel)
        assertEquals(6.0, playbackNode.duration!!, 1e-6)
        assertEquals("angle >= 360", playbackNode.stopWhen)
    }

    @Test
    fun parsesPlotRefLinesPanZoomCanvasArcAndPrimaryButton() {
        val json = """
            {
              "version": "1.0",
              "title": "综合能力验证",
              "state": {
                "fc": { "type": "number", "initial": 5.0, "min": 1.0, "max": 20.0 }
              },
              "derived": {
                "xs": "linspace(0, 10, 40)",
                "ys": "map(xs, x -> sin(x))"
              },
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "plot",
                    "panZoom": true,
                    "refLines": [
                      { "x": "fc", "label": "截止频率", "color": "amber", "dashed": true }
                    ],
                    "series": [{ "kind": "line", "x": "${'$'}xs", "y": "${'$'}ys" }]
                  },
                  {
                    "type": "canvas",
                    "title": "旋转相量",
                    "viewBox": [0, 0, 100, 100],
                    "shapes": [
                      { "kind": "arc", "x": 50, "y": 50, "r": 20, "startAngle": 0, "sweepAngle": 90, "dashed": true },
                      { "kind": "label", "x": 50, "y": 90, "text": "相角", "align": "center" }
                    ]
                  },
                  {
                    "type": "button",
                    "label": "开始演示",
                    "tone": "primary",
                    "onClick": { "set": { "fc": 10 } }
                  }
                ]
              }
            }
        """.trimIndent()

        val res = GenUiValidator.validateDeclarative(json)
        assertTrue("Expected valid spec, got $res", res is ValidationResult.Valid)
        val spec = (res as ValidationResult.Valid).value
        val plot = spec.root.children[0]
        assertTrue(plot.panZoom)
        assertEquals(1, plot.refLines.size)
        assertEquals("x", plot.refLines[0].axis)
        assertEquals("截止频率", plot.refLines[0].label)

        val canvas = spec.root.children[1]
        assertEquals("旋转相量", canvas.title)
        assertEquals("arc", canvas.shapes[0].kind)
        assertTrue(canvas.shapes[0].dashed)
        assertEquals("center", canvas.shapes[1].align)

        val btn = spec.root.children[2]
        assertEquals("primary", btn.tone)
    }

    @Test
    fun `v270 supports dynamic fn plot series streaming title repair and math formatting`() {
        // 1. Dynamic fn(x) plot series without explicit x/y arrays
        val fnJson = """
            {
              "version": "1.0",
              "title": "无界函数画布",
              "state": { "a": { "type": "number", "initial": 1 } },
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "plot",
                    "panZoom": true,
                    "series": [
                      { "kind": "line", "label": "sin(ax)", "fn": "sin(a * x)", "samples": 200 }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val fnRes = GenUiValidator.validateDeclarative(fnJson)
        assertTrue("Expected valid fn plot spec, got $fnRes", fnRes is ValidationResult.Valid)
        val plot = (fnRes as ValidationResult.Valid).value.root.children[0]
        assertEquals("sin(a * x)", plot.series[0].fn)
        assertEquals(200, plot.series[0].samples)

        // 2. Streaming previewTitle extraction for JSON & HTML
        val streamingJson = "先看演示：\n```genui-v1\n{\"version\":\"1.0\",\"title\":\"傅里叶级数合成\",\"state\":{"
        val segsJson = GenUiStreamParser.parse(streamingJson, isStreaming = true)
        val pendingJson = segsJson.filterIsInstance<MessageSegment.PendingComponent>().single()
        assertEquals("傅里叶级数合成", pendingJson.previewTitle)

        val streamingHtml = "```genui-html-v1\n<!-- title: 弹簧振子仿真 -->\n<div>loading"
        val segsHtml = GenUiStreamParser.parse(streamingHtml, isStreaming = true)
        val pendingHtml = segsHtml.filterIsInstance<MessageSegment.PendingComponent>().single()
        assertEquals("弹簧振子仿真", pendingHtml.previewTitle)

        // 3. Malformed JSON auto-repair (Chinese punctuation outside strings + truncated brackets)
        val malformed = """{"version"："1.0"，"title"："自动修复"，"root"：{"type"："column"，"children"：[{"type"："text"，"text"："保留中文，冒号：正常"}]"""
        val repairedRes = GenUiValidator.validateDeclarative(malformed)
        assertTrue("Expected repaired spec, got $repairedRes", repairedRes is ValidationResult.Valid)
        assertEquals("自动修复", (repairedRes as ValidationResult.Valid).value.title)

        // 4. Enhanced formatComponentMath
        assertEquals("1/2", formatComponentMath("\\frac{1}{2}"))
        assertEquals("√(x²+1)", formatComponentMath("\\sqrt{x^2+1}"))
        assertEquals("360°", formatComponentMath("360^\\circ"))
        assertEquals("RMS · η ≠ 0", formatComponentMath("\\text{RMS} \\cdot \\eta \\neq 0"))
    }

    @Test
    fun `v272 strips redundant leading heading and formats complex latex cleanly`() {
        // 1. Redundant leading heading deduplication
        val dupJson = """
            {
              "version": "1.0",
              "title": "无界函数画布",
              "root": {
                "type": "column",
                "children": [
                  { "type": "heading", "text": "无界函数画布" },
                  { "type": "text", "text": "说明文字" }
                ]
              }
            }
        """.trimIndent()
        val spec = (GenUiValidator.validateDeclarative(dupJson) as ValidationResult.Valid).value
        val dedupRoot = stripRedundantLeadingHeading(spec)
        assertEquals(1, dedupRoot.children.size)
        assertEquals("text", dedupRoot.children[0].type)

        // 2. Complex LaTeX cases from stress test
        val grad = formatComponentMath("\\alpha_k = \\frac{\\partial \\mathcal{L}}{\\partial w_k}, \\beta_i \\in [0,1]")
        assertEquals("αₖ = (∂ ℒ)/(∂ wₖ), βᵢ ∈ [0,1]", grad)

        val fourier = formatComponentMath("\\mathcal{F}\\{x(t)\\} = X(f)")
        assertEquals("ℱ{x(t)} = X(f)", fourier)

        val sumStr = formatComponentMath("\\sum_{k=1}^{n} k = \\frac{n(n+1)}{2}")
        assertEquals("∑ₖ₌₁ⁿ k = (n(n+1))/2", sumStr)

        val hatStr = formatComponentMath("E(z) = \\hat{x}\\cos kz + \\hat{y}\\sin kz")
        assertFalse(hatStr.contains("\\"))
        assertTrue(hatStr.contains("cos kz") && hatStr.contains("sin kz"))

        val casesStr = formatComponentMath("f(x) = \\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}")
        assertEquals("f(x) = { x² (x ≥ 0); -x (x < 0) }", casesStr)

        val matStr = formatComponentMath("H = \\begin{pmatrix} h_{11} & h_{12} \\\\ h_{21} & h_{22} \\end{pmatrix}")
        assertEquals("H = (h₁₁, h₁₂; h₂₁, h₂₂)", matStr)

        val alignedStr = formatComponentMath("\\begin{aligned} \\nabla \\times E &= -\\frac{\\partial B}{\\partial t} \\\\ \\nabla \\times H &= J + \\frac{\\partial D}{\\partial t} \\end{aligned}")
        assertFalse(alignedStr.contains("\\"))
        assertTrue(alignedStr.contains("\n"))

        val spaceStr = formatComponentMath("f\\ (Hz)")
        assertEquals("f (Hz)", spaceStr)
    }
}
