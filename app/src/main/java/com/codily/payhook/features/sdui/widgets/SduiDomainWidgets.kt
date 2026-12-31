package com.codily.payhook.features.sdui.widgets

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codily.payhook.R
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.core.designsystem.theme.tactileClickable
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.sdui.SduiColorRef
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiPermissionItemSpec
import com.codily.payhook.features.activity.ActivityUiState
import com.codily.payhook.features.activity.UnifiedListItem
import com.codily.payhook.features.devices.DeviceDisplayRules
import com.codily.payhook.features.devices.DevicesUiState
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.shell.BiometricModality
import com.codily.payhook.features.shell.UnlockMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

data class OnboardingUiState(
    val stepIndex: Int = 1,
    val totalSteps: Int = 3,
    val joiningTeam: Boolean = false,
    val isAdminCreateAccount: Boolean = false,
    val adminEmail: String = "",
    val adminPassword: String = "",
    val adminDeviceName: String = "",
    val adminError: String? = null,
    val isAdminSubmitting: Boolean = false,
    val teamPairCode: String = "",
    val teamDeviceName: String = "",
    val teamError: String? = null,
    val isTeamSubmitting: Boolean = false,
)

data class SduiDomainBindings(
    val homeState: HomeUiState = HomeUiState(),
    val activityState: ActivityUiState = ActivityUiState(),
    val searchQuery: String = activityState.searchQuery,
    val qrState: QrUiState = QrUiState(),
    val devicesState: DevicesUiState = DevicesUiState(),
    val permissions: SystemPermissionsSnapshot = SystemPermissionsSnapshot(),
    val biometricModality: BiometricModality = BiometricModality.NONE,
    val hasFaceHardware: Boolean = false,
    val onboardingState: OnboardingUiState = OnboardingUiState(),
    val highlightedPaymentId: String? = null,
    val isActivitySearchOpen: Boolean = false,
    val onActivitySearchOpenChange: (Boolean) -> Unit = {},
    val onOpenTransactionsTab: () -> Unit = {},
    val onTransactionClick: (DisplayTransaction) -> Unit = {},
    val onSearchQueryChanged: (String) -> Unit = {},
    val onLoadMoreTransactions: () -> Unit = {},
    val onOpenFilterSheet: () -> Unit = {},
    val onJumpToMissingSetup: () -> Unit = {},
    val onEditMerchantProfile: () -> Unit = {},
    val onScanMerchantQr: () -> Unit = {},
    val onUploadMerchantQr: () -> Unit = {},
    val onOpenSetAmount: () -> Unit = {},
    val onShareQr: () -> Unit = {},
    val onExpandQrPreview: () -> Unit = {},
    val onOpenPairingDrawer: (openAdminTab: Boolean) -> Unit = {},
    val onRenameDevice: (deviceId: String, currentName: String) -> Unit = { _, _ -> },
    val onChangeDeviceRole: (ConnectedDeviceItem) -> Unit = {},
    val onRevokeDevice: (ConnectedDeviceItem) -> Unit = {},
    val onSignOutOwner: () -> Unit = {},
    val onDisconnectStore: () -> Unit = {},
    val onTogglePublishEnabled: (Boolean) -> Unit = {},
    val onClearSharedFeed: () -> Unit = {},
    val onPermissionAction: (target: String) -> Unit = {},
    val onUnlockClick: (UnlockMode) -> Unit = {},
    val onOnboardingSelectAdmin: () -> Unit = {},
    val onOnboardingSelectTeam: () -> Unit = {},
    val onOnboardingUpdate: (OnboardingUiState) -> Unit = {},
    val onOnboardingAdminSubmit: () -> Unit = {},
    val onOnboardingTeamSubmit: () -> Unit = {},
    val onOnboardingScanTeamQr: () -> Unit = {},
    val onOnboardingFinish: () -> Unit = {},
    val onOnboardingFinishLater: () -> Unit = {},
)

@Composable
fun RenderDomainCompositeNode(
    node: SduiNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    when (node) {
        is SduiNode.RecentPaymentsCompositeNode ->
            RecentPaymentsComposite(node, env, bindings, modifier)
        is SduiNode.TransactionFeedCompositeNode ->
            TransactionFeedComposite(node, env, bindings, modifier)
        is SduiNode.QrCollectorCompositeNode ->
            QrCollectorComposite(node, env, bindings, modifier)
        is SduiNode.DevicesCompositeNode ->
            DevicesComposite(node, env, bindings, modifier)
        is SduiNode.PermissionsChecklistCompositeNode ->
            PermissionsChecklistComposite(node, env, bindings.permissions, bindings.onPermissionAction, modifier)
        is SduiNode.BiometricLockCompositeNode ->
            BiometricLockComposite(node, env, bindings, modifier)
        is SduiNode.OnboardingStepCompositeNode ->
            OnboardingStepComposite(node, env, bindings, modifier)
        else -> Unit
    }
}

