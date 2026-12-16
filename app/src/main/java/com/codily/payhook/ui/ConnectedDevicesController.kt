package com.codily.payhook.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.codily.payhook.ConnectedDeviceAdapter
import com.codily.payhook.ConnectedDeviceItem
import com.codily.payhook.PairingQrHelper
import com.codily.payhook.PaymentAlertNotifier
import com.codily.payhook.R
import com.codily.payhook.databinding.IncludeConnectedPairingDrawerBinding
import com.codily.payhook.databinding.ScreenConnectedDevicesBinding
import com.codily.payhook.features.devices.DevicesUiState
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
) {

    private var isBindingSwitches = false
    private var lastState: DevicesUiState = DevicesUiState()
    private var scannedPairingPayload: String? = null
    private val pairingBinding = IncludeConnectedPairingDrawerBinding.inflate(activity.layoutInflater)
    private var pairingDialog: AlertDialog? = null

    private val deviceAdapter = ConnectedDeviceAdapter(
        onRoleClick = { device -> showChangeDeviceRoleDialog(device) },
        onRenameClick = { device -> showRenameDeviceDialog(device.deviceId, device.deviceName) },
    ) { device -> confirmRemoveDevice(device) }

    fun bind() {
        binding.rvConnectedDevices.layoutManager = LinearLayoutManager(activity)
        binding.rvConnectedDevices.adapter = deviceAdapter

        binding.btnConnectedBack.setOnClickListener { onBack() }

        val drawer = pairingBinding
        val ownerCard = binding.cardOwnerAccount

        binding.btnPairDevice.setOnClickListener {
            showPairingDialog()
            if (lastState.isOwner) {
                drawer.layoutGeneratedCodeBox.visibility = View.GONE
                drawer.ivGeneratedPairingQr.visibility = View.GONE
                drawer.etNewDeviceName.requestFocus()
            } else {
                drawer.etJoinPairingCode.requestFocus()
            }
        }

        drawer.btnGeneratePairingCode.setOnClickListener {
            val name = drawer.etNewDeviceName.text.toString().trim()
            val role = if (drawer.chipGroupNewDeviceRole.checkedChipId == R.id.chipRoleRelay) "RELAY" else "VIEWER"
            if (name.isEmpty()) {
                Toast.makeText(activity, "Enter a device name", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            setPairingGenerationLoading(loading = true)
            onCreatePairingToken(name, role) { result ->
                setPairingGenerationLoading(false)
                result.onSuccess { created ->
                    drawer.etNewDeviceName.setText("")
                    val token = created.pairingCode.orEmpty()
                    drawer.tvGeneratedPairingCode.text = com.codily.payhook.Formatters.formatPairingTokenForDisplay(token)
                    drawer.layoutGeneratedCodeBox.visibility = View.VISIBLE
                    drawer.btnCopyPairingCode.setText(R.string.btn_copy_code)

                    val qrUri = PairingQrHelper.buildPairingUri(token, created.ownerUid)
                    val qrBitmap = PairingQrHelper.generateQrBitmap(qrUri)
                    if (qrBitmap != null) {
                        drawer.ivGeneratedPairingQr.setImageBitmap(qrBitmap)
                        drawer.ivGeneratedPairingQr.visibility = View.VISIBLE
                    } else {
                        drawer.ivGeneratedPairingQr.visibility = View.GONE
                    }
                    Toast.makeText(activity, "Invitation ready — share QR or token (5 min)", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(activity, err.message ?: "Failed to create device", Toast.LENGTH_LONG).show()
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
                val token = PairingQrHelper.parsePairingCode(scannedPayload) ?: scannedPayload
                scannedPairingPayload = scannedPayload
                drawer.etJoinPairingCode.setText(
                    token.removePrefix("PHK-")
                )
                pairWithEnteredCode()
            }
        }

        drawer.btnJoinWithCode.setOnClickListener {
            pairWithEnteredCode()
        }

        binding.btnRenameThisDevice.setOnClickListener {
            showRenameDeviceDialog(
                lastState.myDeviceId,
                lastState.myDeviceName,
            )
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
                            Toast.makeText(activity, "Signed out of Admin account", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .show()
            } else {
                showPairingDialog()
                drawer.etInlineOwnerEmail.requestFocus()
            }
        }

        setupSwitchWithDescription(
            ownerCard.switchSharedPublish,
            R.string.switch_shared_publish_desc,
        ) { _, isChecked ->
            if (isBindingSwitches) return@setupSwitchWithDescription
            onSetPublishEnabled(isChecked)
        }

        ownerCard.rowClearSharedFeed.setOnClickListener {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.dialog_clear_shared_title)
                .setMessage(R.string.dialog_clear_shared_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.btn_clear_confirm) { _, _ ->
                    onClearSharedFeed { result ->
                        result.onSuccess {
                            Toast.makeText(activity, "Public feed cleared", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(activity, err.message ?: "Failed to clear feed", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .show()
        }
    }

    private fun setupSwitchWithDescription(
        switch: MaterialSwitch,
        descResId: Int,
        listener: (MaterialSwitch, Boolean) -> Unit,
    ) {
        switch.setOnCheckedChangeListener { _, isChecked ->
            listener(switch, isChecked)
            updateSwitchStateDescription(switch, descResId, isChecked)
        }
    }

    private fun updateSwitchStateDescription(
        switch: MaterialSwitch,
        descResId: Int,
        isChecked: Boolean,
    ) {
        val stateDesc = activity.getString(descResId)
        val fullDesc = if (isChecked) "$stateDesc, on" else "$stateDesc, off"
        ViewCompat.setStateDescription(switch, fullDesc)
    }

    private fun showPairingDialog() {
        val dialog = pairingDialog ?: run {
            val scrollView = ScrollView(activity).apply {
                isFillViewport = true
                addView(pairingBinding.root)
            }
            MaterialAlertDialogBuilder(activity)
                .setView(scrollView)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
                .also { created ->
                    created.setOnDismissListener { pairingBinding.root.visibility = View.GONE }
                    pairingDialog = created
                }
        }
        pairingBinding.root.visibility = View.VISIBLE
        dialog.show()
    }

    private fun dismissPairingDialog() {
        pairingDialog?.dismiss()
    }

    private fun setPairingGenerationLoading(loading: Boolean) {
        val drawer = pairingBinding
        drawer.btnGeneratePairingCode.isEnabled = !loading
        drawer.btnGeneratePairingCode.setText(
            if (loading) R.string.pairing_generating else R.string.pairing_generate_btn
        )
    }

    fun showLoading() {
        deviceAdapter.submitSkeletons(5)
        binding.rvConnectedDevices.visibility = View.VISIBLE
    }

    fun showOfflineBanner() {
        pairingBinding.root.alpha = 0.6f
        binding.cardOwnerAccount.root.alpha = 0.6f
    }

    fun hideOfflineBanner() {
        pairingBinding.root.alpha = 1f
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
        val drawer = pairingBinding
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
        binding.btnRenameThisDevice.setOnClickListener { anchor ->
            PopupMenu(activity, anchor).apply {
                menu.add(0, 0, 0, R.string.btn_rename_device)
                setOnMenuItemClickListener {
                    showRenameDeviceDialog(lastState.myDeviceId, lastState.myDeviceName)
                    true
                }
            }.show()
        }

        if (isOwner) {
            binding.btnPairDevice.visibility = View.VISIBLE
            binding.btnPairDevice.setText(R.string.btn_pair_device)
            drawer.layoutOwnerAddDevice.visibility = View.VISIBLE
            drawer.layoutOwnerSignInForm.visibility = View.GONE

            ownerCard.tvOwnerAccountTitle.setText(R.string.shared_owner_connected)
            ownerCard.tvOwnerAccountDesc.setText(R.string.shared_owner_signed_in_desc)
            ownerCard.btnOwnerAccountAction.visibility = View.VISIBLE
            ownerCard.btnOwnerAccountAction.setText(R.string.btn_owner_sign_out)
            ownerCard.btnDisconnectStore.visibility = View.GONE
            ownerCard.layoutSharedPublishToggle.visibility = View.VISIBLE
            ownerCard.divClearSharedFeed.visibility = View.VISIBLE
            ownerCard.rowClearSharedFeed.visibility = View.VISIBLE

            isBindingSwitches = true
            ownerCard.switchSharedPublish.isChecked = publishOn
            isBindingSwitches = false
            updateSwitchStateDescription(ownerCard.switchSharedPublish, R.string.switch_shared_publish_desc, publishOn)
        } else {
            binding.btnPairDevice.visibility = if (isPaired) View.GONE else View.VISIBLE
            binding.btnPairDevice.setText(R.string.btn_join_device)
            drawer.layoutOwnerAddDevice.visibility = View.GONE
            drawer.layoutOwnerSignInForm.visibility = View.VISIBLE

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
                isBindingSwitches = true
                ownerCard.switchSharedPublish.isChecked = publishOn
                isBindingSwitches = false
                updateSwitchStateDescription(ownerCard.switchSharedPublish, R.string.switch_shared_publish_desc, publishOn)
            }
        }
    }

    private fun pairWithEnteredCode() {
        val drawer = pairingBinding
        val code = drawer.etJoinPairingCode.text?.toString()?.trim().orEmpty()
        val scanned = scannedPairingPayload?.takeIf {
            PairingQrHelper.parsePairingCode(it) == com.codily.payhook.Formatters.normalizePairingToken(code)
        }
        val payloadToClaim = scanned ?: code
        scannedPairingPayload = null
        val customName = drawer.etJoinDeviceName.text?.toString()?.trim()?.ifEmpty { null }
        drawer.btnJoinWithCode.isEnabled = false
        onClaimPairingToken(payloadToClaim, customName) { result ->
            drawer.btnJoinWithCode.isEnabled = true
            result.onSuccess { paired ->
                drawer.etJoinPairingCode.setText("")
                drawer.etJoinDeviceName.setText("")
                dismissPairingDialog()
                PaymentAlertNotifier.resetBaseline()
                Toast.makeText(activity, "Paired as ${paired.deviceName}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(activity, err.message ?: "Pairing failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun submitOwnerAuth(email: String, password: String, createAccount: Boolean) {
        if ((email.isBlank()) || (password.length < 6)) {
            Toast.makeText(activity, "Enter a valid email and 6+ character password", Toast.LENGTH_LONG).show()
            return
        }
        val drawer = pairingBinding
        onSignInOwner(email, password, createAccount) { result ->
            result.onSuccess { signedInEmail ->
                drawer.etInlineOwnerEmail.setText("")
                drawer.etInlineOwnerPassword.setText("")
                dismissPairingDialog()
                PaymentAlertNotifier.resetBaseline()
                Toast.makeText(activity, "Admin connected ($signedInEmail)", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(activity, err.message ?: "Admin authentication failed", Toast.LENGTH_LONG).show()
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
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isEmpty()) {
                    Toast.makeText(activity, "Device name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                onRenameDevice(deviceId, newName) { result ->
                    result.onSuccess {
                        Toast.makeText(activity, "Renamed to $newName", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, err.message ?: "Rename failed", Toast.LENGTH_LONG).show()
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
                val newRole = if (selectedIndex == 0) "RELAY" else "VIEWER"
                if (newRole == device.role) return@setPositiveButton
                onUpdateDeviceRole(device, newRole) { result ->
                    result.onSuccess {
                        Toast.makeText(
                            activity,
                            activity.getString(
                                R.string.role_changed_toast_fmt,
                                device.deviceName,
                                options[selectedIndex],
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, err.message ?: "Failed to update role", Toast.LENGTH_LONG).show()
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
                    result.onSuccess {
                        Toast.makeText(activity, "Device removed", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, err.message ?: "Failed to remove device", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }
}
