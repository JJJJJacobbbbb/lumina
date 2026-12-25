package com.genui.learn.core.genui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Isolated per-component runtime state store keyed by "$messageId:$segmentId".
 * Survives LazyColumn recycling without persisting ephemeral UI state across cold restarts.
 */
class GenUiStateStore {
    private val scopes = ConcurrentHashMap<String, MutableStateFlow<Map<String, ExprValue>>>()

    fun scopeFlow(scopeKey: String, spec: GenUiSpec): StateFlow<Map<String, ExprValue>> =
        scopes.getOrPut(scopeKey) {
            MutableStateFlow(GenUiValidator.initialEnv(spec))
        }.asStateFlow()

    fun update(scopeKey: String, spec: GenUiSpec, key: String, value: ExprValue) {
        val flow = scopes.getOrPut(scopeKey) { MutableStateFlow(GenUiValidator.initialEnv(spec)) }
        val next = flow.value.toMutableMap()
        next[key] = value
        flow.value = next
    }

    fun applyAction(scopeKey: String, spec: GenUiSpec, action: ActionDef, dtSeconds: Double = 0.0) {
        val flow = scopes.getOrPut(scopeKey) { MutableStateFlow(GenUiValidator.initialEnv(spec)) }
        if (action.resetAll) {
            flow.value = GenUiValidator.initialEnv(spec)
            return
        }
        val current = flow.value.toMutableMap()
        val evalEnv = computeFullEnv(spec, current, dtSeconds)
        for ((k, rawElem) in action.set) {
            try {
                val prim = rawElem as? JsonPrimitive
                val evaluated: ExprValue = when {
                    prim != null && !prim.isString && prim.booleanOrNull != null -> ExprValue.Bool(prim.booleanOrNull!!)
                    prim != null && !prim.isString && prim.doubleOrNull != null -> ExprValue.Num(prim.doubleOrNull!!)
                    else -> {
                        val expr = prim?.content ?: rawElem.toString()
                        SafeExpressionEngine.evaluate(expr, evalEnv)
                    }
                }
                val def = spec.state[k]
                current[k] = if (def != null && evaluated is ExprValue.Num) {
                    var v = evaluated.v
                    def.min?.let { v = maxOf(v, it) }
                    def.max?.let { v = minOf(v, it) }
                    ExprValue.Num(v)
                } else {
                    evaluated
                }
            } catch (_: Exception) {
                // Guard against malformed runtime tick expressions
            }
        }
        for ((k, delta) in action.inc) {
            val base = current[k]?.asDouble() ?: 0.0
            var nextVal = base + delta
            val def = spec.state[k]
            if (def != null) {
                def.min?.let { nextVal = maxOf(nextVal, it) }
                def.max?.let { nextVal = minOf(nextVal, it) }
            }
            current[k] = ExprValue.Num(nextVal)
        }
        flow.value = current
    }

    fun reset(scopeKey: String, spec: GenUiSpec) {
        scopes[scopeKey]?.value = GenUiValidator.initialEnv(spec)
    }

    fun clearAll() {
        scopes.clear()
    }

    companion object {
        fun computeFullEnv(
            spec: GenUiSpec,
            state: Map<String, ExprValue>,
            dtSeconds: Double = 0.0,
        ): Map<String, ExprValue> {
            val env = state.toMutableMap()
            env["dt"] = ExprValue.Num(dtSeconds)
            for ((k, expr) in spec.derived) {
                try {
                    env[k] = SafeExpressionEngine.evaluate(expr, env)
                } catch (_: Exception) {
                    env[k] = ExprValue.Num(Double.NaN)
                }
            }
            return env
        }
    }
}
