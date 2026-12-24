package com.codily.payhook.features.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.core.designsystem.theme.tactileClickable
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.codily.payhook.domain.sdui.SduiAction
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiScreenId
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.features.sdui.RenderSduiNode
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.widgets.PermissionsChecklistComposite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailBottomSheet(
    tx: DisplayTransaction,
    canDelete: Boolean,
    bundle: SduiBundle,
    onDismiss: () -> Unit,
    onCopyUtr: (String) -> Unit,
    onRequestDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current

    val amountFormatted = tx.amount?.let {
        stringResource(R.string.tx_amount_fmt, Formatters.formatAmount(it))
    } ?: "N/A"
    val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
    val statusLabel = if (tx.captureStatus == TransactionStatus.CAPTURE_UNMATCHED) {
        stringResource(R.string.tx_status_unmatched)
    } else {
        ""
    }

    val bindingCtx = SduiBindingContext(
        flags = mapOf("tx.canDelete" to canDelete),
        strings = mapOf(
            "tx.amountFormatted" to amountFormatted,
            "tx.statusLabel" to statusLabel,
            "tx.dateTimeFormatted" to Formatters.formatDateTime(tx.createdAt),
            "tx.senderName" to (tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"),
            "tx.sourceApp" to tx.sourceApp.ifBlank { "PayHook" },
            "tx.deviceName" to (tx.deviceName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.app_name)),
            "tx.utrDisplay" to (utr ?: "—"),
            "tx.utrRaw" to utr.orEmpty(),
        ),
    )

    val screen = bundle.screens[SduiScreenId.SHEET_TRANSACTION_DETAIL]
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        if (screen != null) {
            val env = SduiRenderEnvironment(
                bundle = bundle,
                bindingContext = bindingCtx,
                onAction = { action ->
                    when (action) {
                        SduiAction.DismissOverlay -> onDismiss()
                        is SduiAction.CopyText -> if (utr != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCopyUtr(utr)
                        }
                        is SduiAction.Custom -> if (action.key == "delete_transaction") onRequestDelete()
                        else -> Unit
                    }
                },
            )
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                RenderSduiNode(node = screen.root, env = env)
            }
        }
    }
}

