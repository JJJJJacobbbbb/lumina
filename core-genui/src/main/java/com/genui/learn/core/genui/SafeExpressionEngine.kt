package com.genui.learn.core.genui

import kotlin.math.*

sealed interface ExprValue {
    data class Num(val v: Double) : ExprValue
    data class Bool(val v: Boolean) : ExprValue
    data class Str(val v: String) : ExprValue
    data class Arr(val items: List<ExprValue>) : ExprValue

    fun asDouble(): Double = when (this) {
        is Num -> v
        is Bool -> if (v) 1.0 else 0.0
        is Str -> v.toDoubleOrNull() ?: 0.0
        is Arr -> items.size.toDouble()
    }

    fun asBool(): Boolean = when (this) {
        is Bool -> v
        is Num -> v != 0.0 && !v.isNaN()
        is Str -> v.isNotEmpty()
        is Arr -> items.isNotEmpty()
    }

    fun asDisplayString(): String = when (this) {
        is Num -> if (v.isNaN() || v.isInfinite()) "—" else {
            val rounded = round(v)
            if (abs(v - rounded) < 1e-9 && abs(v) < 1e12) rounded.toLong().toString()
            else String.format(java.util.Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
        }
        is Bool -> if (v) "true" else "false"
        is Str -> v
        is Arr -> "[${items.take(8).joinToString(", ") { it.asDisplayString() }}${if (items.size > 8) ", …" else ""}]"
    }
}

class ExprException(message: String) : RuntimeException(message)

object SafeExpressionEngine {
    const val MAX_AST_DEPTH = 32
    const val MAX_ARRAY_LEN = 2048
    const val MAX_OPS = 60_000

    private enum class TokType {
        NUM, STR, IDENT,
        PLUS, MINUS, STAR, SLASH, PERCENT, CARET,
        LT, LE, GT, GE, EQ, NE, AND, OR, BANG,
        QMARK, COLON, ARROW,
        LPAREN, RPAREN, LBRACKET, RBRACKET, COMMA, DOT,
        EOF
    }

    private data class Tok(val type: TokType, val text: String)

    sealed interface ExprNode {
        data class Lit(val value: ExprValue) : ExprNode
        data class Var(val name: String) : ExprNode
        data class Unary(val op: String, val operand: ExprNode) : ExprNode
        data class Binary(val op: String, val left: ExprNode, val right: ExprNode) : ExprNode
        data class Ternary(val cond: ExprNode, val thenExpr: ExprNode, val elseExpr: ExprNode) : ExprNode
        data class Call(val name: String, val args: List<ExprNode>) : ExprNode
        data class ArrayLit(val elements: List<ExprNode>) : ExprNode
        data class Lambda(val param: String, val body: ExprNode) : ExprNode
    }

