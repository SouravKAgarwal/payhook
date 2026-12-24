package com.codily.payhook.domain.sdui

import java.net.URI

sealed interface SduiValidationResult {
    data object Valid : SduiValidationResult
    data class Invalid(val reason: String) : SduiValidationResult
}

/**
 * Validates incoming remote SDUI payloads before caching or applying them to the Compose UI.
 */
object SduiValidator {

    private val REQUIRED_SCREEN_IDS = listOf(
        SduiScreenId.TAB_HOME,
        SduiScreenId.TAB_ACTIVITY,
        SduiScreenId.TAB_COLLECT,
        SduiScreenId.TAB_DEVICES,
        SduiScreenId.TAB_SETTINGS,
        SduiScreenId.ONBOARDING_ROLE,
        SduiScreenId.LOCK_OVERLAY,
    )

    fun validate(
        bundle: SduiBundle,
        installedVersionCode: Long,
    ): SduiValidationResult {
        if (bundle.schemaVersion != SduiBundle.CURRENT_SCHEMA_VERSION) {
            return SduiValidationResult.Invalid("Unsupported schemaVersion=${bundle.schemaVersion}")
        }
        if (bundle.minAppVersionCode > installedVersionCode) {
            return SduiValidationResult.Invalid(
                "Bundle requires app version >= ${bundle.minAppVersionCode} (installed $installedVersionCode)",
            )
        }
        if (bundle.navigation.bottomNav.tabs.isEmpty()) {
            return SduiValidationResult.Invalid("Bottom navigation tabs cannot be empty")
        }
        for (requiredScreen in REQUIRED_SCREEN_IDS) {
            if (!bundle.screens.containsKey(requiredScreen)) {
                return SduiValidationResult.Invalid("Missing required screen '$requiredScreen'")
            }
        }
        for ((iconId, icon) in bundle.icons) {
            if ((icon.viewportWidth <= 0f) || (icon.viewportHeight <= 0f)) {
                return SduiValidationResult.Invalid("Invalid viewport on icon '$iconId'")
            }
            if (icon.paths.isEmpty() && icon.groups.isEmpty()) {
                return SduiValidationResult.Invalid("Icon '$iconId' has no paths or groups")
            }
        }
        for ((screenId, screen) in bundle.screens) {
            val nodeError = validateNode(screen.root)
            if (nodeError != null) {
                return SduiValidationResult.Invalid("Screen '$screenId': $nodeError")
            }
        }
        return SduiValidationResult.Valid
    }

    private fun validateNode(node: SduiNode): String? {
        if (node.id.isBlank()) return "Node id cannot be blank"
        val actionError = when (node) {
            is SduiNode.CardNode -> validateAction(node.onClick)
            is SduiNode.BannerNode -> validateAction(node.onAction) ?: validateAction(node.onClick)
            is SduiNode.EmptyStateNode -> validateAction(node.onAction)
            is SduiNode.KeyValueRowNode -> validateAction(node.onTrailingClick)
            is SduiNode.QrImageNode -> validateAction(node.onClick)
            is SduiNode.ButtonNode -> validateAction(node.onClick)
            is SduiNode.IconButtonNode -> validateAction(node.onClick)
            is SduiNode.ActionTileNode -> validateAction(node.onClick)
            is SduiNode.ClickableRowNode -> validateAction(node.onClick)
            is SduiNode.QuickActionGridNode -> node.tiles.firstNotNullOfOrNull { validateAction(it.onClick) }
            else -> null
        }
        if (actionError != null) return actionError

        val children = when (node) {
            is SduiNode.ColumnNode -> node.children
            is SduiNode.RowNode -> node.children
            is SduiNode.BoxNode -> node.children
            is SduiNode.FlowRowNode -> node.children
            is SduiNode.CardNode -> node.children
            is SduiNode.CollapsibleSectionNode -> node.children
            else -> emptyList()
        }
        for (child in children) {
            val childError = validateNode(child)
            if (childError != null) return childError
        }
        return null
    }

    fun isSafeExternalUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return try {
            val uri = URI(trimmed)
            !uri.host.isNullOrBlank() && uri.userInfo.isNullOrEmpty()
        } catch (_: Exception) {
            false
        }
    }

    private fun validateAction(action: SduiAction?): String? {
        if (action is SduiAction.OpenUrl && !isSafeExternalUrl(action.url)) {
            return "Unsafe open_url target"
        }
        return null
    }
}
