package com.codily.payhook.domain.sdui

/**
 * Runtime state snapshot evaluated against SDUI `visibleIf` / `enabledIf` conditions
 * and `{{binding}}` template placeholders.
 */
data class SduiBindingContext(
    val role: String = "STANDALONE",
    val flags: Map<String, Boolean> = emptyMap(),
    val strings: Map<String, String> = emptyMap(),
    val numbers: Map<String, Double> = emptyMap(),
) {
    fun lookupRaw(key: String): String {
        return strings[key]
            ?: flags[key]?.toString()
            ?: numbers[key]?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
            ?: ""
    }

    fun lookupNumber(key: String): Double? {
        return numbers[key]
            ?: strings[key]?.toDoubleOrNull()
            ?: flags[key]?.let { if (it) 1.0 else 0.0 }
    }
}

object SduiConditionEvaluator {

    fun isVisible(
        roleVisibility: List<String>?,
        visibleIf: SduiCondition?,
        ctx: SduiBindingContext,
    ): Boolean {
        // Studio labels the store owner as Admin. Keep existing OWNER bundles valid.
        if (!roleVisibility.isNullOrEmpty() && roleVisibility.none {
                it.equals(ctx.role, ignoreCase = true) ||
                    (ctx.role == "OWNER" && it.equals("ADMIN", ignoreCase = true))
            }
        ) {
            return false
        }
        return evaluate(visibleIf, ctx)
    }

    fun evaluate(condition: SduiCondition?, ctx: SduiBindingContext): Boolean {
        return when (condition) {
            null, is SduiCondition.Always -> true
            is SduiCondition.Eq -> ctx.lookupRaw(condition.key).equals(condition.value, ignoreCase = true)
            is SduiCondition.Neq -> !ctx.lookupRaw(condition.key).equals(condition.value, ignoreCase = true)
            is SduiCondition.In -> {
                val actual = ctx.lookupRaw(condition.key)
                condition.values.any { it.equals(actual, ignoreCase = true) }
            }
            is SduiCondition.Gt -> (ctx.lookupNumber(condition.key) ?: 0.0) > condition.threshold
            is SduiCondition.Lt -> (ctx.lookupNumber(condition.key) ?: 0.0) < condition.threshold
            is SduiCondition.IsBlank -> ctx.lookupRaw(condition.key).isBlank()
            is SduiCondition.IsNotBlank -> ctx.lookupRaw(condition.key).isNotBlank()
            is SduiCondition.And -> condition.conditions.all { evaluate(it, ctx) }
            is SduiCondition.Or -> condition.conditions.any { evaluate(it, ctx) }
            is SduiCondition.Not -> !evaluate(condition.condition, ctx)
        }
    }
}
