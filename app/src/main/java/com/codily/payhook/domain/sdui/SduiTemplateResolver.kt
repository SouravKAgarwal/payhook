package com.codily.payhook.domain.sdui

/**
 * Resolves `@str:key` string overrides and `{{binding.key}}` dynamic data placeholders.
 */
object SduiTemplateResolver {

    // Escape both opening and closing braces because Android's ICU regex engine rejects literal `}`.
    private val PLACEHOLDER_REGEX = Regex("""\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}""")
    private const val STRING_REF_PREFIX = "@str:"

    fun resolve(
        rawTemplate: String,
        bundleStrings: Map<String, String>,
        context: SduiBindingContext,
    ): String {
        val unreferenced = if (rawTemplate.startsWith(STRING_REF_PREFIX)) {
            val key = rawTemplate.removePrefix(STRING_REF_PREFIX).trim()
            bundleStrings[key] ?: rawTemplate
        } else {
            rawTemplate
        }
        if (!unreferenced.contains("{{")) return unreferenced
        return PLACEHOLDER_REGEX.replace(unreferenced) { match ->
            val tokenKey = match.groupValues[1]
            context.lookupRaw(tokenKey).ifEmpty { bundleStrings[tokenKey].orEmpty() }
        }
    }
}