    private fun tokenize(src: String): List<Tok> {
        val out = mutableListOf<Tok>()
        var i = 0
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c.isWhitespace() || c == ';' -> i++
                c.isDigit() || (c == '.' && i + 1 < n && src[i + 1].isDigit()) -> {
                    val start = i
                    while (i < n && (src[i].isDigit() || src[i] == '.')) i++
                    if (i < n && (src[i] == 'e' || src[i] == 'E')) {
                        i++
                        if (i < n && (src[i] == '+' || src[i] == '-')) i++
                        while (i < n && src[i].isDigit()) i++
                    }
                    out.add(Tok(TokType.NUM, src.substring(start, i)))
                }
                c == '\'' || c == '"' -> {
                    val quote = c
                    i++
                    val sb = StringBuilder()
                    while (i < n && src[i] != quote) {
                        if (src[i] == '\\' && i + 1 < n) {
                            i++
                            sb.append(src[i++])
                        } else {
                            sb.append(src[i++])
                        }
                    }
                    if (i >= n) throw ExprException("Unterminated string literal")
                    i++
                    out.add(Tok(TokType.STR, sb.toString()))
                }
                c.isLetter() || c == '_' || c == '$' -> {
                    val start = i
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '$')) i++
                    val rawIdent = src.substring(start, i)
                    // Gracefully strip JS "Math." prefix (e.g. Math.sin, Math.PI, Math.abs)
                    if (rawIdent == "Math" && i < n && src[i] == '.') {
                        i++ // skip '.'
                    } else {
                        out.add(Tok(TokType.IDENT, rawIdent))
                    }
                }
                c == '*' && i + 1 < n && src[i + 1] == '*' -> { out.add(Tok(TokType.CARET, "**")); i += 2 }
                c == '-' && i + 1 < n && src[i + 1] == '>' -> { out.add(Tok(TokType.ARROW, "->")); i += 2 }
                c == '=' && i + 1 < n && src[i + 1] == '>' -> { out.add(Tok(TokType.ARROW, "=>")); i += 2 }
                c == '<' && i + 1 < n && src[i + 1] == '=' -> { out.add(Tok(TokType.LE, "<=")); i += 2 }
                c == '>' && i + 1 < n && src[i + 1] == '=' -> { out.add(Tok(TokType.GE, ">=")); i += 2 }
                c == '=' && i + 2 < n && src[i + 1] == '=' && src[i + 2] == '=' -> { out.add(Tok(TokType.EQ, "==")); i += 3 }
                c == '!' && i + 2 < n && src[i + 1] == '=' && src[i + 2] == '=' -> { out.add(Tok(TokType.NE, "!=")); i += 3 }
                c == '=' && i + 1 < n && src[i + 1] == '=' -> { out.add(Tok(TokType.EQ, "==")); i += 2 }
                c == '!' && i + 1 < n && src[i + 1] == '=' -> { out.add(Tok(TokType.NE, "!=")); i += 2 }
                c == '&' && i + 1 < n && src[i + 1] == '&' -> { out.add(Tok(TokType.AND, "&&")); i += 2 }
                c == '|' && i + 1 < n && src[i + 1] == '|' -> { out.add(Tok(TokType.OR, "||")); i += 2 }
                else -> {
                    val tt = when (c) {
                        '+' -> TokType.PLUS
                        '-' -> TokType.MINUS
                        '*' -> TokType.STAR
                        '/' -> TokType.SLASH
                        '%' -> TokType.PERCENT
                        '^' -> TokType.CARET
                        '<' -> TokType.LT
                        '>' -> TokType.GT
                        '!' -> TokType.BANG
                        '?' -> TokType.QMARK
                        ':' -> TokType.COLON
                        '(' -> TokType.LPAREN
                        ')' -> TokType.RPAREN
                        '[' -> TokType.LBRACKET
                        ']' -> TokType.RBRACKET
                        ',' -> TokType.COMMA
                        '.' -> TokType.DOT
                        else -> throw ExprException("Unexpected character '$c'")
                    }
                    out.add(Tok(tt, c.toString()))
                    i++
                }
            }
        }
        out.add(Tok(TokType.EOF, ""))
        return out
    }

    private class Parser(private val toks: List<Tok>) {
        private var pos = 0
        private var depth = 0

        private fun peek(offset: Int = 0): Tok = toks.getOrElse(pos + offset) { toks.last() }
        private fun next(): Tok = toks[pos++]
        private fun match(type: TokType): Boolean {
            if (peek().type == type) { pos++; return true }
            return false
        }
        private fun expect(type: TokType): Tok {
            if (peek().type != type) throw ExprException("Expected $type but got ${peek().type} ('${peek().text}')")
            return next()
        }

        fun parse(): ExprNode {
            val expr = parseExpr()
            if (peek().type != TokType.EOF) throw ExprException("Unexpected trailing token '${peek().text}'")
            return expr
        }

        private fun parseExpr(): ExprNode {
            if (++depth > MAX_AST_DEPTH) throw ExprException("Expression exceeds max AST depth ($MAX_AST_DEPTH)")
            return try {
                // Lambda: ident -> expr  OR  (ident) -> expr / (ident) => expr
                if (peek().type == TokType.IDENT && peek(1).type == TokType.ARROW) {
                    val param = next().text
                    next() // -> or =>
                    ExprNode.Lambda(param, parseExpr())
                } else if (
                    peek().type == TokType.LPAREN &&
                    peek(1).type == TokType.IDENT &&
                    peek(2).type == TokType.RPAREN &&
                    peek(3).type == TokType.ARROW
                ) {
                    next() // (
                    val param = next().text
                    next() // )
                    next() // -> or =>
                    ExprNode.Lambda(param, parseExpr())
                } else {
                    parseTernary()
                }
            } finally {
                depth--
            }
        }

        private fun parseTernary(): ExprNode {
            val cond = parseOr()
            return if (match(TokType.QMARK)) {
                val thenE = parseExpr()
                expect(TokType.COLON)
                val elseE = parseExpr()
                ExprNode.Ternary(cond, thenE, elseE)
            } else cond
        }

        private fun parseOr(): ExprNode {
            var left = parseAnd()
            while (match(TokType.OR)) left = ExprNode.Binary("||", left, parseAnd())
            return left
        }

        private fun parseAnd(): ExprNode {
            var left = parseEquality()
            while (match(TokType.AND)) left = ExprNode.Binary("&&", left, parseEquality())
            return left
        }

        private fun parseEquality(): ExprNode {
            var left = parseComparison()
            while (peek().type == TokType.EQ || peek().type == TokType.NE) {
                val op = next().text
                left = ExprNode.Binary(op, left, parseComparison())
            }
            return left
        }

        private fun parseComparison(): ExprNode {
            var left = parseAdd()
            while (peek().type in listOf(TokType.LT, TokType.LE, TokType.GT, TokType.GE)) {
                val op = next().text
                left = ExprNode.Binary(op, left, parseAdd())
            }
            return left
        }

        private fun parseAdd(): ExprNode {
            var left = parseMul()
            while (peek().type == TokType.PLUS || peek().type == TokType.MINUS) {
                val op = next().text
                left = ExprNode.Binary(op, left, parseMul())
            }
            return left
        }

        private fun parseMul(): ExprNode {
            var left = parsePower()
            while (peek().type in listOf(TokType.STAR, TokType.SLASH, TokType.PERCENT)) {
                val op = next().text
                left = ExprNode.Binary(op, left, parsePower())
            }
            return left
        }

        private fun parsePower(): ExprNode {
            val base = parseUnary()
            return if (match(TokType.CARET)) {
                ExprNode.Binary("^", base, parsePower())
            } else base
        }

        private fun parseUnary(): ExprNode {
            if (match(TokType.MINUS)) return ExprNode.Unary("-", parseUnary())
            if (match(TokType.PLUS)) return parseUnary()
            if (match(TokType.BANG)) return ExprNode.Unary("!", parseUnary())
            return parsePostfix()
        }

        private fun parsePostfix(): ExprNode {
            var node = parsePrimary()
            while (true) {
                when {
                    match(TokType.LBRACKET) -> {
                        val idx = parseExpr()
                        expect(TokType.RBRACKET)
                        node = ExprNode.Call("get", listOf(node, idx))
                    }
                    match(TokType.DOT) -> {
                        val prop = expect(TokType.IDENT).text
                        if (match(TokType.LPAREN)) {
                            val callArgs = mutableListOf<ExprNode>(node)
                            if (peek().type != TokType.RPAREN) {
                                callArgs.add(parseExpr())
                                while (match(TokType.COMMA)) callArgs.add(parseExpr())
                            }
                            expect(TokType.RPAREN)
                            node = ExprNode.Call(prop, callArgs)
                        } else if (prop == "length" || prop == "size") {
                            node = ExprNode.Call("len", listOf(node))
                        } else {
                            throw ExprException("Unsupported property '.$prop'")
                        }
                    }
                    else -> return node
                }
            }
        }

        private fun parsePrimary(): ExprNode {
            val t = peek()
            return when (t.type) {
                TokType.NUM -> {
                    next()
                    ExprNode.Lit(ExprValue.Num(t.text.toDoubleOrNull() ?: throw ExprException("Invalid number ${t.text}")))
                }
                TokType.STR -> {
                    next()
                    ExprNode.Lit(ExprValue.Str(t.text))
                }
                TokType.IDENT -> {
                    next()
                    when (t.text) {
                        "true" -> ExprNode.Lit(ExprValue.Bool(true))
                        "false" -> ExprNode.Lit(ExprValue.Bool(false))
                        "pi", "PI" -> ExprNode.Lit(ExprValue.Num(PI))
                        "e", "E" -> ExprNode.Lit(ExprValue.Num(E))
                        "tau", "TAU" -> ExprNode.Lit(ExprValue.Num(2.0 * PI))
                        else -> {
                            if (match(TokType.LPAREN)) {
                                val args = mutableListOf<ExprNode>()
                                if (peek().type != TokType.RPAREN) {
                                    args.add(parseExpr())
                                    while (match(TokType.COMMA)) args.add(parseExpr())
                                }
                                expect(TokType.RPAREN)
                                ExprNode.Call(t.text, args)
                            } else {
                                ExprNode.Var(t.text.removePrefix("$"))
                            }
                        }
                    }
                }
                TokType.LPAREN -> {
                    next()
                    val e = parseExpr()
                    expect(TokType.RPAREN)
                    e
                }
                TokType.LBRACKET -> {
                    next()
                    val els = mutableListOf<ExprNode>()
                    if (peek().type != TokType.RBRACKET) {
                        els.add(parseExpr())
                        while (match(TokType.COMMA)) els.add(parseExpr())
                    }
                    expect(TokType.RBRACKET)
                    ExprNode.ArrayLit(els)
                }
                else -> throw ExprException("Unexpected token '${t.text}'")
            }
        }
    }

    private const val MAX_AST_CACHE = 256
    private val astCache = object : LinkedHashMap<String, ExprNode>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ExprNode>?): Boolean =
            size > MAX_AST_CACHE
    }

    fun parse(expression: String): ExprNode {
        if (expression.length > 4096) throw ExprException("Expression too long")
        synchronized(astCache) {
            astCache[expression]?.let { return it }
        }
        val parsed = Parser(tokenize(expression)).parse()
        synchronized(astCache) {
            astCache[expression] = parsed
        }
        return parsed
    }

    fun evaluate(expression: String, env: Map<String, ExprValue>): ExprValue {
        val node = parse(expression)
        val budget = intArrayOf(0)
        return evalNode(node, env, budget)
    }

    private fun tick(budget: IntArray) {
        if (++budget[0] > MAX_OPS) throw ExprException("Expression exceeded operation budget ($MAX_OPS)")
    }

    private fun evalNode(node: ExprNode, env: Map<String, ExprValue>, budget: IntArray): ExprValue {
        tick(budget)
        return when (node) {
            is ExprNode.Lit -> node.value
            is ExprNode.Var -> env[node.name] ?: ExprValue.Num(0.0)
            is ExprNode.ArrayLit -> {
                if (node.elements.size > MAX_ARRAY_LEN) throw ExprException("Array exceeds max length")
                ExprValue.Arr(node.elements.map { evalNode(it, env, budget) })
            }
            is ExprNode.Lambda -> throw ExprException("Lambda can only be used inside map/filter")
            is ExprNode.Unary -> {
                val v = evalNode(node.operand, env, budget)
                when (node.op) {
                    "-" -> ExprValue.Num(-v.asDouble())
                    "!" -> ExprValue.Bool(!v.asBool())
                    else -> throw ExprException("Unknown unary op ${node.op}")
                }
            }
            is ExprNode.Ternary -> {
                if (evalNode(node.cond, env, budget).asBool()) evalNode(node.thenExpr, env, budget)
                else evalNode(node.elseExpr, env, budget)
            }
            is ExprNode.Binary -> {
                if (node.op == "&&") {
                    return ExprValue.Bool(evalNode(node.left, env, budget).asBool() && evalNode(node.right, env, budget).asBool())
                }
                if (node.op == "||") {
                    return ExprValue.Bool(evalNode(node.left, env, budget).asBool() || evalNode(node.right, env, budget).asBool())
                }
                val l = evalNode(node.left, env, budget)
                val r = evalNode(node.right, env, budget)
                when (node.op) {
                    "+" -> if (l is ExprValue.Str || r is ExprValue.Str) ExprValue.Str(l.asDisplayString() + r.asDisplayString())
                           else ExprValue.Num(l.asDouble() + r.asDouble())
                    "-" -> ExprValue.Num(l.asDouble() - r.asDouble())
                    "*" -> ExprValue.Num(l.asDouble() * r.asDouble())
                    "/" -> {
                        val rd = r.asDouble()
                        ExprValue.Num(if (rd == 0.0) Double.NaN else l.asDouble() / rd)
                    }
                    "%" -> {
                        val rd = r.asDouble()
                        ExprValue.Num(if (rd == 0.0) Double.NaN else l.asDouble() % rd)
                    }
                    "^" -> ExprValue.Num(l.asDouble().pow(r.asDouble()))
                    "<" -> ExprValue.Bool(l.asDouble() < r.asDouble())
                    "<=" -> ExprValue.Bool(l.asDouble() <= r.asDouble())
                    ">" -> ExprValue.Bool(l.asDouble() > r.asDouble())
                    ">=" -> ExprValue.Bool(l.asDouble() >= r.asDouble())
                    "==" -> ExprValue.Bool(if (l is ExprValue.Str && r is ExprValue.Str) l.v == r.v else abs(l.asDouble() - r.asDouble()) < 1e-9)
                    "!=" -> ExprValue.Bool(if (l is ExprValue.Str && r is ExprValue.Str) l.v != r.v else abs(l.asDouble() - r.asDouble()) >= 1e-9)
                    else -> throw ExprException("Unknown binary op ${node.op}")
                }
            }
            is ExprNode.Call -> evalCall(node.name, node.args, env, budget)
        }
    }

    private fun evalCall(name: String, args: List<ExprNode>, env: Map<String, ExprValue>, budget: IntArray): ExprValue {
        // Higher-order array functions
        if (name == "map" || name == "filter" || (name == "count" && args.size == 2)) {
            if (args.size != 2) throw ExprException("$name requires 2 arguments (array, x -> expr)")
            val arr = evalNode(args[0], env, budget) as? ExprValue.Arr
                ?: throw ExprException("$name first argument must be array")
            // Accept native lambdas (x -> expr / x => expr), quoted lambda strings ("x -> expr"),
            // quoted body strings ("sin(2*PI*f0*x)"), and bare body expressions (sin(2*PI*f0*x)).
            val explicitParam: String?
            val bodyNode: ExprNode
            when (val second = args[1]) {
                is ExprNode.Lambda -> {
                    explicitParam = second.param
                    bodyNode = second.body
                }
                is ExprNode.Lit -> {
                    val strExpr = (second.value as? ExprValue.Str)?.v
                        ?: throw ExprException("$name second argument must be lambda (x -> expr) or expression string")
                    val parsed = parse(strExpr)
                    if (parsed is ExprNode.Lambda) {
                        explicitParam = parsed.param
                        bodyNode = parsed.body
                    } else {
                        explicitParam = null
                        bodyNode = parsed
                    }
                }
                else -> {
                    explicitParam = null
                    bodyNode = second
                }
            }
            val sourceVarName = (args[0] as? ExprNode.Var)?.name
            val implicitLoopVars = if (explicitParam == null) {
                buildList {
                    for (candidate in listOf("x", "t", "v", "it", "item", "val", "value", "n", "k", "i", "f")) {
                        if (candidate !in env || env[candidate] is ExprValue.Arr) add(candidate)
                    }
                    if (sourceVarName != null && sourceVarName !in this) add(sourceVarName)
                }
            } else {
                emptyList()
            }
            val localEnv = env.toMutableMap()
            return if (name == "map") {
                val res = ArrayList<ExprValue>(arr.items.size)
                for (item in arr.items) {
                    if (explicitParam != null) {
                        localEnv[explicitParam] = item
                    } else {
                        for (vName in implicitLoopVars) localEnv[vName] = item
                    }
                    res.add(evalNode(bodyNode, localEnv, budget))
                }
                ExprValue.Arr(res)
            } else if (name == "filter") {
                val res = ArrayList<ExprValue>()
                for (item in arr.items) {
                    if (explicitParam != null) {
                        localEnv[explicitParam] = item
                    } else {
                        for (vName in implicitLoopVars) localEnv[vName] = item
                    }
                    if (evalNode(bodyNode, localEnv, budget).asBool()) res.add(item)
                }
                ExprValue.Arr(res)
            } else {
                var matched = 0
                for (item in arr.items) {
                    if (explicitParam != null) {
                        localEnv[explicitParam] = item
                    } else {
                        for (vName in implicitLoopVars) localEnv[vName] = item
                    }
                    if (evalNode(bodyNode, localEnv, budget).asBool()) matched++
                }
                ExprValue.Num(matched.toDouble())
            }
        }

        val vals = args.map { evalNode(it, env, budget) }
        fun num(i: Int): Double = vals.getOrNull(i)?.asDouble() ?: 0.0

        return when (name) {
            "sin" -> ExprValue.Num(sin(num(0)))
            "cos" -> ExprValue.Num(cos(num(0)))
            "tan" -> ExprValue.Num(tan(num(0)))
            "asin" -> ExprValue.Num(asin(num(0).coerceIn(-1.0, 1.0)))
            "acos" -> ExprValue.Num(acos(num(0).coerceIn(-1.0, 1.0)))
            "atan" -> ExprValue.Num(atan(num(0)))
            "atan2" -> ExprValue.Num(atan2(num(0), num(1)))
            "sinh" -> ExprValue.Num(sinh(num(0)))
            "cosh" -> ExprValue.Num(cosh(num(0)))
            "tanh" -> ExprValue.Num(tanh(num(0)))
            "exp" -> ExprValue.Num(exp(num(0)))
            "ln", "log" -> ExprValue.Num(ln(num(0)))
            "log10" -> ExprValue.Num(log10(num(0)))
            "log2" -> ExprValue.Num(log2(num(0)))
            "sqrt" -> ExprValue.Num(sqrt(num(0).coerceAtLeast(0.0)))
            "cbrt" -> ExprValue.Num(cbrt(num(0)))
            "abs" -> ExprValue.Num(abs(num(0)))
            "sign" -> ExprValue.Num(sign(num(0)))
            "floor" -> ExprValue.Num(floor(num(0)))
            "ceil" -> ExprValue.Num(ceil(num(0)))
            "round" -> {
                val v = num(0)
                val digits = num(1).toInt().coerceIn(0, 8)
                val factor = 10.0.pow(digits)
                ExprValue.Num(round(v * factor) / factor)
            }
            "min" -> ExprValue.Num(vals.minOfOrNull { it.asDouble() } ?: 0.0)
            "max" -> ExprValue.Num(vals.maxOfOrNull { it.asDouble() } ?: 0.0)
            "clamp" -> ExprValue.Num(num(0).coerceIn(num(1), num(2)))
            "pow" -> ExprValue.Num(num(0).pow(num(1)))
            "mod" -> {
                val m = num(1)
                if (m == 0.0) ExprValue.Num(Double.NaN) else ExprValue.Num(((num(0) % m) + m) % m)
            }
            "lerp" -> ExprValue.Num(num(0) + (num(1) - num(0)) * num(2))
            "rand" -> {
                val idx = num(0)
                val seed = if (vals.size >= 2) num(1) else 0.0
                ExprValue.Num(deterministicUniform(idx, seed))
            }
            "randn" -> {
                val idx = num(0)
                val seed = if (vals.size >= 2) num(1) else 0.0
                val u1 = deterministicUniform(idx * 2.0 + 1.0, seed).coerceAtLeast(1e-12)
                val u2 = deterministicUniform(idx * 2.0 + 2.0, seed)
                ExprValue.Num(sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2))
            }
            "randSeeded" -> {
                val seed = num(0)
                val n = num(1).toInt().coerceIn(1, MAX_ARRAY_LEN)
                ExprValue.Arr(List(n) { i ->
                    tick(budget)
                    ExprValue.Num(deterministicUniform(i.toDouble(), seed))
                })
            }
            "randnSeeded" -> {
                val seed = num(0)
                val n = num(1).toInt().coerceIn(1, MAX_ARRAY_LEN)
                ExprValue.Arr(List(n) { i ->
                    tick(budget)
                    val u1 = deterministicUniform(i * 2.0 + 1.0, seed).coerceAtLeast(1e-12)
                    val u2 = deterministicUniform(i * 2.0 + 2.0, seed)
                    ExprValue.Num(sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2))
                })
            }
            "count" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(0.0)
                ExprValue.Num(arr.items.count { it.asBool() }.toDouble())
            }
            "range" -> {
                val start = num(0)
                val end = num(1)
                val step = if (vals.size >= 3) num(2) else 1.0
                if (step <= 0.0) throw ExprException("range step must be > 0")
                val out = mutableListOf<ExprValue>()
                var cur = start
                while (cur <= end + 1e-9) {
                    if (out.size >= MAX_ARRAY_LEN) throw ExprException("range exceeds max length ($MAX_ARRAY_LEN)")
                    out.add(ExprValue.Num(cur))
                    cur += step
                    tick(budget)
                }
                ExprValue.Arr(out)
            }
            "linspace" -> {
                val start = num(0)
                val end = num(1)
                val count = num(2).toInt().coerceIn(2, MAX_ARRAY_LEN)
                val step = (end - start) / (count - 1)
                ExprValue.Arr(List(count) { i -> ExprValue.Num(start + i * step) })
            }
            "len" -> {
                val a = vals.firstOrNull()
                ExprValue.Num(when (a) {
                    is ExprValue.Arr -> a.items.size.toDouble()
                    is ExprValue.Str -> a.v.length.toDouble()
                    else -> 0.0
                })
            }
            "sum" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(0.0)
                ExprValue.Num(arr.items.sumOf { it.asDouble() })
            }
            "avg" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(0.0)
                ExprValue.Num(if (arr.items.isEmpty()) 0.0 else arr.items.sumOf { it.asDouble() } / arr.items.size)
            }
            "get" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(0.0)
                val idx = num(1).toInt()
                arr.items.getOrElse(idx) { ExprValue.Num(0.0) }
            }
            "sinc" -> {
                val x = num(0)
                ExprValue.Num(if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x))
            }
            "hypot" -> ExprValue.Num(hypot(num(0), num(1)))
            "trunc" -> ExprValue.Num(truncate(num(0)))
            "deg2rad" -> ExprValue.Num(num(0) * PI / 180.0)
            "rad2deg" -> ExprValue.Num(num(0) * 180.0 / PI)
            "toFixed" -> {
                val v = num(0)
                val digits = num(1).toInt().coerceIn(0, 8)
                ExprValue.Str(String.format(java.util.Locale.US, "%.${digits}f", v))
            }
            "Number", "parseFloat" -> ExprValue.Num(num(0))
            "parseInt" -> ExprValue.Num(truncate(num(0)))
            "String" -> ExprValue.Str(vals.firstOrNull()?.asDisplayString().orEmpty())
            "zeros" -> {
                val count = num(0).toInt().coerceIn(0, MAX_ARRAY_LEN)
                ExprValue.Arr(List(count) { ExprValue.Num(0.0) })
            }
            "ones" -> {
                val count = num(0).toInt().coerceIn(0, MAX_ARRAY_LEN)
                ExprValue.Arr(List(count) { ExprValue.Num(1.0) })
            }
            "concat" -> {
                val out = mutableListOf<ExprValue>()
                for (v in vals) {
                    if (v is ExprValue.Arr) out.addAll(v.items) else out.add(v)
                    if (out.size > MAX_ARRAY_LEN) throw ExprException("concat exceeds max length ($MAX_ARRAY_LEN)")
                }
                ExprValue.Arr(out)
            }
            "slice" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Arr(emptyList())
                val sz = arr.items.size
                val startRaw = num(1).toInt()
                val start = (if (startRaw < 0) sz + startRaw else startRaw).coerceIn(0, sz)
                val endRaw = if (vals.size >= 3) num(2).toInt() else sz
                val end = (if (endRaw < 0) sz + endRaw else endRaw).coerceIn(start, sz)
                ExprValue.Arr(arr.items.subList(start, end))
            }
            "fftMag" -> {
                // Lightweight positive-frequency DFT magnitude for signal/spectrum visualizations
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Arr(emptyList())
                val samples = arr.items.take(256).map { it.asDouble() }
                val n = samples.size
                if (n < 2) return ExprValue.Arr(emptyList())
                val half = n / 2
                val out = ArrayList<ExprValue>(half)
                for (k in 0 until half) {
                    var re = 0.0
                    var im = 0.0
                    val coeff = -2.0 * PI * k / n
                    for (t in 0 until n) {
                        val angle = coeff * t
                        re += samples[t] * cos(angle)
                        im += samples[t] * sin(angle)
                    }
                    tick(budget)
                    out.add(ExprValue.Num(hypot(re, im) * 2.0 / n))
                }
                ExprValue.Arr(out)
            }
            "cumsum" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Arr(emptyList())
                var acc = 0.0
                val out = ArrayList<ExprValue>(arr.items.size)
                for (item in arr.items) {
                    acc += item.asDouble()
                    out.add(ExprValue.Num(acc))
                }
                ExprValue.Arr(out)
            }
            "diff" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Arr(emptyList())
                if (arr.items.size < 2) return ExprValue.Arr(emptyList())
                val out = ArrayList<ExprValue>(arr.items.size - 1)
                for (i in 1 until arr.items.size) {
                    out.add(ExprValue.Num(arr.items[i].asDouble() - arr.items[i - 1].asDouble()))
                }
                ExprValue.Arr(out)
            }
            "rms" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(abs(num(0)))
                if (arr.items.isEmpty()) return ExprValue.Num(0.0)
                val meanSq = arr.items.sumOf { val v = it.asDouble(); v * v } / arr.items.size
                ExprValue.Num(sqrt(meanSq))
            }
            "peak" -> {
                val arr = vals.firstOrNull() as? ExprValue.Arr ?: return ExprValue.Num(abs(num(0)))
                val pk = arr.items.maxOfOrNull { abs(it.asDouble()) } ?: 0.0
                ExprValue.Num(pk)
            }
            "db", "dB" -> {
                when (val first = vals.firstOrNull()) {
                    is ExprValue.Arr -> ExprValue.Arr(first.items.map {
                        ExprValue.Num(20.0 * log10(abs(it.asDouble()).coerceAtLeast(1e-12)))
                    })
                    else -> ExprValue.Num(20.0 * log10(abs(num(0)).coerceAtLeast(1e-12)))
                }
            }
            else -> throw ExprException("Function '$name' is not allowed")
        }
    }

    private fun deterministicUniform(x: Double, seed: Double): Double {
        val h = sin(x * 12.9898 + seed * 78.233 + 0.1234567) * 43758.5453123
        val frac = h - floor(h)
        return if (frac.isFinite()) frac.coerceIn(0.0, 0.999999999) else 0.5
    }
}