@Composable
private fun BottomSheetHeaderRow(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
) {
    val colors = PayHookTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = PayHookTheme.typography.titleLg, color = colors.onSurface)
            if (!subtitle.isNullOrBlank()) {
                Text(text = subtitle, style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
            }
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(colors.surfaceVariant)
                .border(0.75.dp, colors.outlineVariant, CircleShape)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "✕",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActivityFilterBottomSheet(
    initialDateRange: DateRangeFilter,
    initialDevice: DeviceFilterOption?,
    availableDevices: List<DeviceFilterOption>,
    onDismiss: () -> Unit,
    onApply: (DateRangeFilter, DeviceFilterOption?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    var selectedDate by remember(initialDateRange) { mutableStateOf(initialDateRange) }
    var selectedDevice by remember(initialDevice) { mutableStateOf(initialDevice) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.filter_sheet_title),
                    style = PayHookTheme.typography.titleLg,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        selectedDate = DateRangeFilter.ALL
                        selectedDevice = null
                    },
                ) {
                    Text(stringResource(R.string.filter_clear_all), style = PayHookTheme.typography.labelMd)
                }
            }

            Text(stringResource(R.string.filter_section_date), style = PayHookTheme.typography.labelMd, color = colors.onSurfaceVariant)
            val dateOptions = listOf(
                DateRangeFilter.ALL to stringResource(R.string.filter_date_all),
                DateRangeFilter.TODAY to stringResource(R.string.filter_date_today),
                DateRangeFilter.LAST_7_DAYS to stringResource(R.string.filter_date_7d),
                DateRangeFilter.LAST_30_DAYS to stringResource(R.string.filter_date_30d),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                dateOptions.forEach { (range, label) ->
                    FilterChip(
                        selected = selectedDate == range,
                        onClick = { selectedDate = range },
                        label = { Text(label, style = PayHookTheme.typography.labelMd) },
                    )
                }
            }

            Text(stringResource(R.string.filter_section_device), style = PayHookTheme.typography.labelMd, color = colors.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = selectedDevice == null,
                    onClick = { selectedDevice = null },
                    label = { Text(stringResource(R.string.filter_device_all), style = PayHookTheme.typography.labelMd) },
                )
                availableDevices.forEach { dev ->
                    val isSelected = selectedDevice == dev
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedDevice = dev },
                        label = { Text(dev.deviceName, style = PayHookTheme.typography.labelMd) },
                    )
                }
            }

            Button(
                onClick = {
                    onApply(selectedDate, selectedDevice)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(stringResource(R.string.filter_apply), style = PayHookTheme.typography.labelLg)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingDrawerBottomSheet(
    isOwner: Boolean,
    initialAdminTab: Boolean,
    bundle: SduiBundle,
    onDismiss: () -> Unit,
    onCreateInvite: (deviceName: String, role: String, onResult: (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    onGenerateQrBitmap: (payload: String, onReady: (Bitmap?) -> Unit) -> Unit,
    onClaimPairing: (code: String, customName: String?, onResult: (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    onScanPairingQr: ((String) -> Unit) -> Unit,
    onSignInOwner: (email: String, password: String, createAccount: Boolean, onResult: (Result<String>) -> Unit) -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions

    var inviteDeviceName by remember { mutableStateOf("") }
    var inviteRole by remember { mutableStateOf("RELAY") }
    var inviteLoading by remember { mutableStateOf(false) }
    var generatedItem by remember { mutableStateOf<ConnectedDeviceItem?>(null) }
    var generatedQrBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var adminTabSelected by remember(initialAdminTab) { mutableStateOf(initialAdminTab) }
    var joinCode by remember { mutableStateOf("") }
    var joinDeviceName by remember { mutableStateOf("") }
    var scannedPayload by remember { mutableStateOf<String?>(null) }
    var joinLoading by remember { mutableStateOf(false) }

    var adminEmail by remember { mutableStateOf("") }
    var adminPassword by remember { mutableStateOf("") }
    var adminLoading by remember { mutableStateOf(false) }
    var pwdVisible by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(if (isOwner) R.string.pairing_new_device_title else R.string.pairing_join_title),
                        style = PayHookTheme.typography.titleLg,
                        color = colors.onSurface,
                    )
                    Text(
                        text = stringResource(if (isOwner) R.string.pairing_sheet_owner_subtitle else R.string.pairing_sheet_join_subtitle),
                        style = PayHookTheme.typography.labelSm,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    SduiIcon(iconRef = SduiIconRef(iconId = "ic_close", sizeDp = 22f), bundleIcons = bundle.icons, fallbackTint = colors.onSurfaceVariant)
                }
            }

            if (isOwner) {
                val inviteReady = generatedItem
                if (inviteReady == null) {
                    OutlinedTextField(
                        value = inviteDeviceName,
                        onValueChange = { inviteDeviceName = it.take(32) },
                        label = { Text(stringResource(R.string.pairing_device_name_hint)) },
                        supportingText = { Text(stringResource(R.string.pairing_device_name_helper)) },
                        leadingIcon = { SduiIcon(iconRef = SduiIconRef(iconId = "ic_devices", sizeDp = 20f), bundleIcons = bundle.icons) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        InviteRoleCard(
                            title = stringResource(R.string.device_receive_view),
                            desc = stringResource(R.string.pairing_role_relay_desc),
                            selected = inviteRole == "RELAY",
                            onClick = { inviteRole = "RELAY" },
                            modifier = Modifier.weight(1f),
                        )
                        InviteRoleCard(
                            title = stringResource(R.string.device_view_only),
                            desc = stringResource(R.string.pairing_role_viewer_desc),
                            selected = inviteRole == "VIEWER",
                            onClick = { inviteRole = "VIEWER" },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Button(
                        onClick = {
                            val trimmed = inviteDeviceName.trim()
                            if (trimmed.isEmpty()) {
                                onShowToast("Enter a name for the new device")
                                return@Button
                            }
                            inviteLoading = true
                            onCreateInvite(trimmed, inviteRole) { result ->
                                inviteLoading = false
                                val created = result.getOrNull()
                                if (created != null) {
                                    generatedItem = created
                                    val qrPayload = PairingTokenCodec.buildPairingUri(
                                        token = created.pairingCode.orEmpty(),
                                        ownerUid = created.ownerUid,
                                    )
                                    onGenerateQrBitmap(qrPayload) { bmp -> generatedQrBitmap = bmp }
                                } else {
                                    onShowToast(result.exceptionOrNull()?.message ?: "Failed to create invite")
                                }
                            }
                        },
                        enabled = !inviteLoading,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        SduiIcon(iconRef = SduiIconRef(iconId = "ic_qr_code", sizeDp = 18f), bundleIcons = bundle.icons)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(if (inviteLoading) R.string.pairing_generating else R.string.pairing_generate_btn),
                            style = PayHookTheme.typography.labelLg,
                        )
                    }
                } else {
                    val formattedCode = Formatters.formatPairingTokenForDisplay(inviteReady.pairingCode.orEmpty())
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.pairing_ready_for_fmt, inviteReady.deviceName),
                            style = PayHookTheme.typography.titleMd,
                            color = colors.onSurface,
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SduiIcon(iconRef = SduiIconRef(iconId = "ic_schedule", sizeDp = 14f), bundleIcons = bundle.icons, fallbackTint = colors.primary)
                            Text(text = stringResource(R.string.pairing_code_expires), style = PayHookTheme.typography.labelSm, color = colors.primary)
                        }

                        Column(
                            modifier = Modifier
                                .width(248.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val bmp = generatedQrBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = stringResource(R.string.cd_pairing_qr),
                                    modifier = Modifier.size(200.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            } else {
                                Box(modifier = Modifier.size(200.dp))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.pairing_qr_scan_instruction),
                                style = PayHookTheme.typography.labelSm,
                                color = colors.qrDialogCardText,
                                textAlign = TextAlign.Center,
                            )
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
                        ) {
                            Text(
                                text = formattedCode,
                                style = PayHookTheme.typography.monoMd,
                                color = colors.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { onCopyCode(formattedCode) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(999.dp)) {
                                SduiIcon(iconRef = SduiIconRef(iconId = "ic_copy", sizeDp = 16f), bundleIcons = bundle.icons)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_copy_code), style = PayHookTheme.typography.labelMd)
                            }
                            Button(onClick = { onShareCode(formattedCode) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(999.dp)) {
                                SduiIcon(iconRef = SduiIconRef(iconId = "ic_share", sizeDp = 16f), bundleIcons = bundle.icons)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share", style = PayHookTheme.typography.labelMd)
                            }
                        }

                        TextButton(
                            onClick = {
                                generatedItem = null
                                generatedQrBitmap = null
                                inviteDeviceName = ""
                            },
                        ) {
                            Text(stringResource(R.string.pairing_create_another), style = PayHookTheme.typography.labelMd)
                        }
                    }
                }
            } else {
                // Non-owner tabs: Join store vs Admin sign in
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceContainerLow)
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!adminTabSelected) colors.primaryContainer else Color.Transparent)
                            .clickable { adminTabSelected = false }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.pairing_tab_join),
                            style = PayHookTheme.typography.labelMd,
                            color = if (!adminTabSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (adminTabSelected) colors.primaryContainer else Color.Transparent)
                            .clickable { adminTabSelected = true }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.pairing_tab_admin),
                            style = PayHookTheme.typography.labelMd,
                            color = if (adminTabSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }

                if (!adminTabSelected) {
                    OutlinedTextField(
                        value = joinCode,
                        onValueChange = { joinCode = it.take(45) },
                        label = { Text(stringResource(R.string.onboarding_pair_digits_hint)) },
                        prefix = { Text("PHK-", color = colors.primary) },
                        textStyle = PayHookTheme.typography.monoMd,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                        shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = joinDeviceName,
                        onValueChange = { joinDeviceName = it.take(40) },
                        label = { Text(stringResource(R.string.pairing_join_device_name_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            val code = joinCode.trim()
                            val payloadToClaim = scannedPayload?.takeIf {
                                PairingTokenCodec.parsePairingCode(it) == Formatters.normalizePairingToken(code)
                            } ?: code
                            scannedPayload = null
                            joinLoading = true
                            onClaimPairing(payloadToClaim, joinDeviceName.trim().ifEmpty { null }) { res ->
                                joinLoading = false
                                val paired = res.getOrNull()
                                if (paired != null) {
                                    onShowToast("Paired as ${paired.deviceName}")
                                    onDismiss()
                                } else {
                                    onShowToast(res.exceptionOrNull()?.message ?: "Pairing failed")
                                }
                            }
                        },
                        enabled = !joinLoading,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(stringResource(R.string.onboarding_connect_btn), style = PayHookTheme.typography.labelLg)
                    }
                    FilledTonalButton(
                        onClick = {
                            onScanPairingQr { raw ->
                                scannedPayload = raw
                                val parsed = PairingTokenCodec.parsePairingPayload(raw)
                                if (parsed != null) {
                                    joinCode = Formatters.formatPairingTokenForDisplay(parsed.token).removePrefix("PHK-")
                                    joinLoading = true
                                    onClaimPairing(raw, joinDeviceName.trim().ifEmpty { null }) { res ->
                                        joinLoading = false
                                        val paired = res.getOrNull()
                                        if (paired != null) {
                                            onShowToast("Paired as ${paired.deviceName}")
                                            onDismiss()
                                        } else {
                                            onShowToast(res.exceptionOrNull()?.message ?: "Pairing failed")
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        SduiIcon(iconRef = SduiIconRef(iconId = "ic_qr_code_scanner", sizeDp = 20f), bundleIcons = bundle.icons)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.onboarding_scan_qr_btn), style = PayHookTheme.typography.labelLg)
                    }
                } else {
                    OutlinedTextField(
                        value = adminEmail,
                        onValueChange = { adminEmail = it },
                        label = { Text(stringResource(R.string.hint_owner_email)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = adminPassword,
                        onValueChange = { adminPassword = it },
                        label = { Text(stringResource(R.string.hint_owner_password)) },
                        singleLine = true,
                        visualTransformation = if (pwdVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { pwdVisible = !pwdVisible }) {
                                Text(if (pwdVisible) "Hide" else "Show", style = PayHookTheme.typography.labelSm)
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                adminLoading = true
                                onSignInOwner(adminEmail.trim(), adminPassword, false) { res ->
                                    adminLoading = false
                                    res.onSuccess { email ->
                                        onShowToast("Admin connected ($email)")
                                        onDismiss()
                                    }.onFailure { err ->
                                        onShowToast(err.message ?: "Sign in failed")
                                    }
                                }
                            },
                            enabled = !adminLoading,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(stringResource(R.string.onboarding_mode_signin), style = PayHookTheme.typography.labelLg)
                        }
                        OutlinedButton(
                            onClick = {
                                adminLoading = true
                                onSignInOwner(adminEmail.trim(), adminPassword, true) { res ->
                                    adminLoading = false
                                    res.onSuccess { email ->
                                        onShowToast("Admin connected ($email)")
                                        onDismiss()
                                    }.onFailure { err ->
                                        onShowToast(err.message ?: "Registration failed")
                                    }
                                }
                            },
                            enabled = !adminLoading,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(stringResource(R.string.onboarding_mode_register), style = PayHookTheme.typography.labelLg)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteRoleCard(
    title: String,
    desc: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) colors.primary else colors.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = PayHookTheme.typography.titleMd,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
            )
            Text(
                text = desc,
                style = PayHookTheme.typography.labelSm,
                color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantProfileDialog(
    state: QrUiState,
    bundle: SduiBundle,
    onDismiss: () -> Unit,
    onScanMerchantQr: () -> Unit,
    onUploadMerchantQr: () -> Unit,
    onSave: (upiId: String, payeeName: String, defaultNote: String?, onResult: (Result<Unit>) -> Unit) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current
    val savedProfileMessage = stringResource(R.string.collect_profile_saved)
    var payeeName by remember(state.payeeName) { mutableStateOf(state.payeeName) }
    var upiId by remember(state.upiId) { mutableStateOf(state.upiId) }
    var defaultNote by remember(state.defaultNote) { mutableStateOf(state.defaultNote) }
    var payeeError by remember { mutableStateOf<String?>(null) }
    var upiError by remember { mutableStateOf<String?>(null) }
    var noteError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BottomSheetHeaderRow(
                title = stringResource(R.string.collect_edit_profile_dialog_title),
                subtitle = "Configure store name and UPI handle for QR standees",
                onDismiss = onDismiss,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onScanMerchantQr,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                ) {
                    SduiIcon(iconRef = SduiIconRef(iconId = "ic_qr_code_scanner", sizeDp = 16f), bundleIcons = bundle.icons)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.collect_scan_qr_btn), style = PayHookTheme.typography.labelMd)
                }
                OutlinedButton(
                    onClick = onUploadMerchantQr,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                ) {
                    SduiIcon(iconRef = SduiIconRef(iconId = "ic_qr_code", sizeDp = 16f), bundleIcons = bundle.icons)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.collect_upload_qr_btn), style = PayHookTheme.typography.labelMd)
                }
            }

            OutlinedTextField(
                value = payeeName,
                onValueChange = { payeeName = it.take(80); payeeError = null },
                label = { Text(stringResource(R.string.collect_payee_hint)) },
                isError = payeeError != null,
                supportingText = payeeError?.let { e -> { Text(e, color = colors.error) } },
                singleLine = true,
                shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = upiId,
                onValueChange = { upiId = it.take(1024); upiError = null },
                label = { Text(stringResource(R.string.collect_upi_id_hint)) },
                isError = upiError != null,
                supportingText = upiError?.let { e -> { Text(e, color = colors.error) } },
                textStyle = PayHookTheme.typography.monoMd,
                singleLine = true,
                shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = defaultNote,
                onValueChange = { defaultNote = it.take(50); noteError = null },
                label = { Text(stringResource(R.string.collect_default_note_hint)) },
                isError = noteError != null,
                supportingText = noteError?.let { e -> { Text(e, color = colors.error) } },
                singleLine = true,
                shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                enabled = !saving,
                onClick = {
                    val check = UpiUriBuilder.validateAndBuild(
                        rawUpiId = upiId,
                        rawPayeeName = payeeName,
                        rawAmount = "",
                        rawNote = defaultNote,
                        baseUpiUri = state.baseUpiUri,
                    )
                    if (check.errors.hasErrors) {
                        payeeError = check.errors.payeeNameError
                        upiError = check.errors.upiIdError
                        noteError = check.errors.noteError
                        return@Button
                    }
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    saving = true
                    onSave(upiId, payeeName, defaultNote.ifBlank { null }) { res ->
                        saving = false
                        res.onSuccess {
                            onShowToast(savedProfileMessage)
                            onDismiss()
                        }.onFailure { err ->
                            onShowToast(err.message ?: "Unable to save UPI profile")
                        }
                    }
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).animateContentSize(),
            ) {
                if (saving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(stringResource(R.string.btn_save), style = PayHookTheme.typography.labelLg)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetAmountDialog(
    state: QrUiState,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
    onReset: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current
    var amount by remember(state.amountInput) { mutableStateOf(state.amountInput) }
    var amountError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BottomSheetHeaderRow(
                title = stringResource(R.string.collect_set_amount_dialog_title),
                subtitle = "Embedded directly in your UPI QR",
                onDismiss = onDismiss,
            )

            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it.take(10); amountError = null },
                label = { Text(stringResource(R.string.collect_set_amount_hint)) },
                prefix = {
                    Text(
                        text = "₹",
                        style = PayHookTheme.typography.headlineMd,
                        color = colors.primary,
                    )
                },
                trailingIcon = {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.primary.copy(alpha = 0.14f),
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(
                            text = "INR",
                            style = PayHookTheme.typography.labelSmBold,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                },
                textStyle = PayHookTheme.typography.headlineMd.copy(fontFeatureSettings = "tnum", letterSpacing = 0.sp),
                isError = amountError != null,
                supportingText = amountError?.let { e -> { Text(e, color = colors.error) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "100" to R.string.amt_preset_100,
                    "200" to R.string.amt_preset_200,
                    "500" to R.string.amt_preset_500,
                    "1000" to R.string.amt_preset_1000,
                ).forEach { (valStr, labelRes) ->
                    val selected = amount.trim() == valStr
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                amount = valStr
                                amountError = null
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.primary.copy(alpha = 0.16f) else colors.surfaceVariant,
                        border = BorderStroke(0.75.dp, if (selected) colors.primary else colors.outlineVariant),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = PayHookTheme.typography.labelMd.copy(fontFeatureSettings = "tnum"),
                                color = if (selected) colors.primary else colors.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!state.formattedAmount.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onReset(); onDismiss() },
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.collect_set_amount_clear), style = PayHookTheme.typography.labelMd)
                    }
                }
                Button(
                    onClick = {
                        val trimmed = amount.trim()
                        if (trimmed.isEmpty()) {
                            onReset()
                            onDismiss()
                            return@Button
                        }
                        val check = UpiUriBuilder.validateAndBuild(
                            rawUpiId = state.upiId,
                            rawPayeeName = state.payeeName,
                            rawAmount = trimmed,
                            rawNote = state.noteInput,
                            baseUpiUri = state.baseUpiUri,
                        )
                        if (check.errors.amountError != null) {
                            amountError = check.errors.amountError
                            return@Button
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onApply(trimmed)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.collect_set_amount_apply), style = PayHookTheme.typography.labelLg)
                }
            }
        }
    }
}

@Composable
fun FullscreenQrDialog(
    state: QrUiState,
    onDismiss: () -> Unit,
) {
    val bitmap = state.qrBitmap ?: return
    val colors = PayHookTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.qrDialogBackground)
                .clickable(onClick = onDismiss)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = state.payeeName,
                    style = PayHookTheme.typography.headlineMd,
                    color = colors.qrDialogText,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                state.formattedAmount?.takeIf { it.isNotBlank() }?.let { fixedAmount ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.statusSentBg,
                    ) {
                        Text(
                            text = stringResource(R.string.collect_mode_fixed_badge_fmt, fixedAmount),
                            style = PayHookTheme.typography.labelMd.copy(fontFeatureSettings = "tnum"),
                            color = colors.statusSentText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .widthIn(max = 520.dp)
                    .aspectRatio(1f / 1.12f),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_upi_qr_image),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentScale = ContentScale.Fit,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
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
                        Text(
                            text = state.upiId,
                            style = PayHookTheme.typography.monoMd,
                            color = colors.qrDialogCardText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.qr_dialog_scan_hint),
                    style = PayHookTheme.typography.titleMd,
                    color = colors.qrDialogText,
                    textAlign = TextAlign.Center,
                )
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(stringResource(R.string.btn_close), style = PayHookTheme.typography.labelMd)
                }
            }
        }
    }
}

