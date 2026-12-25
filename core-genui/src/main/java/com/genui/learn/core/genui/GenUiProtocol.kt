package com.genui.learn.core.genui

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

@Serializable
data class GenUiSpec(
    val version: String = "1.0",
    val title: String? = null,
    val subtitle: String? = null,
    val state: Map<String, StateVarDef> = emptyMap(),
    val derived: Map<String, String> = emptyMap(),
    val timer: TimerDef? = null,
    val root: GenUiNode,
)

@Serializable
data class StateVarDef(
    val type: String = "number", // number | boolean | string
    val initial: JsonElement,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
)

@Serializable
data class TimerDef(
    val enabled: String = "playing",
    val fps: Int = 30,
    val duration: Double? = null,
    val stopWhen: String? = null,
    val onTick: Map<String, String> = emptyMap(),
)

@Serializable
data class ActionDef(
    val set: Map<String, JsonElement> = emptyMap(),
    val inc: Map<String, Double> = emptyMap(),
    val resetAll: Boolean = false,
)

@Serializable
data class AxisDef(
    val label: String? = null,
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
data class PlotSeriesDef(
    val kind: String = "line", // line | bar | scatter | area | stem | dashed | cross
    val label: String? = null,
    val x: JsonElement? = null,
    val y: JsonElement? = null,
    val fn: String? = null, // Dynamic viewport function of x, e.g. "sin(x)" for unbounded panZoom plots
    val samples: Int? = null,
    val color: String? = null,
    val showLabels: Boolean = false,
    val labels: JsonElement? = null,
)

@Serializable
data class Plot3DSeriesDef(
    val kind: String = "curve", // curve | scatter | vector | surface
    val label: String? = null,
    val x: JsonElement,
    val y: JsonElement,
    val z: JsonElement,
    val color: String? = null,
    val rows: Int? = null,
    val cols: Int? = null,
    val strokeWidth: Float? = null,
)

@Serializable
data class PlotRegionDef(
    val xMin: JsonElement? = null,
    val xMax: JsonElement? = null,
    val yMin: JsonElement? = null,
    val yMax: JsonElement? = null,
    val color: String? = null,
    val label: String? = null,
    val alpha: Float? = null,
)

@Serializable
data class PlotRefLineDef(
    val axis: String = "x", // x | y
    val value: JsonElement,
    val label: String? = null,
    val color: String? = null,
    val dashed: Boolean = true,
)

@Serializable
data class CanvasShapeDef(
    val kind: String, // line | circle | rect | arrow | point | label | polyline | polygon
    val x: JsonElement? = null,
    val y: JsonElement? = null,
    val x2: JsonElement? = null,
    val y2: JsonElement? = null,
    val r: JsonElement? = null,
    val w: JsonElement? = null,
    val h: JsonElement? = null,
    val xs: JsonElement? = null,
    val ys: JsonElement? = null,
    val text: String? = null,
    val startAngle: JsonElement? = null,
    val sweepAngle: JsonElement? = null,
    val dashed: Boolean = false,
    val align: String? = null, // left | center | right
    val color: String? = null,
    val fill: Boolean = false,
    val strokeWidth: Float = 2f,
)

@Serializable
data class GenUiNode(
    val type: String,
    val visibleIf: String? = null,
    val gap: Int? = null,
    val columns: Int? = null,
    val title: String? = null,
    val text: String? = null,
    val content: String? = null,
    val body: String? = null,
    val message: String? = null,
    val description: String? = null,
    val subtitle: String? = null,
    val label: String? = null,
    val value: String? = null,
    val unit: String? = null,
    val bind: String? = null,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val options: List<JsonElement> = emptyList(),
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val height: Int? = null,
    val width: Int? = null,
    val xAxis: AxisDef? = null,
    val yAxis: AxisDef? = null,
    val zAxis: AxisDef? = null,
    val series: List<PlotSeriesDef> = emptyList(),
    val series3d: List<Plot3DSeriesDef> = emptyList(),
    val bindYaw: String? = null,
    val bindPitch: String? = null,
    val bindZoom: String? = null,
    val yaw: Double? = null,
    val pitch: Double? = null,
    val zoom: Double? = null,
    val upAxis: String? = null,
    val regions: List<PlotRegionDef> = emptyList(),
    val refLines: List<PlotRefLineDef> = emptyList(),
    val panZoom: Boolean = false,
    val grid: JsonElement? = null,
    val showGrid: JsonElement? = null,
    val square: Boolean = false,
    val aspectRatio: Float? = null,
    val shapes: List<CanvasShapeDef> = emptyList(),
    val viewBox: List<Double> = listOf(0.0, 0.0, 100.0, 100.0),
    val onClick: ActionDef? = null,
    val bindPlaying: String? = null,
    val onStep: ActionDef? = null,
    val onReset: ActionDef? = null,
    val duration: Double? = null,
    val stopWhen: String? = null,
    val playLabel: String? = null,
    val pauseLabel: String? = null,
    val tone: String? = null, // neutral | primary | accent | blue | amber | green | red | violet
    val variant: String? = null,
    val expanded: Boolean = false,
    val children: List<GenUiNode> = emptyList(),
)

sealed interface ValidationResult<out T> {
    data class Valid<T>(val value: T) : ValidationResult<T>
    data class Invalid(val reason: String) : ValidationResult<Nothing>
}

object GenUiValidator {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        allowTrailingComma = true
        coerceInputValues = true
    }

    private val allowedNodeTypes = setOf(
        "column", "row", "grid", "card", "collapsible", "divider", "spacer",
        "heading", "text", "caption", "metric", "table", "code", "badge", "legend", "callout",
        "plot", "plot3d", "canvas", "svg",
        "slider", "button", "checkbox", "radio", "select", "segmented", "input", "playback",
    )

    private val typeAliases = mapOf(
        "box" to "column",
        "container" to "column",
        "stack" to "column",
        "vstack" to "column",
        "section" to "column",
        "group" to "column",
        "panel" to "card",
        "div" to "column",
        "hstack" to "row",
        "flex" to "row",
        "chart" to "plot",
        "graph" to "plot",
        "line_chart" to "plot",
        "linechart" to "plot",
        "scatter_plot" to "plot",
        "waveform" to "plot",
        "spectrum" to "plot",
        "3d" to "plot3d",
        "plot_3d" to "plot3d",
        "3d_plot" to "plot3d",
        "graph3d" to "plot3d",
        "chart3d" to "plot3d",
        "canvas3d" to "plot3d",
        "scene3d" to "plot3d",
        "kpi" to "metric",
        "stat" to "metric",
        "metric_card" to "metric",
        "kpi_card" to "metric",
        "paragraph" to "text",
        "markdown" to "text",
        "p" to "text",
        "span" to "text",
        "label" to "text",
        "title" to "heading",
        "header" to "heading",
        "h1" to "heading",
        "h2" to "heading",
        "h3" to "heading",
        "subtitle" to "caption",
        "footer" to "caption",
        "hint" to "caption",
        "subtext" to "caption",
        "note" to "callout",
        "alert" to "callout",
        "tip" to "callout",
        "info" to "callout",
        "banner" to "callout",
        "dropdown" to "select",
        "picker" to "select",
        "toggle" to "checkbox",
        "switch" to "checkbox",
        "tabs" to "segmented",
        "chips" to "segmented",
        "pills" to "segmented",
        "choice" to "segmented",
        "accordion" to "collapsible",
        "details" to "collapsible",
        "expandable" to "collapsible",
        "separator" to "divider",
        "hr" to "divider",
        "space" to "spacer",
        "gap" to "spacer",
        "tag" to "badge",
        "pill" to "badge",
        "chip" to "badge",
    )

    const val MAX_NODES = 180
    const val MAX_DEPTH = 14
    const val MAX_HTML_BYTES = 128 * 1024

    fun validateDeclarative(rawJson: String): ValidationResult<GenUiSpec> {
        if (rawJson.length > MAX_HTML_BYTES) {
            return ValidationResult.Invalid("Declarative JSON exceeds size limit")
        }
        val cleaned = sanitizeRawJson(rawJson)
        val rawElem = try {
            json.parseToJsonElement(cleaned)
        } catch (e: Exception) {
            return ValidationResult.Invalid("JSON 解析失败: ${e.message?.take(120)}")
        }
        val rootObj = rawElem as? JsonObject
            ?: return ValidationResult.Invalid("JSON 顶层必须是对象")
        val normalizedObj = normalizeSpecObject(rootObj)
        val spec = try {
            json.decodeFromJsonElement(GenUiSpec.serializer(), normalizedObj)
        } catch (e: Exception) {
            return ValidationResult.Invalid("JSON 结构解析失败: ${e.message?.take(120)}")
        }
        if (spec.state.size > 40 || spec.derived.size > 40) {
            return ValidationResult.Invalid("状态或派生变量数量超出限制")
        }
        // Validate node tree depth & count
        var nodeCount = 0
        fun walk(node: GenUiNode, depth: Int): String? {
            if (depth > MAX_DEPTH) return "组件嵌套深度超过上限 ($MAX_DEPTH)"
            if (++nodeCount > MAX_NODES) return "组件节点数量超过上限 ($MAX_NODES)"
            if (node.type !in allowedNodeTypes) return "未知组件类型: ${node.type}"
            for (c in node.children) {
                val err = walk(c, depth + 1)
                if (err != null) return err
            }
            return null
        }
        val err = walk(spec.root, 0)
        return if (err != null) ValidationResult.Invalid(err) else ValidationResult.Valid(spec)
    }

    /**
     * Strips JS // and /* */ comments outside string literals, replaces smart quotes,
     * escapes raw newlines inside string literals, and extracts the outermost {...} object.
     */
    private fun sanitizeRawJson(raw: String): String {
        val sb = StringBuilder(raw.length)
        var inStr = false
        var openedBySmartQuote = false
        var escaped = false
        var i = 0
        val n = raw.length
        while (i < n) {
            val c = raw[i]
            if (inStr) {
                if (escaped) {
                    sb.append(c)
                    escaped = false
                } else if (c == '\\') {
                    sb.append(c)
                    escaped = true
                } else if (c == '"' || (openedBySmartQuote && c == '”')) {
                    sb.append('"')
                    inStr = false
                    openedBySmartQuote = false
                } else if (c == '\n') {
                    sb.append("\\n")
                } else if (c == '\r') {
                    // drop raw CR inside string
                } else {
                    sb.append(c)
                }
                i++
            } else {
                when {
                    c == '"' -> {
                        inStr = true
                        openedBySmartQuote = false
                        sb.append(c)
                        i++
                    }
                    c == '“' || c == '”' -> {
                        inStr = true
                        openedBySmartQuote = true
                        sb.append('"')
                        i++
                    }
                    c == '/' && i + 1 < n && raw[i + 1] == '/' -> {
                        i += 2
                        while (i < n && raw[i] != '\n') i++
                    }
                    c == '/' && i + 1 < n && raw[i + 1] == '*' -> {
                        i += 2
                        while (i + 1 < n && !(raw[i] == '*' && raw[i + 1] == '/')) i++
                        i = (i + 2).coerceAtMost(n)
                    }
                    c == '，' -> {
                        sb.append(',')
                        i++
                    }
                    c == '：' -> {
                        sb.append(':')
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
        }
        var stripped = sb.toString().trim()
        val firstBrace = stripped.indexOf('{')
        if (firstBrace > 0) stripped = stripped.substring(firstBrace)
        // Track unclosed brackets outside strings to recover slightly truncated LLM JSON
        val stack = ArrayDeque<Char>()
        var inS = false
        var esc = false
        var lastBalancedEnd = -1
        for (idx in stripped.indices) {
            val ch = stripped[idx]
            if (inS) {
                if (esc) {
                    esc = false
                } else if (ch == '\\') {
                    esc = true
                } else if (ch == '"') {
                    inS = false
                }
            } else {
                when (ch) {
                    '"' -> inS = true
                    '{', '[' -> stack.addLast(ch)
                    '}' -> if (stack.lastOrNull() == '{') {
                        stack.removeLast()
                        if (stack.isEmpty()) lastBalancedEnd = idx
                    }
                    ']' -> if (stack.lastOrNull() == '[') {
                        stack.removeLast()
                        if (stack.isEmpty()) lastBalancedEnd = idx
                    }
                }
            }
        }
        if (lastBalancedEnd > 0) {
            return stripped.substring(0, lastBalancedEnd + 1)
        }
        if (stack.isNotEmpty() && stack.size <= 6) {
            val repaired = StringBuilder(stripped.trimEnd())
            if (inS) repaired.append('"')
            while (repaired.isNotEmpty() && (repaired.last() == ',' || repaired.last() == ':')) {
                repaired.deleteCharAt(repaired.length - 1)
            }
            while (stack.isNotEmpty()) {
                val opener = stack.removeLast()
                repaired.append(if (opener == '{') '}' else ']')
            }
            return repaired.toString()
        }
        val lastBrace = stripped.lastIndexOf('}')
        return if (lastBrace > 0) stripped.substring(0, lastBrace + 1) else stripped
    }

    private fun normalizeSpecObject(obj: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(obj)
        // Version: always normalize to "1.0"
        out["version"] = JsonPrimitive("1.0")

        // Normalize state: allow shorthand {"f0": 3} or missing type
        (obj["state"] as? JsonObject)?.let { stateObj ->
            val normState = LinkedHashMap<String, JsonElement>()
            for ((k, v) in stateObj) {
                normState[k] = when (v) {
                    is JsonPrimitive -> {
                        val inferredType = when {
                            !v.isString && v.booleanOrNull != null -> "boolean"
                            !v.isString && v.doubleOrNull != null -> "number"
                            else -> "string"
                        }
                        JsonObject(mapOf("type" to JsonPrimitive(inferredType), "initial" to v))
                    }
                    is JsonObject -> {
                        val m = LinkedHashMap<String, JsonElement>(v)
                        val initVal = m["initial"] ?: m["default"] ?: m["value"] ?: JsonPrimitive(0.0)
                        m["initial"] = initVal
                        if ("type" !in m) {
                            val p = initVal as? JsonPrimitive
                            val inferred = when {
                                p != null && !p.isString && p.booleanOrNull != null -> "boolean"
                                p != null && !p.isString && p.doubleOrNull != null -> "number"
                                else -> "string"
                            }
                            m["type"] = JsonPrimitive(inferred)
                        }
                        coerceOptionalDouble(m, "min")
                        coerceOptionalDouble(m, "max")
                        coerceOptionalDouble(m, "step")
                        JsonObject(m)
                    }
                    else -> JsonObject(mapOf("type" to JsonPrimitive("number"), "initial" to JsonPrimitive(0.0)))
                }
            }
            out["state"] = JsonObject(normState)
        }

        // Normalize derived: coerce non-string primitives/arrays to expression strings
        (obj["derived"] as? JsonObject)?.let { derObj ->
            val normDer = LinkedHashMap<String, JsonElement>()
            for ((k, v) in derObj) {
                normDer[k] = when (v) {
                    is JsonPrimitive -> JsonPrimitive(v.content)
                    else -> JsonPrimitive(v.toString())
                }
            }
            out["derived"] = JsonObject(normDer)
        }

        // Normalize timer
        (obj["timer"] as? JsonObject)?.let { tObj ->
            val m = LinkedHashMap<String, JsonElement>(tObj)
            (m["enabled"] as? JsonPrimitive)?.let { m["enabled"] = JsonPrimitive(it.content) }
            coerceOptionalInt(m, "fps")
            coerceOptionalDouble(m, "duration")
            (m["stopWhen"] as? JsonPrimitive)?.let { m["stopWhen"] = JsonPrimitive(it.content) }
            (m["onTick"] as? JsonObject)?.let { tickObj ->
                m["onTick"] = JsonObject(tickObj.mapValues { (_, tv) ->
                    JsonPrimitive((tv as? JsonPrimitive)?.content ?: tv.toString())
                })
            }
            out["timer"] = JsonObject(m)
        }

        // Normalize root: handle missing root (top-level children) or root as array
        val rawRoot = obj["root"]
        val normalizedRoot = when {
            rawRoot is JsonObject -> normalizeNodeObject(rawRoot)
            rawRoot is JsonArray -> normalizeNodeObject(JsonObject(mapOf("type" to JsonPrimitive("column"), "children" to rawRoot)))
            obj["children"] is JsonArray -> normalizeNodeObject(JsonObject(mapOf("type" to JsonPrimitive("column"), "children" to obj["children"]!!)))
            else -> JsonObject(mapOf("type" to JsonPrimitive("column"), "children" to JsonArray(emptyList())))
        }
        out["root"] = normalizedRoot
        return JsonObject(out)
    }

    private fun normalizeNodeObject(obj: JsonObject): JsonObject {
        val m = LinkedHashMap<String, JsonElement>(obj)
        val rawType = (m["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase().orEmpty()
        val hasChildren = m["children"] is JsonArray && (m["children"] as JsonArray).isNotEmpty()
        val resolvedType = when {
            rawType in allowedNodeTypes -> rawType
            rawType in typeAliases -> typeAliases.getValue(rawType)
            hasChildren -> "column"
            m["series"] is JsonArray -> "plot"
            m["rows"] is JsonArray -> "table"
            m["bind"] != null && (m["min"] != null || m["max"] != null) -> "slider"
            else -> "text"
        }
        m["type"] = JsonPrimitive(resolvedType)

        // Coerce string fields that LLMs occasionally emit as numbers/booleans
        for (strKey in listOf("visibleIf", "title", "text", "content", "body", "message", "description", "subtitle", "label", "value", "unit", "bind", "tone", "bindPlaying", "bindYaw", "bindPitch", "bindZoom", "upAxis", "stopWhen", "playLabel", "pauseLabel", "variant")) {
            val v = m[strKey]
            if (v is JsonPrimitive && !v.isString) {
                m[strKey] = JsonPrimitive(v.content)
            } else if (v != null && v !is JsonPrimitive) {
                m.remove(strKey)
            }
        }

        // Coerce Int fields
        for (intKey in listOf("gap", "columns", "height", "width")) {
            coerceOptionalInt(m, intKey)
        }
        // Coerce Double fields
        for (dblKey in listOf("min", "max", "step", "yaw", "pitch", "zoom", "duration")) {
            coerceOptionalDouble(m, dblKey)
        }
        // Coerce axis objects
        for (axisKey in listOf("xAxis", "yAxis", "zAxis")) {
            val ax = m[axisKey]
            if (ax is JsonObject) {
                val am = LinkedHashMap<String, JsonElement>(ax)
                (am["label"] as? JsonPrimitive)?.let { am["label"] = JsonPrimitive(it.content) }
                coerceOptionalDouble(am, "min")
                coerceOptionalDouble(am, "max")
                m[axisKey] = JsonObject(am)
            } else if (ax != null) {
                m.remove(axisKey)
            }
        }
        // Coerce plot3d series (accept both "series3d" and "series", and xs/ys/zs aliases)
        if (resolvedType == "plot3d") {
            val raw3d = (m["series3d"] as? JsonArray) ?: (m["series"] as? JsonArray)
            m.remove("series")
            if (raw3d != null) {
                val norm3d = raw3d.mapNotNull { elem ->
                    val so = elem as? JsonObject ?: return@mapNotNull null
                    val sm = LinkedHashMap<String, JsonElement>(so)
                    if ("x" !in sm && "xs" in sm) sm["x"] = sm.remove("xs")!!
                    if ("y" !in sm && "ys" in sm) sm["y"] = sm.remove("ys")!!
                    if ("z" !in sm && "zs" in sm) sm["z"] = sm.remove("zs")!!
                    if ("x" !in sm || "y" !in sm || "z" !in sm) return@mapNotNull null
                    if ("kind" !in sm) sm["kind"] = JsonPrimitive("curve")
                    (sm["label"] as? JsonPrimitive)?.let { sm["label"] = JsonPrimitive(it.content) }
                    (sm["color"] as? JsonPrimitive)?.let { sm["color"] = JsonPrimitive(it.content) }
                    coerceOptionalInt(sm, "rows")
                    coerceOptionalInt(sm, "cols")
                    coerceOptionalDouble(sm, "strokeWidth")
                    JsonObject(sm)
                }
                m["series3d"] = JsonArray(norm3d)
            }
        }
        // Coerce plot series (supports either x+y arrays or dynamic fn(x) expression)
        (m["series"] as? JsonArray)?.let { arr ->
            val normSeries = arr.mapNotNull { elem ->
                val so = elem as? JsonObject ?: return@mapNotNull null
                val sm = LinkedHashMap<String, JsonElement>(so)
                if ("fn" !in sm) {
                    val aliasFn = sm.remove("expr") ?: sm.remove("formula")
                    if (aliasFn is JsonPrimitive) sm["fn"] = JsonPrimitive(aliasFn.content)
                }
                val hasFn = (sm["fn"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
                if (!hasFn && ("x" !in sm || "y" !in sm)) return@mapNotNull null
                if ("kind" !in sm) sm["kind"] = JsonPrimitive("line")
                coerceOptionalInt(sm, "samples")
                (sm["label"] as? JsonPrimitive)?.let { sm["label"] = JsonPrimitive(it.content) }
                (sm["color"] as? JsonPrimitive)?.let { sm["color"] = JsonPrimitive(it.content) }
                (sm["showLabels"] as? JsonPrimitive)?.let { p0 ->
                    if (p0.isString) sm["showLabels"] = JsonPrimitive(p0.content.equals("true", ignoreCase = true))
                }
                JsonObject(sm)
            }
            m["series"] = JsonArray(normSeries)
        }
        // Support bands / highlights aliases for plot regions
        if ("regions" !in m) {
            val alias = m["bands"] ?: m["highlights"]
            if (alias is JsonArray) m["regions"] = alias
        }
        (m["square"] as? JsonPrimitive)?.let { p0 ->
            if (p0.isString) m["square"] = JsonPrimitive(p0.content.equals("true", ignoreCase = true))
        }
        if ("panZoom" !in m && m["interactive"] != null) {
            m["panZoom"] = m["interactive"]!!
        }
        (m["panZoom"] as? JsonPrimitive)?.let { p0 ->
            if (p0.isString) m["panZoom"] = JsonPrimitive(p0.content.equals("true", ignoreCase = true))
        }
        // Normalize plot refLines (also accept referenceLines alias)
        if ("refLines" !in m && m["referenceLines"] is JsonArray) {
            m["refLines"] = m["referenceLines"]!!
        }
        (m["refLines"] as? JsonArray)?.let { arr ->
            val normRefs = arr.mapNotNull { elem ->
                val ro = elem as? JsonObject ?: return@mapNotNull null
                val rm = LinkedHashMap<String, JsonElement>(ro)
                if ("value" !in rm) {
                    val xVal = rm.remove("x")
                    val yVal = rm.remove("y")
                    when {
                        xVal != null -> { rm["axis"] = JsonPrimitive("x"); rm["value"] = xVal }
                        yVal != null -> { rm["axis"] = JsonPrimitive("y"); rm["value"] = yVal }
                        else -> return@mapNotNull null
                    }
                }
                if ("axis" !in rm) rm["axis"] = JsonPrimitive("x")
                (rm["label"] as? JsonPrimitive)?.let { rm["label"] = JsonPrimitive(it.content) }
                (rm["color"] as? JsonPrimitive)?.let { rm["color"] = JsonPrimitive(it.content) }
                (rm["dashed"] as? JsonPrimitive)?.let { p0 ->
                    if (p0.isString) rm["dashed"] = JsonPrimitive(p0.content.equals("true", ignoreCase = true))
                }
                JsonObject(rm)
            }
            m["refLines"] = JsonArray(normRefs)
        }
        coerceOptionalDouble(m, "aspectRatio")
        // Coerce table headers & rows to strings
        (m["headers"] as? JsonArray)?.let { arr ->
            m["headers"] = JsonArray(arr.map { JsonPrimitive((it as? JsonPrimitive)?.content ?: it.toString()) })
        }
        (m["rows"] as? JsonArray)?.let { arr ->
            m["rows"] = JsonArray(arr.mapNotNull { rowElem ->
                val rowArr = rowElem as? JsonArray ?: return@mapNotNull null
                JsonArray(rowArr.map { JsonPrimitive((it as? JsonPrimitive)?.content ?: it.toString()) })
            })
        }
        // Coerce actions (onClick / onStep / onReset)
        for (actKey in listOf("onClick", "onStep", "onReset")) {
            val act = m[actKey]
            if (act is JsonObject) {
                if ("set" !in act && "inc" !in act && "resetAll" !in act) {
                    val target = (act["target"] as? JsonPrimitive)?.contentOrNull
                    val value = act["value"]
                    if (target != null && value != null) {
                        m[actKey] = JsonObject(mapOf("set" to JsonObject(mapOf(target to value))))
                    } else {
                        m[actKey] = JsonObject(mapOf("set" to act))
                    }
                }
            } else if (act != null) {
                m.remove(actKey)
            }
        }
        // Coerce expanded boolean
        (m["expanded"] as? JsonPrimitive)?.let { p ->
            if (p.booleanOrNull == null) m["expanded"] = JsonPrimitive(p.content.equals("true", ignoreCase = true))
        }
        // Recursively normalize children
        (m["children"] as? JsonArray)?.let { kids ->
            m["children"] = JsonArray(kids.mapNotNull { child ->
                (child as? JsonObject)?.let { normalizeNodeObject(it) }
            })
        }
        return JsonObject(m)
    }

    private fun coerceOptionalInt(m: MutableMap<String, JsonElement>, key: String) {
        val v = m[key] ?: return
        val p = v as? JsonPrimitive
        val parsed = p?.doubleOrNull?.toInt()
            ?: p?.contentOrNull?.trim()?.removeSuffix("px")?.removeSuffix("dp")?.toDoubleOrNull()?.toInt()
        if (parsed != null) m[key] = JsonPrimitive(parsed) else m.remove(key)
    }

    private fun coerceOptionalDouble(m: MutableMap<String, JsonElement>, key: String) {
        val v = m[key] ?: return
        val p = v as? JsonPrimitive
        val parsed = p?.doubleOrNull ?: p?.contentOrNull?.trim()?.toDoubleOrNull()
        if (parsed != null && parsed.isFinite()) m[key] = JsonPrimitive(parsed) else m.remove(key)
    }

    fun validateDynamicHtml(rawHtml: String): ValidationResult<String> {
        if (rawHtml.isBlank()) return ValidationResult.Invalid("动态组件内容为空")
        if (rawHtml.toByteArray().size > MAX_HTML_BYTES) {
            return ValidationResult.Invalid("动态组件代码体积超出 128KB 限制")
        }
        val lower = rawHtml.lowercase()
        val forbidden = listOf("file://", "content://", "android_asset", "window.android", "javascript:top")
        for (f in forbidden) {
            if (lower.contains(f)) return ValidationResult.Invalid("检测到禁止的安全模式: $f")
        }
        return ValidationResult.Valid(rawHtml)
    }

    fun initialEnv(spec: GenUiSpec): Map<String, ExprValue> =
        spec.state.mapValues { (_, def) ->
            val p = def.initial as? JsonPrimitive
            when (def.type.lowercase()) {
                "boolean" -> ExprValue.Bool(p?.booleanOrNull ?: false)
                "string" -> ExprValue.Str(p?.contentOrNull ?: "")
                else -> ExprValue.Num(p?.doubleOrNull ?: 0.0)
            }
        }
}

data class ResolvedOption(val label: String, val value: String)

fun JsonElement.toResolvedOption(): ResolvedOption = when (this) {
    is JsonPrimitive -> {
        val s = contentOrNull ?: toString()
        ResolvedOption(label = s, value = s)
    }
    is JsonObject -> {
        val v = (this["value"] as? JsonPrimitive)?.contentOrNull
            ?: (this["id"] as? JsonPrimitive)?.contentOrNull
            ?: (this["label"] as? JsonPrimitive)?.contentOrNull
            ?: (this["text"] as? JsonPrimitive)?.contentOrNull
            ?: toString()
        val l = (this["label"] as? JsonPrimitive)?.contentOrNull
            ?: (this["text"] as? JsonPrimitive)?.contentOrNull
            ?: (this["title"] as? JsonPrimitive)?.contentOrNull
            ?: v
        ResolvedOption(label = l, value = v)
    }
    is JsonArray -> {
        val s = toString()
        ResolvedOption(label = s, value = s)
    }
}
