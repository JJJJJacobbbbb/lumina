package com.genui.learn.core.genui

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class SafeExpressionEngineTest {
    @Test
    fun evaluatesMathAndDerivedSignalArrays() {
        val env = mapOf(
            "f1" to ExprValue.Num(4.0),
            "amp" to ExprValue.Num(2.0),
        )
        val scalar = SafeExpressionEngine.evaluate("round(amp * sin(pi / 6), 3)", env).asDouble()
        assertEquals(1.0, scalar, 1e-6)

        val xs = SafeExpressionEngine.evaluate("linspace(0, 1, 64)", env) as ExprValue.Arr
        assertEquals(64, xs.items.size)

        val ys = SafeExpressionEngine.evaluate("map(xs, x -> sin(2 * pi * f1 * x))", env + ("xs" to xs)) as ExprValue.Arr
        val spectrum = SafeExpressionEngine.evaluate("fftMag(ys)", mapOf("ys" to ys)) as ExprValue.Arr
        assertEquals(32, spectrum.items.size)
        val peakBin = spectrum.items.indices.maxByOrNull { spectrum.items[it].asDouble() }
        assertEquals(4, peakBin)
    }

    @Test(expected = ExprException::class)
    fun rejectsDisallowedFunctions() {
        SafeExpressionEngine.evaluate("eval('1+1')", emptyMap())
    }

    @Test(expected = ExprException::class)
    fun rejectsExcessiveArraySize() {
        SafeExpressionEngine.evaluate("range(0, 10000, 1)", emptyMap())
    }

    @Test(expected = ExprException::class)
    fun rejectsDeepAstNesting() {
        val deep = "(".repeat(40) + "1" + ")".repeat(40)
        SafeExpressionEngine.evaluate(deep, emptyMap())
    }

    @Test
    fun supportsJsArrowAndQuotedExpressionsInMapAndFilter() {
        val t = SafeExpressionEngine.evaluate("linspace(0, 1, 5)", emptyMap()) as ExprValue.Arr
        val env = mapOf("f0" to ExprValue.Num(1.0), "t" to t)

        // JS fat arrow
        val fatArrow = SafeExpressionEngine.evaluate("map(t, x => sin(2 * PI * f0 * x))", env) as ExprValue.Arr
        assertEquals(5, fatArrow.items.size)
        assertEquals(1.0, fatArrow.items[1].asDouble(), 1e-6)

        // Quoted expression using x
        val quotedX = SafeExpressionEngine.evaluate("map(t, \"sin(2 * PI * f0 * x)\")", env) as ExprValue.Arr
        assertEquals(5, quotedX.items.size)
        assertEquals(1.0, quotedX.items[1].asDouble(), 1e-6)

        // Quoted expression reusing array variable name t as element variable
        val quotedT = SafeExpressionEngine.evaluate("map(t, \"sin(2 * PI * f0 * t)\")", env) as ExprValue.Arr
        assertEquals(5, quotedT.items.size)
        assertEquals(-1.0, quotedT.items[3].asDouble(), 1e-6)

        // Quoted lambda string
        val quotedLambda = SafeExpressionEngine.evaluate("map(t, \"u -> u * 2\")", env) as ExprValue.Arr
        assertEquals(1.0, quotedLambda.items[2].asDouble(), 1e-6)

        // Quoted filter expression
        val filtered = SafeExpressionEngine.evaluate("filter(t, \"x >= 0.5\")", env) as ExprValue.Arr
        assertEquals(3, filtered.items.size)
    }

    @Test
    fun supportsJsIdiomsAndDeterministicNoise() {
        assertEquals(8.0, SafeExpressionEngine.evaluate("2 ** 3", emptyMap()).asDouble(), 1e-6)
        assertTrue(SafeExpressionEngine.evaluate("'AM' === 'AM' && 'AM' !== 'DSB'", emptyMap()).asBool())
        assertEquals(1.0, SafeExpressionEngine.evaluate("Math.sin(Math.PI / 2)", emptyMap()).asDouble(), 1e-6)
        val r1 = SafeExpressionEngine.evaluate("rand(5, 1)", emptyMap()).asDouble()
        val r2 = SafeExpressionEngine.evaluate("rand(5, 1)", emptyMap()).asDouble()
        assertEquals(r1, r2, 1e-12)
        assertTrue(r1 in 0.0..1.0)
        val g = SafeExpressionEngine.evaluate("randn(12, 3)", emptyMap()).asDouble()
        assertTrue(g.isFinite())
    }

    @Test
    fun validatesFlexibleJsonOptionsArraysAndTrailingCommas() {
        val json = """
            {
              "version": "1.0",
              "state": {
                "mode": {"type": "string", "initial": "AM"},
                "seed": {"type": "number", "initial": 1},
              },
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "select",
                    "bind": "mode",
                    "options": [{"label": "AM 常规调幅", "value": "AM"}, {"label": "DSB", "value": "DSB"}],
                  },
                  {
                    "type": "button",
                    "label": "重采样",
                    "onClick": {"set": {"seed": 2}},
                  },
                  {
                    "type": "plot",
                    "series": [{"kind": "stem", "x": [0, 5, 10], "y": [0, 0.5, 1.0]}],
                  },
                  {
                    "type": "callout",
                    "content": "兼容 content 字段",
                  },
                ]
              }
            }
        """.trimIndent()
        val res = GenUiValidator.validateDeclarative(json)
        assertTrue("Expected valid spec, got: $res", res is ValidationResult.Valid)
    }

    @Test
    fun supportsPostfixIndexingMethodsAndSignalBuiltins() {
        val t = SafeExpressionEngine.evaluate("linspace(0, 1, 5)", emptyMap()) as ExprValue.Arr
        val env = mapOf("t" to t)
        assertEquals(0.25, SafeExpressionEngine.evaluate("t[1]", env).asDouble(), 1e-6)
        assertEquals(5.0, SafeExpressionEngine.evaluate("t.length", env).asDouble(), 1e-6)
        val mapped = SafeExpressionEngine.evaluate("t.map((x) => x * 2);", env) as ExprValue.Arr
        assertEquals(2.0, mapped.items[4].asDouble(), 1e-6)
        assertEquals("3.14", SafeExpressionEngine.evaluate("PI.toFixed(2)", env).asDisplayString())
        assertEquals(1.0, SafeExpressionEngine.evaluate("sinc(0)", env).asDouble(), 1e-6)
        assertEquals(0.0, SafeExpressionEngine.evaluate("sinc(1)", env).asDouble(), 1e-6)
    }

    @Test
    fun recoversMessyLlmJsonCommentsAliasesAndUnclosedFence() {
        val messy = """
            ```genui-v1
            // AI added a comment before JSON
            {
              "version": 1,
              "state": { "f0": 3, "fs": { "initial": 8, "min": "1", "max": "20" } },
              "derived": { "n": 100 },
              "root": [
                { "type": "chart", "height": "220px", "xAxis": {"min": "0", "max": "1"}, "series": [{"x": [0, 1], "y": [0, 1]}] },
                { "type": "kpi", "label": "频率", "value": 3 },
                { "type": "alert", "content": "提示正文" },
                { "type": "table", "headers": ["A", "B"], "rows": [[1, 2.5]] }
              ]
            }
        """.trimIndent()
        val segs = GenUiStreamParser.parse(messy, isStreaming = false)
        assertEquals(1, segs.size)
        assertTrue("Expected DeclarativeComponent, got: ${segs.first()}", segs.first() is MessageSegment.DeclarativeComponent)
    }

    @Test
    fun supportsSeededMonteCarloAndCountAndIncAction() {
        val u1 = SafeExpressionEngine.evaluate("randSeeded(7, 50)", emptyMap()) as ExprValue.Arr
        val u2 = SafeExpressionEngine.evaluate("randSeeded(7, 50)", emptyMap()) as ExprValue.Arr
        val u3 = SafeExpressionEngine.evaluate("randSeeded(8, 50)", emptyMap()) as ExprValue.Arr
        assertEquals(50, u1.items.size)
        assertEquals(u1.items[0].asDouble(), u2.items[0].asDouble(), 1e-12)
        assertNotEquals(u1.items[0].asDouble(), u3.items[0].asDouble())

        val g = SafeExpressionEngine.evaluate("randnSeeded(1, 200)", emptyMap()) as ExprValue.Arr
        assertEquals(200, g.items.size)
        val posCount = SafeExpressionEngine.evaluate("count(randnSeeded(1, 200), x -> x > 0)", emptyMap()).asDouble()
        assertTrue(posCount in 60.0..140.0)
        val dotCount = SafeExpressionEngine.evaluate("randnSeeded(1, 200).count(x -> x > 0)", emptyMap()).asDouble()
        assertEquals(posCount, dotCount, 1e-9)

        val specJson = """
            {
              "version": "1.0",
              "state": { "seed": { "type": "number", "initial": 1 } },
              "root": {
                "type": "column",
                "children": [
                  { "type": "button", "label": "重抽", "onClick": { "inc": { "seed": 1 } } },
                  {
                    "type": "plot",
                    "square": true,
                    "regions": [ { "xMin": "-2", "xMax": "2", "color": "green", "label": "主瓣" } ],
                    "series": [ { "kind": "stem", "x": [7, 8, 9], "y": [0.4, 1.0, 0.4], "showLabels": true } ]
                  }
                ]
              }
            }
        """.trimIndent()
        val res = GenUiValidator.validateDeclarative(specJson)
        assertTrue(res is ValidationResult.Valid)
        val spec = (res as ValidationResult.Valid).value
        val store = GenUiStateStore()
        val btn = spec.root.children[0]
        assertNotNull(btn.onClick)
        store.applyAction("s1", spec, btn.onClick!!)
        assertEquals(2.0, store.scopeFlow("s1", spec).value["seed"]!!.asDouble(), 1e-9)
        val plot = spec.root.children[1]
        assertTrue(plot.square)
        assertEquals(1, plot.regions.size)
        assertTrue(plot.series[0].showLabels)
    }

    @Test
    fun handlesSmartQuotesAndEmbeddedChineseQuotesAndFourBacktickFences() {
        val smartJson = "{ “version”: “1.0”, “root”: { “type”: “text”, “text”: “你好世界” } }"
        val res1 = GenUiValidator.validateDeclarative(smartJson)
        assertTrue("Smart-quoted JSON should parse cleanly: $res1", res1 is ValidationResult.Valid)
        assertEquals("你好世界", (res1 as ValidationResult.Valid).value.root.text)

        val embeddedChineseQuotes = """{"version":"1.0","root":{"type":"text","text":"这就是“混叠”现象"}}"""
        val res2 = GenUiValidator.validateDeclarative(embeddedChineseQuotes)
        assertTrue("Embedded Chinese quotes inside ASCII string should survive: $res2", res2 is ValidationResult.Valid)
        assertEquals("这就是“混叠”现象", (res2 as ValidationResult.Valid).value.root.text)

        val fourTick = "````GENUI-V1\n$embeddedChineseQuotes\n````"
        val segs = GenUiStreamParser.parse(fourTick, isStreaming = false)
        assertEquals(1, segs.size)
        assertTrue(segs[0] is MessageSegment.DeclarativeComponent)
    }

    @Test
    fun supportsEngineeringSignalHelpersCumsumDiffRmsPeakDb() {
        val env = emptyMap<String, ExprValue>()
        val cs = SafeExpressionEngine.evaluate("cumsum([1, 2, 3, 4])", env) as ExprValue.Arr
        assertEquals(listOf(1.0, 3.0, 6.0, 10.0), cs.items.map { it.asDouble() })

        val df = SafeExpressionEngine.evaluate("diff([1, 4, 9, 16])", env) as ExprValue.Arr
        assertEquals(listOf(3.0, 5.0, 7.0), df.items.map { it.asDouble() })

        val rmsVal = SafeExpressionEngine.evaluate("rms([3, -3, 3, -3])", env).asDouble()
        assertEquals(3.0, rmsVal, 1e-6)

        val peakVal = SafeExpressionEngine.evaluate("peak([-5, 2, 3])", env).asDouble()
        assertEquals(5.0, peakVal, 1e-6)

        val dbVal = SafeExpressionEngine.evaluate("db(10)", env).asDouble()
        assertEquals(20.0, dbVal, 1e-6)
    }
}