@Composable
fun CapturePermissionsDialog(
    bundle: SduiBundle,
    permissions: SystemPermissionsSnapshot,
    onPermissionAction: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val screen = bundle.screens[SduiScreenId.DIALOG_CAPTURE_PERMISSIONS]
    val node = screen?.root as? SduiNode.PermissionsChecklistCompositeNode
        ?: SduiNode.PermissionsChecklistCompositeNode(id = "fallback_perms")
    val env = SduiRenderEnvironment(bundle = bundle, bindingContext = SduiBindingContext())

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLowest,
        title = { Text(stringResource(R.string.settings_permissions_dialog_title), style = PayHookTheme.typography.titleLg) },
        text = {
            PermissionsChecklistComposite(
                node = node,
                env = env,
                permissions = permissions,
                onPermissionAction = onPermissionAction,
            )
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.btn_close)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportFormatDialog(
    rowCount: Int,
    onDismiss: () -> Unit,
    onSelectFormat: (asCsv: Boolean) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BottomSheetHeaderRow(
                title = "Export Transactions",
                subtitle = "$rowCount payment record${if (rowCount == 1) "" else "s"} ready to export",
                onDismiss = onDismiss,
            )

            Surface(
                color = colors.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.75.dp, colors.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .tactileClickable(pressScale = 0.985f) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelectFormat(true)
                        onDismiss()
                    },
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("CSV Spreadsheet", style = PayHookTheme.typography.titleMd, color = colors.onSurface)
                    Text("Open directly in Excel, Google Sheets, or accounting tools", style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                }
            }

            Surface(
                color = colors.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.75.dp, colors.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .tactileClickable(pressScale = 0.985f) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelectFormat(false)
                        onDismiss()
                    },
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("JSON Archive", style = PayHookTheme.typography.titleMd, color = colors.onSurface)
                    Text("Full structured transaction payload for developers and backups", style = PayHookTheme.typography.labelSm, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun RenameDeviceDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = PayHookTheme.colors
    var name by remember(initialName) { mutableStateOf(initialName) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLowest,
        title = { Text(stringResource(R.string.rename_device_title), style = PayHookTheme.typography.titleLg) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40); error = null },
                label = { Text(stringResource(R.string.rename_device_hint)) },
                isError = error != null,
                supportingText = error?.let { e -> { Text(e, color = colors.error) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        error = "Device name cannot be empty"
                        return@Button
                    }
                    onConfirm(trimmed)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.btn_save))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeDeviceRoleDialog(
    device: ConnectedDeviceItem,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current
    var selectedRole by remember(device.role) { mutableStateOf(if (device.role == "RELAY") "RELAY" else "VIEWER") }
    val options = listOf(
        "RELAY" to stringResource(R.string.device_receive_view),
        "VIEWER" to stringResource(R.string.device_view_only),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = dims.sheetTopCornerRadiusDp.dp, topEnd = dims.sheetTopCornerRadiusDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BottomSheetHeaderRow(
                title = stringResource(R.string.dialog_change_role_title),
                subtitle = device.deviceName.ifBlank { device.deviceId },
                onDismiss = onDismiss,
            )

            options.forEach { (role, label) ->
                val isSelected = selectedRole == role
                Surface(
                    color = if (isSelected) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainerLow,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(if (isSelected) 1.25.dp else 0.75.dp, if (isSelected) colors.primary else colors.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedRole = role
                        },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = { selectedRole = role })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = label, style = PayHookTheme.typography.bodyMd, color = colors.onSurface)
                    }
                }
            }

            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onConfirm(selectedRole)
                    onDismiss()
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.btn_save), style = PayHookTheme.typography.labelLg)
            }
        }
    }
}

@Composable
fun SimpleConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = PayHookTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLowest,
        title = { Text(title, style = PayHookTheme.typography.titleLg) },
        text = { Text(message, style = PayHookTheme.typography.bodyMd, color = colors.onSurfaceVariant) },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(); onDismiss() },
                colors = if (destructive) {
                    ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text(confirmLabel)
            }
        },
    )
}
