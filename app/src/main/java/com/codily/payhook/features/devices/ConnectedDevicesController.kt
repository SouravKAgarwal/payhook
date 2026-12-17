package com.codily.payhook.features.devices

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.IncludeConnectedPairingDrawerBinding
import com.codily.payhook.databinding.ScreenConnectedDevicesBinding
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

class ConnectedDevicesController(
    private val activity: AppCompatActivity,
    private val binding: ScreenConnectedDevicesBinding,
    private val onBack: () -> Unit,
    private val onCreatePairingToken: (deviceName: String, role: String, onResult: (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    private val onClaimPairingToken: (code: String, customName: String?, onResult: (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    private val onSignInOwner: (email: String, password: String, createAccount: Boolean, onResult: (Result<String>) -> Unit) -> Unit,
    private val onSignOutOwner: (onComplete: () -> Unit) -> Unit,
    private val onDisconnectStore: (onComplete: () -> Unit) -> Unit,
    private val onRenameDevice: (deviceId: String, newName: String, onResult: (Result<Unit>) -> Unit) -> Unit,
    private val onUpdateDeviceRole: (device: ConnectedDeviceItem, newRole: String, onResult: (Result<Unit>) -> Unit) -> Unit,
    private val onRevokeDevice: (device: ConnectedDeviceItem, onResult: (Result<Unit>) -> Unit) -> Unit,
    private val onSetPublishEnabled: (Boolean) -> Unit,
    private val onClearSharedFeed: (onResult: (Result<Unit>) -> Unit) -> Unit,
    private val onScanPairingQr: ((String) -> Unit) -> Unit,
    private val onGenerateQrBitmap: (payload: String, onReady: (Bitmap?) -> Unit) -> Unit,
    private val onResetAlertBaseline: () -> Unit,
) {
    private var isBindingSwitches = false
    private var lastState: DevicesUiState = DevicesUiState()
    private var scannedPairingPayload: String? = null
    private var pairingBindingInstance: IncludeConnectedPairingDrawerBinding? = null
    private var pairingDialog: BottomSheetDialog? = null
    private var selectedInviteRole: String = "RELAY"
    private var adminSignInTabSelected: Boolean = false

    private val deviceAdapter = ConnectedDeviceAdapter(
        onRoleClick = { device -> showChangeDeviceRoleDialog(device) },
        onRenameClick = { device -> showRenameDeviceDialog(device.deviceId, device.deviceName) },
    ) { device -> confirmRemoveDevice(device) }

    fun bind() {
        binding.rvConnectedDevices.layoutManager = LinearLayoutManager(activity)
        binding.rvConnectedDevices.adapter = deviceAdapter

        binding.btnConnectedBack.setOnClickListener { onBack() }

        binding.btnRenameThisDevice.setOnClickListener { anchor ->
            PopupMenu(activity, anchor).apply {
                menu.add(0, 0, 0, R.string.btn_rename_device)
                setOnMenuItemClickListener {
                    showRenameDeviceDialog(lastState.myDeviceId, lastState.myDeviceName)
                    true
                }
                show()
            }
        }

        binding.btnPairDevice.setOnClickListener {
            val drawer = ensurePairingDrawer()
            if (lastState.isOwner) {
                showOwnerInviteFormStage()
                showPairingDialog(openAdminTab = false)
                drawer.etNewDeviceName.requestFocus()
            } else {
                showPairingDialog(openAdminTab = false)
                drawer.etJoinPairingCode.requestFocus()
            }
        }

        val ownerCard = binding.cardOwnerAccount
        ownerCard.btnDisconnectStore.setOnClickListener {
            confirmDisconnectStore()
        }

        ownerCard.btnOwnerAccountAction.setOnClickListener {
            if (lastState.isOwner) {
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.dialog_owner_signout_title)
                    .setMessage(R.string.dialog_owner_signout_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.btn_owner_sign_out) { _, _ ->
                        onSignOutOwner {
                            Toast.makeText(activity, "Admin disconnected", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .show()
            } else {
                val drawer = ensurePairingDrawer()
                showPairingDialog(openAdminTab = true)
                drawer.etInlineOwnerEmail.requestFocus()
            }
        }

        setupSwitchWithDescription(
            ownerCard.switchSharedPublish,
            R.string.switch_shared_publish_desc,
        ) { _, isChecked ->
            if (!isBindingSwitches) {
                onSetPublishEnabled(isChecked)
            }
        }

        ownerCard.rowClearSharedFeed.setOnClickListener {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.dialog_clear_shared_title)
                .setMessage(R.string.dialog_clear_shared_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.btn_clear_confirm) { _, _ ->
                    onClearSharedFeed { result ->
                        if (result.isSuccess) {
                            Toast.makeText(activity, "Shared feed cleared", Toast.LENGTH_SHORT).show()
                        } else {
                            val err = result.exceptionOrNull()
                            Toast.makeText(
                                activity,
                                err?.message ?: "Failed to clear shared feed",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
                .show()
        }
    }

    private fun ensurePairingDrawer(): IncludeConnectedPairingDrawerBinding {
        pairingBindingInstance?.let { return it }

        val drawer = IncludeConnectedPairingDrawerBinding.inflate(activity.layoutInflater)
        pairingBindingInstance = drawer

        drawer.root.alpha = if (lastState.isOnline) 1f else 0.6f
        drawer.btnPairingClose.setOnClickListener { dismissPairingDialog() }
        drawer.cardRoleRelay.setOnClickListener { selectInviteRole("RELAY") }
        drawer.cardRoleViewer.setOnClickListener { selectInviteRole("VIEWER") }
        drawer.segJoinStore.setOnClickListener { selectNonOwnerTab(adminTab = false) }
        drawer.segAdminSignIn.setOnClickListener { selectNonOwnerTab(adminTab = true) }
        drawer.btnCreateAnotherInvite.setOnClickListener {
            showOwnerInviteFormStage()
            drawer.etNewDeviceName.requestFocus()
        }
        drawer.etNewDeviceName.doAfterTextChanged { drawer.tilNewDeviceName.error = null }
        drawer.etJoinPairingCode.doAfterTextChanged { drawer.tilJoinPairingCode.error = null }
        drawer.etInlineOwnerEmail.doAfterTextChanged { drawer.tilInlineOwnerEmail.error = null }
        drawer.etInlineOwnerPassword.doAfterTextChanged { drawer.tilInlineOwnerPassword.error = null }

        drawer.btnGeneratePairingCode.setOnClickListener {
            val name = drawer.etNewDeviceName.text?.toString()?.trim().orEmpty()
            val role = selectedInviteRole
            if (name.isEmpty()) {
                drawer.tilNewDeviceName.error = "Enter a device name"
                return@setOnClickListener
            }
            setPairingGenerationLoading(loading = true)
            onCreatePairingToken(name, role) { result ->
                setPairingGenerationLoading(false)
                val created = result.getOrNull()
                if (created != null) {
                    drawer.etNewDeviceName.setText("")
                    drawer.tilNewDeviceName.error = null
                    val token = created.pairingCode.orEmpty()
                    drawer.tvInvitedDeviceSummary.text = activity.getString(
                        R.string.pairing_ready_for_fmt,
                        created.deviceName,
                    )
                    drawer.tvGeneratedPairingCode.text = Formatters.formatPairingTokenForDisplay(token)
                    drawer.layoutInviteForm.visibility = View.GONE
                    drawer.layoutGeneratedCodeBox.visibility = View.VISIBLE
                    drawer.btnCopyPairingCode.setText(R.string.btn_copy_code)
                    drawer.ivGeneratedPairingQr.visibility = View.GONE

                    val qrUri = PairingTokenCodec.buildPairingUri(token, created.ownerUid)
                    onGenerateQrBitmap(qrUri) { qrBitmap ->
                        if (qrBitmap != null) {
                            drawer.ivGeneratedPairingQr.setImageBitmap(qrBitmap)
                            drawer.ivGeneratedPairingQr.visibility = View.VISIBLE
                        } else {
                            drawer.ivGeneratedPairingQr.visibility = View.GONE
                        }
                    }
                    Toast.makeText(
                        activity,
                        "Invitation ready — share QR or token (5 min)",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    val err = result.exceptionOrNull()
                    Toast.makeText(
                        activity,
                        err?.message ?: "Failed to create device",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }

        drawer.btnCopyPairingCode.setOnClickListener {
            val code = drawer.tvGeneratedPairingCode.text.toString().trim()
            if (code.isNotEmpty()) {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Pairing Token", code))
                drawer.btnCopyPairingCode.setText(R.string.btn_copied_code)
                Toast.makeText(activity, "Pairing token copied", Toast.LENGTH_SHORT).show()
            }
        }

        drawer.btnJoinScanQr.setOnClickListener {
            onScanPairingQr { scannedPayload ->
                scannedPairingPayload = scannedPayload
                val token = PairingTokenCodec.parsePairingCode(scannedPayload) ?: scannedPayload
                drawer.etJoinPairingCode.setText(
                    Formatters.formatPairingTokenForDisplay(token).removePrefix("PHK-"),
                )
                pairWithEnteredCode()
            }
        }

        drawer.btnJoinWithCode.setOnClickListener {
            pairWithEnteredCode()
        }

        drawer.btnInlineOwnerSignIn.setOnClickListener {
            submitOwnerAuth(
                drawer.etInlineOwnerEmail.text.toString(),
                drawer.etInlineOwnerPassword.text.toString(),
                createAccount = false,
            )
        }

        drawer.btnInlineOwnerRegister.setOnClickListener {
            submitOwnerAuth(
                drawer.etInlineOwnerEmail.text.toString(),
                drawer.etInlineOwnerPassword.text.toString(),
                createAccount = true,
            )
        }

        return drawer
    }

    private fun setupSwitchWithDescription(
        switchView: MaterialSwitch,
        labelRes: Int,
        onCheckedChanged: (MaterialSwitch, Boolean) -> Unit,
    ) {
        updateSwitchStateDescription(switchView, labelRes, switchView.isChecked)
        switchView.setOnCheckedChangeListener { _, isChecked ->
            updateSwitchStateDescription(switchView, labelRes, isChecked)
            onCheckedChanged(switchView, isChecked)
        }
    }

    private fun updateSwitchStateDescription(
        switchView: MaterialSwitch,
        labelRes: Int,
        isChecked: Boolean,
    ) {
        val stateLabel = if (isChecked) "enabled" else "disabled"
        ViewCompat.setStateDescription(switchView, "${activity.getString(labelRes)}, $stateLabel")
    }

    internal fun showPairingDialog(openAdminTab: Boolean = false) {
        val drawer = ensurePairingDrawer()
        val isOwner = lastState.isOwner
        drawer.tvPairingSheetTitle.setText(
            if (isOwner) R.string.pairing_new_device_title else R.string.pairing_join_title,
        )
        drawer.tvPairingSheetSubtitle.setText(
            if (isOwner) R.string.pairing_sheet_owner_subtitle else R.string.pairing_sheet_join_subtitle,
        )
        drawer.layoutOwnerAddDevice.visibility = if (isOwner) View.VISIBLE else View.GONE
        drawer.layoutOwnerSignInForm.visibility = if (isOwner) View.GONE else View.VISIBLE
        if (isOwner) {
            selectInviteRole(selectedInviteRole)
        } else {
            selectNonOwnerTab(openAdminTab)
        }

        val dialog = pairingDialog ?: BottomSheetDialog(activity).apply {
            setContentView(drawer.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }.also { pairingDialog = it }

        if (!dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
            dialog.show()
        }
    }

    internal fun showOwnerInviteFormStage() {
        val drawer = ensurePairingDrawer()
        drawer.layoutInviteForm.visibility = View.VISIBLE
        drawer.layoutGeneratedCodeBox.visibility = View.GONE
        drawer.ivGeneratedPairingQr.setImageDrawable(null)
        drawer.ivGeneratedPairingQr.visibility = View.GONE
    }

    internal fun selectInviteRole(role: String) {
        selectedInviteRole = if (role == "VIEWER") "VIEWER" else "RELAY"
        val drawer = pairingBindingInstance ?: return
        val density = activity.resources.displayMetrics.density
        val activeStroke = (1.5f * density).toInt().coerceAtLeast(2)
        val inactiveStroke = (1f * density).toInt().coerceAtLeast(1)

        val primary = MaterialColors.getColor(drawer.cardRoleRelay, androidx.appcompat.R.attr.colorPrimary)
        val primaryContainer = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorPrimaryContainer,
        )
        val onPrimaryContainer = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorOnPrimaryContainer,
        )
        val surfaceContainerLow = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorSurfaceContainerLow,
        )
        val outlineVariant = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorOutlineVariant,
        )
        val onSurface = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorOnSurface,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            drawer.cardRoleRelay,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )

        val relaySelected = selectedInviteRole == "RELAY"
        drawer.cardRoleRelay.setCardBackgroundColor(if (relaySelected) primaryContainer else surfaceContainerLow)
        drawer.cardRoleRelay.strokeColor = if (relaySelected) primary else outlineVariant
        drawer.cardRoleRelay.strokeWidth = if (relaySelected) activeStroke else inactiveStroke
        drawer.ivRoleRelayCheck.visibility = if (relaySelected) View.VISIBLE else View.INVISIBLE
        drawer.ivRoleRelayIcon.imageTintList = ColorStateList.valueOf(
            if (relaySelected) onPrimaryContainer else onSurfaceVariant,
        )
        drawer.tvRoleRelayTitle.setTextColor(if (relaySelected) onPrimaryContainer else onSurface)
        drawer.tvRoleRelayDesc.setTextColor(if (relaySelected) onPrimaryContainer else onSurfaceVariant)

        drawer.cardRoleViewer.setCardBackgroundColor(if (!relaySelected) primaryContainer else surfaceContainerLow)
        drawer.cardRoleViewer.strokeColor = if (!relaySelected) primary else outlineVariant
        drawer.cardRoleViewer.strokeWidth = if (!relaySelected) activeStroke else inactiveStroke
        drawer.ivRoleViewerCheck.visibility = if (!relaySelected) View.VISIBLE else View.INVISIBLE
        drawer.ivRoleViewerIcon.imageTintList = ColorStateList.valueOf(
            if (!relaySelected) onPrimaryContainer else onSurfaceVariant,
        )
        drawer.tvRoleViewerTitle.setTextColor(if (!relaySelected) onPrimaryContainer else onSurface)
        drawer.tvRoleViewerDesc.setTextColor(if (!relaySelected) onPrimaryContainer else onSurfaceVariant)
    }

    internal fun selectNonOwnerTab(adminTab: Boolean) {
        adminSignInTabSelected = adminTab
        val drawer = pairingBindingInstance ?: return
        drawer.layoutJoinStoreSection.visibility = if (adminTab) View.GONE else View.VISIBLE
        drawer.layoutAdminSignInSection.visibility = if (adminTab) View.VISIBLE else View.GONE

        val onPrimaryContainer = MaterialColors.getColor(
            drawer.layoutNonOwnerSegments,
            com.google.android.material.R.attr.colorOnPrimaryContainer,
        )
        val onSurfaceVariant = MaterialColors.getColor(
            drawer.layoutNonOwnerSegments,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        if (adminTab) {
            drawer.segJoinStore.setBackgroundResource(0)
            drawer.segJoinStore.setTextColor(onSurfaceVariant)
            drawer.segAdminSignIn.setBackgroundResource(R.drawable.bg_segment_active)
            drawer.segAdminSignIn.setTextColor(onPrimaryContainer)
        } else {
            drawer.segJoinStore.setBackgroundResource(R.drawable.bg_segment_active)
            drawer.segJoinStore.setTextColor(onPrimaryContainer)
            drawer.segAdminSignIn.setBackgroundResource(0)
            drawer.segAdminSignIn.setTextColor(onSurfaceVariant)
        }
    }

    fun dismissPairingDialog() {
        pairingDialog?.dismiss()
    }

    private fun setPairingGenerationLoading(loading: Boolean) {
        val drawer = pairingBindingInstance ?: return
        drawer.btnGeneratePairingCode.isEnabled = !loading
        drawer.btnGeneratePairingCode.setText(
            if (loading) R.string.pairing_generating else R.string.pairing_generate_btn,
        )
    }

    fun showLoading() {
        deviceAdapter.submitSkeletons(5)
        binding.rvConnectedDevices.visibility = View.VISIBLE
    }

    private fun showOfflineBanner() {
        pairingBindingInstance?.root?.alpha = 0.6f
        binding.cardOwnerAccount.root.alpha = 0.6f
    }

    private fun hideOfflineBanner() {
        pairingBindingInstance?.root?.alpha = 1f
        binding.cardOwnerAccount.root.alpha = 1f
    }

    fun render(state: DevicesUiState) {
        lastState = state
        if (state.isLoading) {
            showLoading()
        } else {
            updateDevicesList(state)
        }
        updateOwnerUiState(state)
        if (state.isOnline) {
            hideOfflineBanner()
        } else {
            showOfflineBanner()
        }
    }

    private fun updateDevicesList(state: DevicesUiState) {
        if (!state.isOwner) {
            binding.rvConnectedDevices.visibility = View.GONE
            binding.tvConnectedDevicesEmpty.visibility = View.GONE
            deviceAdapter.submitDevices(emptyList(), canManage = false)
            binding.tvAuthorizedDevicesTitle.setText(R.string.device_this_device_title)
            binding.tvConnectedSummaryTitle.text = if (state.isPairedUser) {
                activity.getString(R.string.devices_paired_store)
            } else {
                activity.resources.getQuantityString(R.plurals.devices_added_count, 1, 1)
            }
            return
        }

        val activeDevices = state.devices.filter { it.status != "REVOKED" }
        val otherDevices = activeDevices.filter { it.deviceId != state.myDeviceId }

        if (otherDevices.isEmpty()) {
            binding.rvConnectedDevices.visibility = View.GONE
            binding.tvConnectedDevicesEmpty.visibility = View.VISIBLE
            deviceAdapter.submitDevices(emptyList(), canManage = true)
        } else {
            binding.rvConnectedDevices.visibility = View.VISIBLE
            binding.tvConnectedDevicesEmpty.visibility = View.GONE
            deviceAdapter.submitDevices(otherDevices, canManage = true)
        }

        binding.tvAuthorizedDevicesTitle.setText(R.string.authorized_devices_title)
        val totalActive = maxOf(1, activeDevices.size)
        binding.tvConnectedSummaryTitle.text = activity.resources.getQuantityString(
            R.plurals.devices_added_count,
            totalActive,
            totalActive,
        )
    }

    private fun updateOwnerUiState(state: DevicesUiState) {
        val isOwner = state.isOwner
        val isPaired = state.isPairedUser
        val isRelay = !isOwner && isPaired && state.capabilities.canListen
        val publishOn = state.isPublishEnabled
        val ownerCard = binding.cardOwnerAccount

        binding.tvThisDeviceName.text = state.myDeviceName
        binding.tvThisDeviceModel.text = ConnectedDeviceAdapter.classifyDeviceType(
            model = state.myDeviceModel,
            status = "ONLINE",
        )
        val thisDevice = state.devices.firstOrNull { it.deviceId == state.myDeviceId }
        val lastActiveAt = thisDevice?.lastSeenAt?.takeIf { it > 0L }
            ?: System.currentTimeMillis().takeIf { state.myDeviceId.isNotBlank() }
            ?: 0L
        binding.tvThisDeviceLastActive.text =
            ConnectedDeviceAdapter.formatLastActive(lastActiveAt, activity)

        isBindingSwitches = true
        if (isOwner) {
            binding.btnPairDevice.visibility = View.VISIBLE
            binding.btnPairDevice.setText(R.string.btn_pair_device)
            pairingBindingInstance?.apply {
                layoutOwnerAddDevice.visibility = View.VISIBLE
                layoutOwnerSignInForm.visibility = View.GONE
            }
            ownerCard.tvOwnerAccountTitle.setText(R.string.shared_owner_connected)
            ownerCard.tvOwnerAccountDesc.setText(R.string.shared_owner_signed_in_desc)
            ownerCard.btnOwnerAccountAction.visibility = View.VISIBLE
            ownerCard.btnOwnerAccountAction.setText(R.string.btn_owner_sign_out)
            ownerCard.btnDisconnectStore.visibility = View.GONE
            ownerCard.layoutSharedPublishToggle.visibility = View.VISIBLE
            ownerCard.divClearSharedFeed.visibility = View.VISIBLE
            ownerCard.rowClearSharedFeed.visibility = View.VISIBLE

            if (ownerCard.switchSharedPublish.isChecked != publishOn) {
                ownerCard.switchSharedPublish.isChecked = publishOn
            }
            updateSwitchStateDescription(
                ownerCard.switchSharedPublish,
                R.string.switch_shared_publish_desc,
                publishOn,
            )
        } else {
            binding.btnPairDevice.visibility = if (isPaired) View.GONE else View.VISIBLE
            binding.btnPairDevice.setText(R.string.btn_join_device)
            pairingBindingInstance?.apply {
                layoutOwnerAddDevice.visibility = View.GONE
                layoutOwnerSignInForm.visibility = View.VISIBLE
            }
            if (isPaired) {
                ownerCard.tvOwnerAccountTitle.setText(R.string.shared_team_paired_title)
                ownerCard.tvOwnerAccountDesc.setText(R.string.shared_team_paired_desc)
                ownerCard.btnDisconnectStore.visibility = View.VISIBLE
                ownerCard.btnOwnerAccountAction.visibility = View.GONE
            } else {
                ownerCard.tvOwnerAccountTitle.setText(R.string.shared_owner_signed_out)
                ownerCard.tvOwnerAccountDesc.setText(R.string.shared_owner_signed_out_desc)
                ownerCard.btnDisconnectStore.visibility = View.GONE
                ownerCard.btnOwnerAccountAction.visibility = View.VISIBLE
                ownerCard.btnOwnerAccountAction.setText(R.string.btn_owner_connect)
            }
            ownerCard.layoutSharedPublishToggle.visibility = if (isRelay) View.VISIBLE else View.GONE
            ownerCard.divClearSharedFeed.visibility = View.GONE
            ownerCard.rowClearSharedFeed.visibility = View.GONE

            if (isRelay) {
                if (ownerCard.switchSharedPublish.isChecked != publishOn) {
                    ownerCard.switchSharedPublish.isChecked = publishOn
                }
                updateSwitchStateDescription(
                    ownerCard.switchSharedPublish,
                    R.string.switch_shared_publish_desc,
                    publishOn,
                )
            }
        }
        isBindingSwitches = false
    }

    private fun pairWithEnteredCode() {
        val drawer = ensurePairingDrawer()
        val code = drawer.etJoinPairingCode.text?.toString()?.trim().orEmpty()
        val scanned = scannedPairingPayload?.takeIf {
            PairingTokenCodec.parsePairingCode(it) == Formatters.normalizePairingToken(code)
        }
        val payloadToClaim = scanned ?: code
        scannedPairingPayload = null
        val customName = drawer.etJoinDeviceName.text?.toString()?.trim()?.ifEmpty { null }
        drawer.btnJoinWithCode.isEnabled = false
        onClaimPairingToken(payloadToClaim, customName) { result ->
            drawer.btnJoinWithCode.isEnabled = true
            val paired = result.getOrNull()
            if (paired != null) {
                drawer.etJoinPairingCode.setText("")
                drawer.etJoinDeviceName.setText("")
                dismissPairingDialog()
                onResetAlertBaseline()
                Toast.makeText(activity, "Paired as ${paired.deviceName}", Toast.LENGTH_SHORT).show()
            } else {
                val err = result.exceptionOrNull()
                Toast.makeText(activity, err?.message ?: "Pairing failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun submitOwnerAuth(email: String, password: String, createAccount: Boolean) {
        if (email.isBlank() || (password.length < 6)) {
            Toast.makeText(
                activity,
                "Enter a valid email and password (min 6 chars)",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val drawer = ensurePairingDrawer()
        onSignInOwner(email, password, createAccount) { result ->
            val signedInEmail = result.getOrNull()
            if (signedInEmail != null) {
                drawer.etInlineOwnerEmail.setText("")
                drawer.etInlineOwnerPassword.setText("")
                dismissPairingDialog()
                onResetAlertBaseline()
                Toast.makeText(activity, "Admin connected ($signedInEmail)", Toast.LENGTH_SHORT).show()
            } else {
                val err = result.exceptionOrNull()
                Toast.makeText(
                    activity,
                    err?.message ?: "Admin authentication failed",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun confirmDisconnectStore() {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.dialog_disconnect_store_title)
            .setMessage(R.string.dialog_disconnect_store_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_disconnect_store) { _, _ ->
                onDisconnectStore {
                    Toast.makeText(activity, "Disconnected from store", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showRenameDeviceDialog(deviceId: String, currentName: String) {
        val input = EditText(activity).apply {
            setText(currentName)
            setSelection(text.length)
            hint = activity.getString(R.string.rename_device_hint)
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.rename_device_title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isBlank()) {
                    Toast.makeText(activity, "Device name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                onRenameDevice(deviceId, newName) { result ->
                    if (result.isSuccess) {
                        Toast.makeText(activity, "Device renamed", Toast.LENGTH_SHORT).show()
                    } else {
                        val err = result.exceptionOrNull()
                        Toast.makeText(
                            activity,
                            err?.message ?: "Failed to rename device",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun showChangeDeviceRoleDialog(device: ConnectedDeviceItem) {
        val options = arrayOf(
            activity.getString(R.string.device_receive_view),
            activity.getString(R.string.device_view_only),
        )
        var selectedIndex = if (device.role == "RELAY") 0 else 1
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.dialog_change_role_title)
            .setSingleChoiceItems(options, selectedIndex) { _, which ->
                selectedIndex = which
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val targetRole = if (selectedIndex == 0) "RELAY" else "VIEWER"
                if (targetRole == device.role) return@setPositiveButton
                onUpdateDeviceRole(device, targetRole) { result ->
                    if (result.isSuccess) {
                        Toast.makeText(
                            activity,
                            "Updated ${device.deviceName} access",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        val err = result.exceptionOrNull()
                        Toast.makeText(
                            activity,
                            err?.message ?: "Failed to update role",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun confirmRemoveDevice(device: ConnectedDeviceItem) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.dialog_remove_device_title)
            .setMessage(activity.getString(R.string.dialog_remove_device_message, device.deviceName))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_remove_device) { _, _ ->
                onRevokeDevice(device) { result ->
                    if (result.isSuccess) {
                        Toast.makeText(activity, "Device removed", Toast.LENGTH_SHORT).show()
                    } else {
                        val err = result.exceptionOrNull()
                        Toast.makeText(
                            activity,
                            err?.message ?: "Failed to remove device",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            .show()
    }
}