@Composable
private fun RecentPaymentsComposite(
    node: SduiNode.RecentPaymentsCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val state = bindings.homeState
    val recent = remember(state.mergedTransactions, node.maxItems) {
        state.mergedTransactions.take(node.maxItems.coerceIn(1, 20))
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = env.resolveText(node.title),
                style = PayHookTheme.typography.titleMd,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .heightIn(min = 48.dp)
                    .clickable(onClick = bindings.onOpenTransactionsTab)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = env.resolveText(node.seeAllText),
                    style = PayHookTheme.typography.labelMd,
                    color = colors.primary,
                )
                Spacer(modifier = Modifier.width(2.dp))
                SduiIcon(
                    iconRef = node.seeAllIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 16f),
                    bundleIcons = env.bundle.icons,
                    fallbackTint = colors.primary,
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
            elevation = CardDefaults.cardElevation(defaultElevation = dims.cardElevationDp.dp),
        ) {
            when {
                state.isLoading && recent.isEmpty() -> {
                    Column(Modifier.fillMaxWidth()) {
                        val count = node.skeletonCount.coerceIn(1, 8)
                        repeat(count) { index ->
                            SduiShimmerRow(variant = "recent", index = index)
                            if (index < count - 1) {
                                HorizontalDivider(Modifier.padding(start = 66.dp), 0.75.dp, colors.outlineVariant)
                            }
                        }
                    }
                }
                recent.isEmpty() -> {
                    Text(
                        text = if (state.isSyncDelayed) stringResource(R.string.payments_waiting) else env.resolveText(node.emptyText),
                        style = PayHookTheme.typography.bodyMd,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                }
                else -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        recent.forEachIndexed { index, tx ->
                            RecentPaymentRow(
                                tx = tx,
                                highlighted = tx.stableId == bindings.highlightedPaymentId,
                                node = node,
                                onClick = { bindings.onTransactionClick(tx) },
                            )
                            if (index < recent.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.75.dp,
                                    color = colors.outlineVariant,
                                    modifier = Modifier.padding(start = 66.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonogramAvatar(sender: String) {
    val isDark = PayHookTheme.colors.isDark
    val initials = remember(sender) {
        sender.trim()
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { part -> part.first().uppercase() }
            .ifEmpty { "UP" }
    }
    val accent = remember(sender, isDark) {
        val accents = if (isDark) {
            listOf(
                Color(0xFF34D399),
                Color(0xFFA5B4FC),
                Color(0xFFFCD34D),
                Color(0xFFF9A8D4),
                Color(0xFF67E8F9),
            )
        } else {
            listOf(
                Color(0xFF047857),
                Color(0xFF4338CA),
                Color(0xFFB45309),
                Color(0xFFBE185D),
                Color(0xFF0E7490),
            )
        }
        accents[(sender.hashCode() and 0x7FFFFFFF) % accents.size]
    }
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = if (isDark) 0.16f else 0.12f))
            .border(0.75.dp, accent.copy(alpha = 0.28f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = PayHookTheme.typography.labelMd.copy(fontWeight = FontWeight.Bold),
            color = accent,
            maxLines = 1,
        )
    }
}

@Composable
private fun RecentPaymentRow(
    highlighted: Boolean,
    tx: DisplayTransaction,
    node: SduiNode.RecentPaymentsCompositeNode,
    onClick: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val highlight by animateColorAsState(
        if (highlighted) colors.primaryContainer else Color.Transparent,
        animationSpec = tween(if (highlighted) 130 else 300),
        label = "incoming_payment",
    )
    val sender = tx.senderName?.takeIf { it.isNotBlank() } ?: "Customer"
    val baseMeta = stringResource(
        R.string.tx_subtitle_fmt,
        Formatters.formatRelativeDate(tx.createdAt),
        Formatters.formatTime(tx.createdAt),
    )
    val meta = if (node.showDeviceBadge && !tx.deviceName.isNullOrBlank()) {
        "$baseMeta · ${tx.deviceName}"
    } else {
        baseMeta
    }
    val amountText = tx.amount?.let {
        stringResource(R.string.home_amount_credit_fmt, Formatters.formatAmount(it))
    } ?: "—"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(highlight)
            .tactileClickable(pressScale = 0.985f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MonogramAvatar(sender = sender)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = sender,
                style = PayHookTheme.typography.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = meta,
                style = PayHookTheme.typography.labelSm,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (node.showUtrBadge && !tx.upiRefNumber.isNullOrBlank()) {
                Text(
                    text = "UTR ${tx.upiRefNumber}",
                    style = PayHookTheme.typography.monoSm,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = amountText,
            style = PayHookTheme.typography.titleMd.copy(fontFeatureSettings = "tnum"),
            color = colors.creditAmount,
        )
    }
}

@Composable
private fun TransactionFeedComposite(
    node: SduiNode.TransactionFeedCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val focusManager = LocalFocusManager.current
    val state = bindings.activityState
    val searchOpen = bindings.isActivitySearchOpen
    var localQuery by rememberSaveable { mutableStateOf(bindings.searchQuery) }
    LaunchedEffect(searchOpen) {
        if (!searchOpen && localQuery.isNotEmpty()) {
            localQuery = ""
        }
    }
    LaunchedEffect(bindings.searchQuery) {
        if (bindings.searchQuery != localQuery && (localQuery.isEmpty() || bindings.searchQuery.isEmpty())) {
            localQuery = bindings.searchQuery
        }
    }

    val summarySubtitle = when {
        state.isLoading -> stringResource(R.string.payments_loading)
        state.isSyncDelayed -> stringResource(R.string.payments_sync_delayed)
        state.hasActiveFilters -> pluralStringResource(
            R.plurals.activity_summary_filtered,
            state.filteredTransactions.size,
            state.filteredTransactions.size,
            Formatters.formatAmountMinor(state.filteredAmountMinor),
        )
        state.todayMatchedCount > 0 -> {
            val countLabel = pluralStringResource(
                R.plurals.summary_payments_count,
                state.todayMatchedCount,
                state.todayMatchedCount,
            )
            stringResource(
                R.string.activity_summary_today_fmt,
                countLabel,
                Formatters.formatAmountMinor(state.todayMatchedAmountMinor),
            )
        }
        state.mergedTransactions.isNotEmpty() -> pluralStringResource(
            R.plurals.activity_summary_total,
            state.mergedTransactions.size,
            state.mergedTransactions.size,
        )
        else -> stringResource(R.string.home_no_payments_today)
    }

    Column(modifier = if (node.part == "header") modifier.fillMaxWidth() else modifier.fillMaxSize()) {
        if (node.part != "list") Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = dims.screenHorizontalPaddingDp.dp)
                .padding(top = 14.dp, bottom = 8.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = env.resolveText(node.title),
                        style = PayHookTheme.typography.headlineMd,
                        color = colors.onSurface,
                    )
                    Text(
                        text = summarySubtitle,
                        style = PayHookTheme.typography.bodyMd.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (node.showFilterButton) {
                    val active = state.hasDialogFilters
                    IconButton(
                        onClick = bindings.onOpenFilterSheet,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.primaryContainer else colors.surfaceVariant)
                            .border(0.75.dp, if (active) colors.primary else colors.outlineVariant, CircleShape),
                    ) {
                        SduiIcon(
                            iconRef = node.filterIcon ?: SduiIconRef(iconId = "ic_filter_list", sizeDp = 18f),
                            bundleIcons = env.bundle.icons,
                            contentDescription = stringResource(R.string.cd_filter_transactions),
                            fallbackTint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                if (node.showSearchToggle) {
                    IconButton(
                        onClick = {
                            if (searchOpen) {
                                bindings.onActivitySearchOpenChange(false)
                                localQuery = ""
                                bindings.onSearchQueryChanged("")
                            } else {
                                bindings.onActivitySearchOpenChange(true)
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (searchOpen) colors.primaryContainer else colors.surfaceVariant)
                            .border(0.75.dp, if (searchOpen) colors.primary else colors.outlineVariant, CircleShape),
                    ) {
                        SduiIcon(
                            iconRef = node.searchIcon ?: SduiIconRef(iconId = "ic_search", sizeDp = 18f),
                            bundleIcons = env.bundle.icons,
                            contentDescription = stringResource(R.string.hint_search_transactions),
                            fallbackTint = if (searchOpen) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = searchOpen,
                enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(150)),
            ) {
                OutlinedTextField(
                    value = localQuery,
                    onValueChange = { next ->
                        localQuery = next
                        bindings.onSearchQueryChanged(next)
                    },
                    placeholder = { Text(env.resolveText(node.searchPlaceholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    leadingIcon = {
                        SduiIcon(
                            iconRef = node.searchIcon ?: SduiIconRef(iconId = "ic_search", sizeDp = 18f),
                            bundleIcons = env.bundle.icons,
                            fallbackTint = colors.onSurfaceVariant,
                        )
                    },
                    trailingIcon = {
                        if (localQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    localQuery = ""
                                    bindings.onSearchQueryChanged("")
                                },
                            ) {
                                SduiIcon(
                                    iconRef = node.clearIcon ?: SduiIconRef(iconId = "ic_delete", sizeDp = 18f),
                                    bundleIcons = env.bundle.icons,
                                    contentDescription = stringResource(R.string.action_clear),
                                    fallbackTint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
        if (node.part == "header") return@Column
        val listState = rememberLazyListState()
        val currentHasMore by rememberUpdatedState(state.hasMoreTransactions)
        val currentIsLoadingMore by rememberUpdatedState(state.isLoadingMoreTransactions)
        val currentOnLoadMore by rememberUpdatedState(bindings.onLoadMoreTransactions)

        LaunchedEffect(listState) {
            snapshotFlow {
                val layoutInfo = listState.layoutInfo
                val totalItems = layoutInfo.totalItemsCount
                val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                val nearBottom = (totalItems > 0) && (lastVisibleIndex >= (totalItems - 6))
                nearBottom && currentHasMore && !currentIsLoadingMore
            }
                .distinctUntilChanged()
                .filter { it }
                .collect {
                    currentOnLoadMore()
                }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(
                start = dims.screenHorizontalPaddingDp.dp,
                end = dims.screenHorizontalPaddingDp.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!state.isOnline) {
                item(key = "offline_banner") {
                    StatusInlineBanner(
                        text = stringResource(R.string.home_offline_mode),
                        bg = colors.surfaceContainerLow,
                        fg = colors.onSurfaceVariant,
                    )
                }
            }
            if (state.canListen && !state.notifGranted) {
                item(key = "setup_banner") {
                    StatusInlineBanner(
                        text = stringResource(R.string.setup_banner_title),
                        bg = colors.statusPendingBg,
                        fg = colors.statusPendingText,
                        actionLabel = stringResource(R.string.setup_banner_action),
                        onClick = bindings.onJumpToMissingSetup,
                    )
                }
            }

            when {
                state.isLoading && state.mergedTransactions.isEmpty() -> {
                    item(key = "loading_date") { SduiShimmerRow(variant = "date") }
                    items(node.skeletonCount.coerceIn(1, 10), key = { "loading_payment_$it" }) { index ->
                        SduiShimmerRow(variant = "transaction", index = index)
                    }
                }
                state.mergedTransactions.isEmpty() -> {
                    item(key = "empty_all") {
                        ActivityEmptyCard(
                            iconRef = node.emptyIcon,
                            title = if (state.isSyncDelayed) stringResource(R.string.payments_waiting) else env.resolveText(node.emptyTitle),
                            body = if (state.isSyncDelayed) stringResource(R.string.payments_waiting_detail) else env.resolveText(node.emptyBody),
                            env = env,
                        )
                    }
                }
                state.filteredTransactions.isEmpty() -> {
                    item(key = "empty_filtered") {
                        ActivityEmptyCard(
                            iconRef = node.emptyIcon,
                            title = env.resolveText(node.filteredEmptyTitle),
                            body = env.resolveText(node.filteredEmptyBody),
                            env = env,
                        )
                    }
                }
                else -> {
                    items(
                        items = state.groupedListItems,
                        key = { item ->
                            when (item) {
                                is UnifiedListItem.Header -> "hdr_${item.title}"
                                is UnifiedListItem.Item -> "tx_${item.tx.stableId}"
                                is UnifiedListItem.Skeleton -> "skel_${item.hashCode()}"
                                is UnifiedListItem.Empty -> "empty_${item.titleRes}"
                            }
                        },
                    ) { row ->
                        when (row) {
                            is UnifiedListItem.Header -> {
                                val rightText = if (row.isToday) {
                                    stringResource(R.string.date_header_sorted_newest)
                                } else {
                                    stringResource(R.string.date_header_total_fmt, Formatters.formatAmount(row.totalAmount))
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem()
                                        .padding(top = 8.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = row.title,
                                        style = PayHookTheme.typography.titleMd,
                                        color = colors.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = rightText,
                                        style = PayHookTheme.typography.labelSm.copy(fontFeatureSettings = "tnum"),
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            is UnifiedListItem.Item -> {
                                ActivityTransactionCard(
                                    tx = row.tx,
                                    node = node,
                                    subtitle = stringResource(
                                        R.string.tx_subtitle_fmt,
                                        Formatters.formatRelativeDate(row.tx.createdAt),
                                        Formatters.formatTime(row.tx.createdAt),
                                    ),
                                    modifier = Modifier.animateItem(),
                                    onClick = { bindings.onTransactionClick(row.tx) },
                                )
                            }
                            else -> Unit
                        }
                    }
                }
            }
            if (state.isLoadingMoreTransactions && state.mergedTransactions.isNotEmpty()) {
                item(key = "loading_more_footer") {
                    SduiShimmerRow(variant = "transaction")
                }
            }
        }
    }
}

@Composable
private fun ActivityTransactionCard(
    tx: DisplayTransaction,
    node: SduiNode.TransactionFeedCompositeNode,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val sender = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
    val fullSub = if (node.showDeviceInRow && !tx.deviceName.isNullOrBlank()) "$subtitle · ${tx.deviceName}" else subtitle
    val amountText = tx.amount?.let { stringResource(R.string.tx_amount_fmt, Formatters.formatAmount(it)) } ?: "N/A"
    val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
    val needsReview = tx.captureStatus == TransactionStatus.CAPTURE_UNMATCHED

    Card(
        modifier = modifier
            .fillMaxWidth()
            .tactileClickable(pressScale = 0.985f, onClick = onClick),
        shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(0.75.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MonogramAvatar(sender = sender)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = sender,
                    style = PayHookTheme.typography.titleMd,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = fullSub,
                    style = PayHookTheme.typography.labelSm,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (node.showUtrInRow && utr != null) {
                    Text(
                        text = stringResource(R.string.tx_utr_fmt, utr),
                        style = PayHookTheme.typography.monoSm,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = amountText,
                    style = PayHookTheme.typography.titleMd.copy(fontFeatureSettings = "tnum"),
                    color = if (tx.amount != null) colors.creditAmount else colors.onSurfaceVariant,
                )
                if (needsReview) {
                    Text(
                        text = stringResource(R.string.tx_status_unmatched),
                        style = PayHookTheme.typography.labelSmBold,
                        color = colors.statusWarn,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivityEmptyCard(
    iconRef: SduiIconRef?,
    title: String,
    body: String,
    env: SduiRenderEnvironment,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(0.75.dp, colors.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerLow)
                    .border(0.75.dp, colors.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                iconRef?.let { SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 28f) }
            }
            Text(text = title, style = PayHookTheme.typography.titleMd, color = colors.onSurface, textAlign = TextAlign.Center)
            Text(text = body, style = PayHookTheme.typography.bodyMd, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun StatusInlineBanner(
    text: String,
    bg: Color,
    fg: Color,
    actionLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth().let { m -> if (onClick != null) m.clickable(onClick = onClick) else m },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = text, style = PayHookTheme.typography.labelMd, color = fg, modifier = Modifier.weight(1f))
            if (actionLabel != null && onClick != null) {
                TextButton(onClick = onClick) {
                    Text(text = actionLabel, style = PayHookTheme.typography.labelLg, color = fg)
                }
            }
        }
    }
}

@Composable
private fun QrCollectorComposite(
    node: SduiNode.QrCollectorCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val state = bindings.qrState

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = dims.screenHorizontalPaddingDp.dp, vertical = if (node.part == "all") 18.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (node.part == "all" || node.part == "header") Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(text = env.resolveText(node.headerTitle), style = PayHookTheme.typography.headlineMd, color = colors.onSurface)
                Text(
                    text = env.resolveText(node.headerSubtitle),
                    style = PayHookTheme.typography.bodyMd,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (!state.isReadOnlySharedQr && state.isMerchantConfigured) {
                FilledTonalButton(
                    onClick = bindings.onEditMerchantProfile,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    SduiIcon(
                        iconRef = node.editIcon ?: SduiIconRef(iconId = "ic_edit", sizeDp = 16f),
                        bundleIcons = env.bundle.icons,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = env.resolveText(node.editButtonLabel), style = PayHookTheme.typography.labelMd)
                }
            }
        }

        if ((node.part == "all" || node.part == "header") && !state.isReadOnlySharedQr && !state.isMerchantConfigured) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
                colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
                border = BorderStroke(dims.cardStrokeWidthDp.dp, colors.outlineVariant),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = env.resolveText(node.setupTitle), style = PayHookTheme.typography.titleMd, color = colors.onSurface)
                    Text(text = env.resolveText(node.setupDesc), style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                    Button(
                        onClick = bindings.onEditMerchantProfile,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(text = env.resolveText(node.manualSetupLabel), style = PayHookTheme.typography.labelLg)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    ) {
                        OutlinedButton(onClick = bindings.onScanMerchantQr, shape = RoundedCornerShape(999.dp)) {
                            SduiIcon(iconRef = node.scanIcon ?: SduiIconRef(iconId = "ic_qr_code_scanner", sizeDp = 16f), bundleIcons = env.bundle.icons)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = env.resolveText(node.scanQrLabel), style = PayHookTheme.typography.labelMd)
                        }
                        OutlinedButton(onClick = bindings.onUploadMerchantQr, shape = RoundedCornerShape(999.dp)) {
                            SduiIcon(iconRef = node.uploadIcon ?: SduiIconRef(iconId = "ic_qr_code", sizeDp = 16f), bundleIcons = env.bundle.icons)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = env.resolveText(node.uploadQrLabel), style = PayHookTheme.typography.labelMd)
                        }
                    }
                }
            }
        }

        val fixedAmount = state.formattedAmount
        val qrReady = state.qrBitmap != null && state.isMerchantConfigured && state.upiUri != null
        if (node.part == "all" || node.part == "qr") Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
            elevation = CardDefaults.cardElevation(defaultElevation = (node.style.elevationDp ?: 2f).dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val payeeText = when {
                    state.isMerchantConfigured -> state.payeeName
                    state.isReadOnlySharedQr -> stringResource(R.string.collect_qr_not_ready_title)
                    else -> stringResource(R.string.collect_qr_configure_prompt)
                }
                Text(
                    text = payeeText,
                    style = PayHookTheme.typography.titleLg,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (!fixedAmount.isNullOrBlank() && state.isMerchantConfigured) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.statusSentBg)
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.collect_mode_fixed_badge_fmt, fixedAmount),
                            style = PayHookTheme.typography.labelMd.copy(fontFeatureSettings = "tnum"),
                            color = colors.statusSentText,
                        )
                    }
                }


                Column(
                    modifier = Modifier
                        .widthIn(max = (node.qrBoxSizeDp + 36f).dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                        .let { m -> if (qrReady) m.clickable(onClick = bindings.onExpandQrPreview) else m }
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.size(node.qrBoxSizeDp.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val qrBmp = state.qrBitmap
                        if ((qrBmp != null) && state.isMerchantConfigured && (state.upiUri != null)) {
                            Image(
                                bitmap = qrBmp.asImageBitmap(),
                                contentDescription = stringResource(R.string.cd_expand_upi_qr),
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(12.dp),
                            ) {
                                SduiIcon(
                                    iconRef = node.emptyQrIcon ?: SduiIconRef(iconId = "ic_qr_code_empty", sizeDp = 40f),
                                    bundleIcons = env.bundle.icons,
                                    fallbackTint = colors.qrDialogCardText,
                                )
                                Text(
                                    text = stringResource(
                                        if (state.isReadOnlySharedQr) R.string.collect_qr_not_ready_desc else R.string.collect_qr_empty_hint,
                                    ),
                                    style = PayHookTheme.typography.labelSm,
                                    color = colors.qrDialogCardText,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        if (state.isGenerating) {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp), color = colors.primary)
                        }
                    }

                    if (qrReady && node.showUpiIdInsideBox) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val context = LocalContext.current
                        val haptic = LocalHapticFeedback.current
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xFFF3F4F6),
                            border = BorderStroke(0.75.dp, Color(0xFFE5E7EB)),
                            modifier = Modifier.tactileClickable(pressScale = 0.96f) {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("UPI ID", state.upiId))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                Toast.makeText(context, "UPI ID copied", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = state.upiId,
                                    style = PayHookTheme.typography.monoSm,
                                    color = colors.qrDialogCardText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                SduiIcon(
                                    iconRef = SduiIconRef(iconId = "ic_copy", sizeDp = 14f),
                                    bundleIcons = env.bundle.icons,
                                    fallbackTint = colors.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (node.part == "all" || node.part == "actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = bindings.onOpenSetAmount,
                    enabled = qrReady,
                    shape = RoundedCornerShape(dims.buttonCornerRadiusDp.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    SduiIcon(
                        iconRef = node.amountIcon ?: SduiIconRef(iconId = "ic_rupee", sizeDp = 16f),
                        bundleIcons = env.bundle.icons,
                        fallbackTint = colors.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (!fixedAmount.isNullOrBlank() && state.isMerchantConfigured) {
                            stringResource(R.string.collect_amount_btn_fmt, fixedAmount)
                        } else {
                            env.resolveText(node.setAmountLabel)
                        },
                        style = PayHookTheme.typography.labelMd,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = bindings.onShareQr,
                    enabled = qrReady,
                    shape = RoundedCornerShape(dims.buttonCornerRadiusDp.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    SduiIcon(
                        iconRef = node.shareIcon ?: SduiIconRef(iconId = "ic_share", sizeDp = 16f),
                        bundleIcons = env.bundle.icons,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = env.resolveText(node.shareQrLabel),
                        style = PayHookTheme.typography.labelMd,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = env.resolveText(node.disclaimerText),
                style = PayHookTheme.typography.labelSm,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevicesComposite(
    node: SduiNode.DevicesCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val state = bindings.devicesState
    val activeDevices = remember(state.devices) { state.devices.filter { it.status != "REVOKED" } }
    val otherDevices = remember(activeDevices, state.myDeviceId) { activeDevices.filter { it.deviceId != state.myDeviceId } }
    val summaryText = when {
        !state.isOwner && state.isPairedUser -> stringResource(R.string.devices_paired_store)
        !state.isOwner -> pluralStringResource(R.plurals.devices_added_count, 1, 1)
        else -> {
            val total = maxOf(1, activeDevices.size)
            pluralStringResource(R.plurals.devices_added_count, total, total)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = dims.screenHorizontalPaddingDp.dp, vertical = if (node.part == "all") 14.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (node.part == "all" || node.part == "header") Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = env.resolveText(node.headerTitle), style = PayHookTheme.typography.headlineMd, color = colors.onSurface)
                Text(text = summaryText, style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
            }
            if (state.isOwner || !state.isPairedUser) {
                Button(
                    onClick = { bindings.onOpenPairingDrawer(false) },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    SduiIcon(iconRef = node.pairIcon ?: SduiIconRef(iconId = "ic_add", sizeDp = 18f), bundleIcons = env.bundle.icons)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isOwner) env.resolveText(node.pairButtonLabel) else stringResource(R.string.btn_join_device),
                        style = PayHookTheme.typography.labelMd,
                    )
                }
            }
        }

        if (node.part == "all" || node.part == "current") Text(
            text = if (state.isOwner) env.resolveText(node.authorizedDevicesTitle) else env.resolveText(node.thisDeviceSectionTitle),
            style = PayHookTheme.typography.titleMd,
            color = colors.onSurface,
        )

        var thisDeviceMenuOpen by remember(state.myDeviceId) { mutableStateOf(false) }
        if (thisDeviceMenuOpen) {
            DeviceActionSheet(
                title = state.myDeviceName.ifBlank { state.myDeviceModel },
                onDismiss = { thisDeviceMenuOpen = false },
            ) {
                DeviceActionSheetItem(
                    label = stringResource(R.string.btn_rename_device),
                    iconRef = SduiIconRef(iconId = "ic_edit", sizeDp = 20f),
                    env = env,
                    onClick = {
                        thisDeviceMenuOpen = false
                        bindings.onRenameDevice(state.myDeviceId, state.myDeviceName)
                    },
                )
            }
        }
        if (node.part == "all" || node.part == "current") Card(
            onClick = { thisDeviceMenuOpen = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
            colors = CardDefaults.cardColors(containerColor = colors.inverseSurface),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SduiIcon(
                    iconRef = node.deviceIcon ?: SduiIconRef(iconId = "ic_smartphone", sizeDp = 20f),
                    bundleIcons = env.bundle.icons,
                    fallbackTint = colors.primary,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = state.myDeviceName.ifBlank { state.myDeviceModel },
                        style = PayHookTheme.typography.titleMd,
                        color = colors.inverseOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (node.showModelCode) {
                        Text(
                            text = state.myDeviceId.ifBlank { state.myDeviceModel },
                            style = PayHookTheme.typography.monoSm,
                            color = colors.inverseOnSurface.copy(alpha = 0.8f),
                            maxLines = 1,
                        )
                    }
                    if (node.showLastActive) {
                        val context = LocalContext.current
                        val thisDevice = activeDevices.firstOrNull { it.deviceId == state.myDeviceId }
                        val lastActiveAt = thisDevice?.lastSeenAt?.takeIf { it > 0L }
                            ?: System.currentTimeMillis().takeIf { state.myDeviceId.isNotBlank() }
                            ?: 0L
                        Text(
                            text = DeviceDisplayRules.formatLastActive(lastActiveAt, context),
                            style = PayHookTheme.typography.labelSm,
                            color = colors.inverseOnSurface.copy(alpha = 0.8f),
                        )
                    }
                }
                SduiIcon(
                    iconRef = node.moreIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                    bundleIcons = env.bundle.icons,
                    contentDescription = stringResource(R.string.device_options),
                    fallbackTint = colors.inverseOnSurface,
                )
            }
        }

        if (state.isOwner && (node.part == "all" || node.part == "team")) {
            when {
                state.isLoading -> repeat(3) { SduiShimmerRow(variant = "device") }
                otherDevices.isEmpty() -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
                    ) {
                        Text(
                            text = env.resolveText(node.emptyDevicesText),
                            style = PayHookTheme.typography.bodyMd,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                else -> {
                    otherDevices.forEach { dev ->
                        ConnectedDeviceCard(
                            dev = dev,
                            node = node,
                            env = env,
                            onChangeRole = { bindings.onChangeDeviceRole(dev) },
                            onRename = { bindings.onRenameDevice(dev.deviceId, dev.deviceName) },
                            onRevoke = { bindings.onRevokeDevice(dev) },
                        )
                    }
                }
            }
        }

        // Owner / Cloud Account Card
        if (node.part == "all" || node.part == "store") Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
            border = BorderStroke(dims.cardStrokeWidthDp.dp, colors.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SduiIcon(
                        iconRef = node.cloudIcon ?: SduiIconRef(iconId = "ic_cloud_done", sizeDp = 22f),
                        bundleIcons = env.bundle.icons,
                        fallbackTint = colors.secondary,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val title = when {
                            state.isOwner -> state.ownerName ?: stringResource(R.string.shared_owner_connected)
                            state.isPairedUser -> stringResource(R.string.shared_team_paired_title)
                            else -> env.resolveText(node.ownerSignedOutTitle)
                        }
                        val desc = when {
                            state.isOwner -> stringResource(R.string.shared_owner_signed_in_desc)
                            state.isPairedUser -> stringResource(R.string.shared_team_paired_desc)
                            else -> env.resolveText(node.ownerSignedOutDesc)
                        }
                        Text(text = title, style = PayHookTheme.typography.titleMd, color = colors.onSurface)
                        Text(text = desc, style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                    }
                }

                val isRelay = !state.isOwner && state.isPairedUser && state.capabilities.canListen
                if (state.isOwner || isRelay) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = env.resolveText(node.autoPublishLabel), style = PayHookTheme.typography.bodyMd, color = colors.onSurface)
                            Text(text = env.resolveText(node.autoPublishDesc), style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                        }
                        Switch(
                            checked = state.isPublishEnabled,
                            onCheckedChange = bindings.onTogglePublishEnabled,
                            colors = SwitchDefaults.colors(checkedThumbColor = colors.onPrimary, checkedTrackColor = colors.primary),
                        )
                    }
                }
                var manage by remember(state.isOwner, state.isPairedUser) { mutableStateOf(false) }
                val manageLabel = env.resolveText(if (state.isOwner) node.manageStoreLabel else node.manageConnectionLabel)
                TextButton(
                    onClick = {
                        if (state.isOwner || state.isPairedUser) manage = true else bindings.onOpenPairingDrawer(true)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.isOwner || state.isPairedUser) manageLabel else env.resolveText(node.ownerActionConnectLabel))
                }
                if (manage) {
                    DeviceActionSheet(
                        title = manageLabel,
                        onDismiss = { manage = false },
                    ) {
                        if (state.isOwner) {
                            DeviceActionSheetItem(
                                label = env.resolveText(node.ownerActionSignOutLabel),
                                iconRef = SduiIconRef(iconId = "ic_arrow_back", sizeDp = 20f),
                                env = env,
                                onClick = { manage = false; bindings.onSignOutOwner() },
                            )
                            DeviceActionSheetItem(
                                label = env.resolveText(node.clearFeedLabel),
                                subtitle = env.resolveText(node.clearFeedDesc),
                                iconRef = node.deleteIcon ?: SduiIconRef(iconId = "ic_delete", sizeDp = 20f),
                                env = env,
                                destructive = true,
                                onClick = { manage = false; bindings.onClearSharedFeed() },
                            )
                        } else {
                            DeviceActionSheetItem(
                                label = env.resolveText(node.disconnectStoreLabel),
                                iconRef = SduiIconRef(iconId = "ic_close", sizeDp = 20f),
                                env = env,
                                destructive = true,
                                onClick = { manage = false; bindings.onDisconnectStore() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectedDeviceCard(
    dev: ConnectedDeviceItem,
    node: SduiNode.DevicesCompositeNode,
    env: SduiRenderEnvironment,
    onChangeRole: () -> Unit,
    onRename: () -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val context = LocalContext.current
    val isPending = dev.status == "PENDING"
    var menuExpanded by remember(dev.deviceId) { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(dims.cardCornerRadiusDp.dp)).tactileClickable { menuExpanded = true },
        shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(dims.cardStrokeWidthDp.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SduiIcon(
                iconRef = node.deviceIcon ?: SduiIconRef(iconId = "ic_smartphone", sizeDp = 20f),
                bundleIcons = env.bundle.icons,
                fallbackTint = colors.primary,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = dev.deviceName.ifBlank { dev.deviceId },
                        style = PayHookTheme.typography.titleMd,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isPending) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.statusPendingBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.badge_pending_pair),
                                style = PayHookTheme.typography.labelSm,
                                color = colors.statusPendingText,
                            )
                        }
                    }
                }
                Text(
                    text = listOf(dev.role.lowercase().replaceFirstChar { it.titlecase() }, DeviceDisplayRules.classifyDeviceType(dev.model, dev.status)).joinToString(" · "),
                    style = PayHookTheme.typography.labelSm,
                    color = colors.onSurfaceVariant,
                )
                Text(
                    text = if (isPending) stringResource(R.string.device_waiting_to_connect) else DeviceDisplayRules.formatLastActive(dev.lastSeenAt, context),
                    style = PayHookTheme.typography.labelSm,
                    color = colors.onSurfaceVariant,
                )
            }
            SduiIcon(
                iconRef = node.moreIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                bundleIcons = env.bundle.icons,
                fallbackTint = colors.onSurfaceVariant,
            )
        }
    }
    if (menuExpanded) {
        DeviceActionSheet(
            title = dev.deviceName.ifBlank { dev.deviceId },
            onDismiss = { menuExpanded = false },
        ) {
            if (!isPending) {
                DeviceActionSheetItem(
                    label = stringResource(R.string.device_change_access),
                    iconRef = SduiIconRef(iconId = "ic_shield_check", sizeDp = 20f),
                    env = env,
                    onClick = { menuExpanded = false; onChangeRole() },
                )
            }
            DeviceActionSheetItem(
                label = stringResource(R.string.btn_rename_device),
                iconRef = SduiIconRef(iconId = "ic_edit", sizeDp = 20f),
                env = env,
                onClick = { menuExpanded = false; onRename() },
            )
            if (dev.role != "OWNER") {
                DeviceActionSheetItem(
                    label = stringResource(R.string.btn_remove_device),
                    iconRef = node.deleteIcon ?: SduiIconRef(iconId = "ic_delete", sizeDp = 20f),
                    env = env,
                    destructive = true,
                    onClick = { menuExpanded = false; onRevoke() },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceActionSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 8.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = title,
                style = PayHookTheme.typography.titleLg,
                color = colors.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            content()
        }
    }
}

@Composable
private fun DeviceActionSheetItem(
    label: String,
    iconRef: SduiIconRef,
    env: SduiRenderEnvironment,
    subtitle: String? = null,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val tint = if (destructive) colors.error else colors.onSurfaceVariant
    val textColor = if (destructive) colors.error else colors.onSurface
    DropdownMenuItem(
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = label, style = PayHookTheme.typography.bodyMd, color = textColor)
                if (!subtitle.isNullOrBlank()) {
                    Text(text = subtitle, style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                }
            }
        },
        leadingIcon = {
            SduiIcon(
                iconRef = iconRef,
                bundleIcons = env.bundle.icons,
                defaultSizeDp = 20f,
                fallbackTint = tint,
            )
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        onClick = onClick,
    )
}

@Composable
fun PermissionsChecklistComposite(
    node: SduiNode.PermissionsChecklistCompositeNode,
    env: SduiRenderEnvironment,
    permissions: SystemPermissionsSnapshot,
    onPermissionAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val items = node.items.ifEmpty {
        listOf(
            SduiPermissionItemSpec("notif", stringResource(R.string.perm_notif_title), stringResource(R.string.perm_notif_desc), "notification_listener", stringResource(R.string.btn_grant)),
            SduiPermissionItemSpec("sms", stringResource(R.string.perm_sms_title), stringResource(R.string.perm_sms_desc), "sms_permission", stringResource(R.string.btn_grant)),
            SduiPermissionItemSpec("battery", stringResource(R.string.perm_battery_title), stringResource(R.string.perm_battery_desc), "battery_optimization", stringResource(R.string.btn_fix)),
        )
    }
    val grantedCount = items.count { item ->
        when (item.key) {
            "notif" -> permissions.notifGranted
            "sms" -> permissions.smsGranted
            "battery" -> permissions.batteryIgnored
            else -> false
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(0.75.dp, colors.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainerLow)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Device permissions",
                    style = PayHookTheme.typography.labelMd,
                    color = colors.onSurface,
                )
                Text(
                    text = "$grantedCount of ${items.size} ready",
                    style = PayHookTheme.typography.labelSmBold,
                    color = if (grantedCount == items.size) colors.statusOk else colors.onSurfaceVariant,
                )
            }
            HorizontalDivider(thickness = 0.75.dp, color = colors.outlineVariant)
            items.forEachIndexed { idx, item ->
                val granted = when (item.key) {
                    "notif" -> permissions.notifGranted
                    "sms" -> permissions.smsGranted
                    "battery" -> permissions.batteryIgnored
                    else -> false
                }
                val iconRef = if (granted) {
                    node.grantedIcon ?: SduiIconRef(iconId = "ic_check_circle", sizeDp = 24f, tint = SduiColorRef(token = "statusOk"))
                } else {
                    (node.missingIcon ?: SduiIconRef(iconId = "ic_warning", sizeDp = 24f))
                        .copy(tint = SduiColorRef(token = if (item.key == "notif") "statusWarn" else "onSurfaceVariant"))
                }
                val badgeBg by animateColorAsState(
                    targetValue = if (granted) colors.statusSentBg else colors.primaryContainer,
                    animationSpec = tween(220),
                    label = "perm_badge_bg_${item.key}",
                )
                val badgeFg by animateColorAsState(
                    targetValue = if (granted) colors.statusSentText else colors.onPrimaryContainer,
                    animationSpec = tween(220),
                    label = "perm_badge_fg_${item.key}",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactileClickable(pressScale = 0.985f) { onPermissionAction(item.actionTarget) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SduiIcon(iconRef = iconRef, bundleIcons = env.bundle.icons, fallbackTint = if (granted) colors.statusOk else colors.statusErrorText)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(text = env.resolveText(item.title), style = PayHookTheme.typography.titleMd, color = colors.onSurface)
                        if (!granted) {
                            Text(
                                text = if (item.key == "notif") "Required" else "Recommended",
                                style = PayHookTheme.typography.labelSmBold,
                                color = if (item.key == "notif") colors.statusWarn else colors.onSurfaceVariant,
                            )
                        }
                        Text(text = env.resolveText(item.description), style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(badgeBg)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = if (granted) env.resolveText(node.grantedBadgeText) else env.resolveText(item.actionLabel),
                            style = PayHookTheme.typography.labelMd,
                            color = badgeFg,
                        )
                    }
                }
                if (idx < items.lastIndex) {
                    HorizontalDivider(thickness = 0.75.dp, color = colors.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun BiometricLockComposite(
    node: SduiNode.BiometricLockCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val modality = bindings.biometricModality
    val padIcon = when (modality) {
        BiometricModality.FACE,
        BiometricModality.FACE_OR_FINGERPRINT -> node.faceIcon ?: SduiIconRef(iconId = "ic_face_unlock", sizeDp = 40f)
        BiometricModality.FINGERPRINT -> node.fingerprintIcon ?: SduiIconRef(iconId = "ic_fingerprint", sizeDp = 40f)
        BiometricModality.NONE -> node.pinIcon ?: SduiIconRef(iconId = "ic_pin", sizeDp = 40f)
    }

    val pulseTransition = rememberInfiniteTransition(label = "lock_radar")
    val radarScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radar_scale",
    )
    val radarAlpha by pulseTransition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radar_alpha",
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            modifier = Modifier.widthIn(max = dims.lockContentMaxWidthDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size((node.ringSizeDp + 24f).dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(node.ringSizeDp.dp)
                        .graphicsLayer {
                            scaleX = radarScale
                            scaleY = radarScale
                            alpha = radarAlpha
                        }
                        .clip(CircleShape)
                        .border(1.5.dp, colors.primary, CircleShape),
                )
                Box(
                    modifier = Modifier
                        .size(node.ringSizeDp.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer.copy(alpha = 0.45f))
                        .border(1.dp, colors.primary.copy(alpha = 0.25f), CircleShape)
                        .tactileClickable(pressScale = 0.94f) { bindings.onUnlockClick(UnlockMode.BIOMETRIC) }
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        SduiIcon(
                            iconRef = padIcon,
                            bundleIcons = env.bundle.icons,
                            defaultSizeDp = 40f,
                            fallbackTint = colors.primary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text(text = env.resolveText(node.title), style = PayHookTheme.typography.headlineLg, color = colors.onSurface, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = env.resolveText(node.subtitle), style = PayHookTheme.typography.bodyMd, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }

        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = dims.lockContentMaxWidthDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (modality != BiometricModality.NONE) {
                val primaryLabel = when (modality) {
                    BiometricModality.FACE -> env.resolveText(node.unlockFaceButtonText)
                    BiometricModality.FACE_OR_FINGERPRINT -> env.resolveText(node.unlockBiometricButtonText)
                    else -> env.resolveText(node.unlockButtonText)
                }
                Button(
                    onClick = { bindings.onUnlockClick(UnlockMode.BIOMETRIC) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    SduiIcon(iconRef = padIcon.copy(sizeDp = 20f), bundleIcons = env.bundle.icons, fallbackTint = colors.onPrimary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = primaryLabel, style = PayHookTheme.typography.labelLg)
                }
            }

            OutlinedButton(
                onClick = { bindings.onUnlockClick(UnlockMode.PIN) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                SduiIcon(
                    iconRef = node.pinIcon ?: SduiIconRef(iconId = "ic_pin", sizeDp = 18f),
                    bundleIcons = env.bundle.icons,
                    fallbackTint = colors.onSurface,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = env.resolveText(node.unlockPinButtonText), style = PayHookTheme.typography.labelLg, color = colors.onSurface)
            }

            val footerNote = if (modality == BiometricModality.FINGERPRINT && bindings.hasFaceHardware) {
                env.resolveText(node.footerFaceUnavailableNote)
            } else {
                env.resolveText(node.footerDefaultNote)
            }
            Text(
                text = footerNote,
                style = PayHookTheme.typography.labelSm,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun OnboardingStepComposite(
    node: SduiNode.OnboardingStepCompositeNode,
    env: SduiRenderEnvironment,
    bindings: SduiDomainBindings,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val ob = bindings.onboardingState
    val focusManager = LocalFocusManager.current

    val choosing = node.stepType == "role"
    val auth = node.stepType == "admin_auth"
    val alignment = if (choosing) TextAlign.Center else TextAlign.Start
    Column(
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = dims.screenHorizontalPaddingDp.dp)
            .padding(top = if (choosing) 4.dp else 20.dp, bottom = if (node.choice == null) 28.dp else 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (choosing && node.choice == null) {
            Image(
                painter = painterResource(R.drawable.illustration_store),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().height(144.dp),
            )
        }
        if (node.choice == null) Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val title = when {
                !auth -> env.resolveText(node.title)
                ob.joiningTeam -> stringResource(R.string.onboarding_team_account)
                else -> stringResource(R.string.onboarding_admin_account)
            }
            val subtitle = when {
                !auth -> env.resolveText(node.subtitle)
                ob.joiningTeam && ob.isAdminCreateAccount -> stringResource(R.string.onboarding_team_register)
                ob.joiningTeam -> stringResource(R.string.onboarding_team_signin)
                ob.isAdminCreateAccount -> stringResource(R.string.onboarding_admin_register)
                else -> stringResource(R.string.onboarding_admin_signin)
            }
            Text(title, Modifier.fillMaxWidth(), style = PayHookTheme.typography.headlineLg,
                color = colors.onSurface, textAlign = alignment)
            Text(subtitle, Modifier.fillMaxWidth(), style = PayHookTheme.typography.bodyMd,
                color = colors.onSurfaceVariant, textAlign = alignment)
        }

        when (node.stepType.lowercase()) {
            "role" -> {
                if (node.choice == null || node.choice == "admin") OnboardingRoleOptionCard(
                    title = env.resolveText(node.adminCardTitle),
                    desc = env.resolveText(node.adminCardDesc),
                    admin = true,
                    icon = node.adminCardIcon ?: SduiIconRef(iconId = "ic_smartphone", sizeDp = 24f),
                    chevron = node.chevronIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                    env = env,
                    enabled = !ob.isAdminSubmitting,
                    onClick = bindings.onOnboardingSelectAdmin,
                )
                if (node.choice == null || node.choice == "team") OnboardingRoleOptionCard(
                    title = env.resolveText(node.teamCardTitle),
                    desc = env.resolveText(node.teamCardDesc),
                    admin = false,
                    icon = node.teamCardIcon ?: SduiIconRef(iconId = "ic_devices", sizeDp = 24f),
                    chevron = node.chevronIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                    env = env,
                    enabled = !ob.isAdminSubmitting,
                    onClick = bindings.onOnboardingSelectTeam,
                )
                if (ob.isAdminSubmitting && node.choice != "admin") {
                    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).size(24.dp), strokeWidth = 2.dp)
                }
            }
            "admin_auth" -> {
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup()
                        .background(colors.secondaryContainer, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                ) {
                    for (register in listOf(false, true)) {
                        val selected = ob.isAdminCreateAccount == register
                        Box(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) colors.surfaceContainerLowest else Color.Transparent)
                                .selectable(selected, enabled = !ob.isAdminSubmitting, role = Role.Tab) {
                                    bindings.onOnboardingUpdate(ob.copy(isAdminCreateAccount = register, adminError = null))
                                }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(if (register) R.string.onboarding_mode_register else R.string.onboarding_mode_signin),
                                style = PayHookTheme.typography.labelLg,
                                textAlign = TextAlign.Center,
                                color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = ob.adminEmail,
                    enabled = !ob.isAdminSubmitting,
                    onValueChange = { bindings.onOnboardingUpdate(ob.copy(adminEmail = it, adminError = null)) },
                    label = { Text(stringResource(R.string.hint_owner_email)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                var pwdVisible by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = ob.adminPassword,
                    enabled = !ob.isAdminSubmitting,
                    onValueChange = { bindings.onOnboardingUpdate(ob.copy(adminPassword = it, adminError = null)) },
                    label = { Text(stringResource(R.string.hint_owner_password)) },
                    singleLine = true,
                    visualTransformation = if (pwdVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { pwdVisible = !pwdVisible }) {
                            Text(if (pwdVisible) "Hide" else "Show", style = PayHookTheme.typography.labelSm)
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ob.adminDeviceName,
                    enabled = !ob.isAdminSubmitting,
                    onValueChange = { bindings.onOnboardingUpdate(ob.copy(adminDeviceName = it.take(40), adminError = null)) },
                    label = { Text(stringResource(R.string.onboarding_device_name_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus(); bindings.onOnboardingAdminSubmit() }),
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                ob.adminError?.let { err ->
                    Surface(
                        color = colors.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            style = PayHookTheme.typography.labelMd,
                            color = colors.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                Button(
                    onClick = { focusManager.clearFocus(); bindings.onOnboardingAdminSubmit() },
                    enabled = !ob.isAdminSubmitting,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (ob.isAdminSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(text = env.resolveText(node.primaryButtonText), style = PayHookTheme.typography.labelLg)
                }
            }
            "team_pair" -> {
                val invalidClip = stringResource(R.string.onboarding_invalid_clip)
                val context = LocalContext.current
                Surface(
                    color = colors.primaryContainer.copy(alpha = if (colors.isDark) 0.45f else 0.72f),
                    shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
                    border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactileClickable(enabled = !ob.isTeamSubmitting, pressScale = 0.98f, onClick = bindings.onOnboardingScanTeamQr),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            SduiIcon(
                                iconRef = node.qrScannerIcon ?: SduiIconRef(iconId = "ic_qr_code_scanner", sizeDp = 22f),
                                bundleIcons = env.bundle.icons,
                                fallbackTint = colors.onPrimary,
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = env.resolveText(node.secondaryButtonText ?: "Scan pairing QR"),
                                style = PayHookTheme.typography.titleMd,
                                color = colors.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.onboarding_scan_hint),
                                style = PayHookTheme.typography.labelSm,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        SduiIcon(
                            iconRef = SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                            bundleIcons = env.bundle.icons,
                            fallbackTint = colors.primary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = colors.outlineVariant)
                    Text(text = stringResource(R.string.onboarding_manual_code), style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                    HorizontalDivider(modifier = Modifier.weight(1f), color = colors.outlineVariant)
                }

                OutlinedTextField(
                    value = ob.teamPairCode,
                    enabled = !ob.isTeamSubmitting,
                    onValueChange = { input ->
                        val body = PairingTokenCodec.parsePairingCode(input)?.removePrefix("PHK-")
                            ?: input.trim().removePrefix("PHK-").take(45)
                        bindings.onOnboardingUpdate(ob.copy(teamPairCode = body, teamError = null))
                    },
                    label = { Text(stringResource(R.string.onboarding_pair_digits_hint)) },
                    prefix = { Text("PHK-", style = PayHookTheme.typography.monoMd, color = colors.primary) },
                    trailingIcon = {
                        if (ob.teamPairCode.isBlank()) {
                            TextButton(
                                enabled = !ob.isTeamSubmitting,
                                onClick = {
                                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                                    val raw = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                                    val code = PairingTokenCodec.parsePairingCode(raw)
                                    bindings.onOnboardingUpdate(
                                        ob.copy(
                                            teamPairCode = code?.removePrefix("PHK-").orEmpty(),
                                            teamError = if (code == null) invalidClip else null,
                                        ),
                                    )
                                },
                            ) { Text(stringResource(R.string.onboarding_paste)) }
                        }
                    },
                    textStyle = PayHookTheme.typography.monoMd,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ob.teamDeviceName,
                    enabled = !ob.isTeamSubmitting,
                    onValueChange = { bindings.onOnboardingUpdate(ob.copy(teamDeviceName = it.take(40), teamError = null)) },
                    label = { Text(stringResource(R.string.onboarding_pair_device_optional_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus(); bindings.onOnboardingTeamSubmit() }),
                    shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                ob.teamError?.let { err ->
                    Surface(
                        color = colors.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            style = PayHookTheme.typography.labelMd,
                            color = colors.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                Button(
                    onClick = { focusManager.clearFocus(); bindings.onOnboardingTeamSubmit() },
                    enabled = !ob.isTeamSubmitting,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (ob.isTeamSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(text = env.resolveText(node.primaryButtonText), style = PayHookTheme.typography.labelLg)
                }
            }
            "permissions" -> {
                PermissionsChecklistComposite(
                    node = SduiNode.PermissionsChecklistCompositeNode(id = "ob_perms_list"),
                    env = env,
                    permissions = bindings.permissions,
                    onPermissionAction = bindings.onPermissionAction,
                )
                node.footerNote?.let { note ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SduiIcon(
                            iconRef = SduiIconRef(iconId = "ic_shield_check", sizeDp = 16f),
                            bundleIcons = env.bundle.icons,
                            fallbackTint = colors.onSurfaceVariant,
                        )
                        Text(text = env.resolveText(note), style = PayHookTheme.typography.labelMd, color = colors.onSurfaceVariant)
                    }
                }
                Button(
                    onClick = bindings.onOnboardingFinish,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(text = env.resolveText(node.primaryButtonText), style = PayHookTheme.typography.labelLg)
                }
                node.secondaryButtonText?.let { skipLabel ->
                    TextButton(
                        onClick = bindings.onOnboardingFinishLater,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = env.resolveText(skipLabel), style = PayHookTheme.typography.labelMd, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingRoleOptionCard(
    title: String,
    desc: String,
    admin: Boolean,
    icon: SduiIconRef,
    chevron: SduiIconRef,
    env: SduiRenderEnvironment,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = PayHookTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(PayHookTheme.dimensions.cardCornerRadiusDp.dp),
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(48.dp).background(
                    if (admin) colors.primaryContainer else colors.secondaryContainer,
                    RoundedCornerShape(15.dp),
                ),
                contentAlignment = Alignment.Center,
            ) {
                SduiIcon(
                    iconRef = icon.copy(badge = null, tint = null, sizeDp = 25f),
                    bundleIcons = env.bundle.icons,
                    fallbackTint = if (admin) colors.onPrimaryContainer else colors.onSecondaryContainer,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = PayHookTheme.typography.titleLg, color = colors.onSurface)
                Text(desc, style = PayHookTheme.typography.bodyMd, color = colors.onSurfaceVariant)
            }
            SduiIcon(iconRef = chevron, bundleIcons = env.bundle.icons, fallbackTint = colors.onSurfaceVariant)
        }
    }
}
