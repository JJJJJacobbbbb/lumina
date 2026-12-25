package com.genui.learn.core.llm

/**
 * Unified thinking / reasoning effort selector across OpenAI, Anthropic, Gemini,
 * and OpenAI-compatible relays.
 */
enum class ReasoningEffort(
    val wireValue: String?,
    val label: String,
) {
    DEFAULT(null, "默认"),
    LOW("low", "low"),
    HIGH("high", "high"),
    XHIGH("xhigh", "xhigh"),
    MAX("max", "max");

    companion object {
        fun fromWire(raw: String?): ReasoningEffort {
            if (raw.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.wireValue.equals(raw.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}

data class ModelReasoningProfile(
    /** Non-default levels supported by this model (always excludes DEFAULT, which is always allowed). */
    val supportedLevels: List<ReasoningEffort>,
    /** Optional short Chinese hint explaining support boundaries in the picker UI. */
    val hint: String? = null,
) {
    val isSupported: Boolean get() = supportedLevels.isNotEmpty()
}

/**
 * Capability-aware reasoning effort resolver.
 * Prevents HTTP 400 errors on models that reject reasoning_effort or unsupported tiers (e.g. xhigh/max),
 * while staying permissive for unknown/custom relay models.
 */
object ReasoningCapabilityResolver {

    fun resolve(providerType: LlmProviderType, modelId: String?): ModelReasoningProfile {
        val m = modelId?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) {
            return ModelReasoningProfile(
                supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX),
            )
        }

        // 1. Explicitly non-reasoning models -> disable effort to avoid API 400 errors
        val explicitlyUnsupported = (
            m.startsWith("gpt-3.5") ||
                m.startsWith("gpt-4o") ||
                m.startsWith("gpt-4-turbo") ||
                m.startsWith("gpt-4.1") ||
                m == "gpt-4" ||
                m.startsWith("claude-3-5") ||
                m.startsWith("claude-3.5") ||
                m.startsWith("claude-3-opus") ||
                m.startsWith("claude-3-sonnet") ||
                m.startsWith("claude-3-haiku") ||
                m.startsWith("gemini-1.") ||
                (m.startsWith("gemini-2.0") && !m.contains("thinking")) ||
                m == "deepseek-chat" ||
                (m.startsWith("deepseek-v3") && !m.contains("thinking") && !m.contains("reason")) ||
                m.startsWith("llama-3") ||
                m.startsWith("mistral-")
            )
        if (explicitlyUnsupported) {
            return ModelReasoningProfile(
                supportedLevels = emptyList(),
                hint = "当前模型不支持调节思考强度",
            )
        }

        // 2. Anthropic Claude 3.7 / 4.x (native or via relay): supports low / high / xhigh / max
        if (providerType == LlmProviderType.ANTHROPIC ||
            m.contains("claude-3-7") || m.contains("claude-3.7") ||
            m.contains("claude-4") || m.contains("claude-sonnet-4") ||
            m.contains("claude-opus-4") || m.contains("claude-haiku-4")
        ) {
            return ModelReasoningProfile(
                supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX),
                hint = null,
            )
        }

        // 3. Gemini 2.5 / 3 / thinking models (native or via relay): supports low / high / xhigh / max
        if (providerType == LlmProviderType.GEMINI ||
            m.contains("gemini-2.5") || m.contains("gemini-3") || m.contains("thinking")
        ) {
            return ModelReasoningProfile(
                supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX),
                hint = null,
            )
        }

        // 4. OpenAI xhigh-capable models (gpt-5.2+, gpt-5-pro, o3-pro, codex)
        if (m.contains("gpt-5.2") || m.contains("gpt-5.3") || m.contains("gpt-5.4") ||
            m.contains("gpt-5-pro") || m.contains("o3-pro") || m.contains("codex")
        ) {
            return ModelReasoningProfile(
                supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH),
                hint = "该模型支持至 xhigh",
            )
        }

        // 5. Standard reasoning models (o1/o3/o4, base gpt-5, deepseek-r1/reasoner, qwq/qwen3, grok, glm-z1)
        if (m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") ||
            m.startsWith("gpt-5") ||
            m.contains("deepseek-r1") || m.contains("deepseek-reasoner") ||
            m.contains("qwq") || m.contains("qwen3") ||
            m.contains("grok-3-mini") || m.contains("grok-4") ||
            m.contains("glm-4.5") || m.contains("glm-z1") ||
            m.contains("kimi-k2")
        ) {
            return ModelReasoningProfile(
                supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH),
                hint = "该模型支持至 high",
            )
        }

        // 6. Unknown / custom relay model: allow all 4 levels, default to DEFAULT (not sent unless chosen)
        return ModelReasoningProfile(
            supportedLevels = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX),
            hint = "自定义模型，若接口不支持请切回默认",
        )
    }

    /**
     * Resolves the safe effective effort to send over the wire:
     * - Returns null if requested is DEFAULT or model does not support reasoning effort.
     * - Automatically clamps down to the highest supported tier if the user selected a higher tier
     *   (e.g. xhigh/max -> high on a low/high-only model).
     */
    fun resolveEffective(
        providerType: LlmProviderType,
        modelId: String?,
        requested: ReasoningEffort,
    ): ReasoningEffort? {
        if (requested == ReasoningEffort.DEFAULT) return null
        val profile = resolve(providerType, modelId)
        if (!profile.isSupported) return null
        if (requested in profile.supportedLevels) return requested
        // Clamp to highest supported tier below or equal to requested
        val order = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX)
        val reqIdx = order.indexOf(requested)
        for (i in reqIdx downTo 0) {
            if (order[i] in profile.supportedLevels) return order[i]
        }
        return profile.supportedLevels.lastOrNull()
    }
}
