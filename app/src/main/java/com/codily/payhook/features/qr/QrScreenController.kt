package com.codily.payhook.features.qr

import android.app.Dialog
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.codily.payhook.R
import com.codily.payhook.core.sharing.QrShareManager
import com.codily.payhook.databinding.DialogMerchantProfileBinding
import com.codily.payhook.databinding.DialogQrPreviewBinding
import com.codily.payhook.databinding.DialogSetAmountBinding
import com.codily.payhook.databinding.TabCollectBinding
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class QrScreenController(
    private val activity: AppCompatActivity,
    private val binding: TabCollectBinding,
    private val onShareLaunched: () -> Unit = {},
    private val onScanMerchantQr: () -> Unit = {},
    private val onUploadMerchantQr: () -> Unit = {},
    private val onAmountChanged: (String) -> Unit = {},
    private val onResetAmount: () -> Unit = {},
    private val onSaveMerchantProfile: (
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        onResult: (Result<Unit>) -> Unit,
    ) -> Unit,
) {

    private var lastRenderedState: QrUiState = QrUiState()
    private var activeProfileDialog: AlertDialog? = null

    fun bind() {
        val previewCard = binding.cardQrPreview

        binding.btnEditMerchantProfile.setOnClickListener {
            showMerchantProfileDialog()
        }
        binding.btnSetupMerchantNow.setOnClickListener {
            showMerchantProfileDialog()
        }
        binding.btnSetupScanQr.setOnClickListener {
            onScanMerchantQr()
        }
        binding.btnSetupUploadQr.setOnClickListener {
            onUploadMerchantQr()
        }

        previewCard.btnSetAmount.setOnClickListener {
            showSetAmountDialog()
        }

        previewCard.ivUpiQrCode.setOnClickListener {
            val current = lastRenderedState
            val bitmap = current.qrBitmap ?: return@setOnClickListener
            val dialogBinding = DialogQrPreviewBinding.inflate(activity.layoutInflater)
            dialogBinding.tvQrDialogMerchantName.text = current.payeeName
            dialogBinding.ivQrDialogImage.setImageBitmap(bitmap)
            dialogBinding.tvQrDialogUpiId.text = current.upiId
            Dialog(activity).apply {
                setContentView(dialogBinding.root)
                window?.setBackgroundDrawableResource(R.color.qr_dialog_background)
                window?.setDimAmount(0f)
                show()
                window?.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                )
            }
        }

        previewCard.btnShareQr.setOnClickListener {
            val state = lastRenderedState
            val bmp = state.qrBitmap ?: return@setOnClickListener
            onShareLaunched()
            val intent = QrShareManager.buildShareIntent(
                context = activity,
                qrBitmap = bmp,
                payeeName = state.payeeName,
                upiId = state.upiId,
                formattedAmount = state.formattedAmount,
                note = state.noteInput.takeIf { it.isNotBlank() },
            )
            activity.startActivity(intent)
        }
    }

    fun dismissMerchantProfileDialogIfShowing() {
        activeProfileDialog?.dismiss()
        activeProfileDialog = null
    }

    private fun showMerchantProfileDialog() {
        if (lastRenderedState.isReadOnlySharedQr) return
        val dialogBinding = DialogMerchantProfileBinding.inflate(activity.layoutInflater)
        dialogBinding.etMerchantPayeeName.setText(lastRenderedState.payeeName)
        dialogBinding.etMerchantUpiId.setText(lastRenderedState.upiId)
        dialogBinding.etMerchantDefaultNote.setText(lastRenderedState.defaultNote)

        dialogBinding.etMerchantPayeeName.doAfterTextChanged { dialogBinding.tilMerchantPayeeName.error = null }
        dialogBinding.etMerchantUpiId.doAfterTextChanged { dialogBinding.tilMerchantUpiId.error = null }
        dialogBinding.etMerchantDefaultNote.doAfterTextChanged { dialogBinding.tilMerchantDefaultNote.error = null }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.collect_edit_profile_dialog_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_save, null)
            .create()

        dialogBinding.btnDialogScanQr.setOnClickListener {
            onScanMerchantQr()
        }
        dialogBinding.btnDialogUploadQr.setOnClickListener {
            onUploadMerchantQr()
        }

        dialog.setOnShowListener {
            val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveButton.setOnClickListener {
                val payee = dialogBinding.etMerchantPayeeName.text?.toString().orEmpty()
                val vpa = dialogBinding.etMerchantUpiId.text?.toString().orEmpty()
                val defNote = dialogBinding.etMerchantDefaultNote.text?.toString()
                val errors = UpiUriBuilder.validateMerchantProfile(vpa, payee, defNote)
                dialogBinding.tilMerchantPayeeName.error = errors.payeeNameError
                dialogBinding.tilMerchantUpiId.error = errors.upiIdError
                dialogBinding.tilMerchantDefaultNote.error = errors.noteError
                if (errors.hasErrors) return@setOnClickListener

                saveButton.isEnabled = false
                onSaveMerchantProfile(vpa, payee, defNote) { result ->
                    saveButton.isEnabled = true
                    result.onSuccess {
                        dialog.dismiss()
                        Toast.makeText(activity, R.string.collect_profile_saved, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            activity,
                            err.message ?: "Unable to save merchant profile",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            if (activeProfileDialog === dialog) {
                activeProfileDialog = null
            }
        }
        activeProfileDialog = dialog
        dialog.show()
    }

    private fun showSetAmountDialog() {
        val state = lastRenderedState
        if (!state.isMerchantConfigured) return

        val dialogBinding = DialogSetAmountBinding.inflate(activity.layoutInflater)
        val initialText = state.formattedAmount ?: state.amountInput
        dialogBinding.etSetAmount.setText(initialText)
        dialogBinding.etSetAmount.setSelection(dialogBinding.etSetAmount.text?.length ?: 0)
        dialogBinding.etSetAmount.doAfterTextChanged {
            dialogBinding.tilSetAmount.error = null
        }

        val selectPreset = { amount: String ->
            dialogBinding.etSetAmount.setText(amount)
            dialogBinding.etSetAmount.setSelection(amount.length)
            dialogBinding.tilSetAmount.error = null
        }
        dialogBinding.chipAmt100.setOnClickListener { selectPreset("100") }
        dialogBinding.chipAmt200.setOnClickListener { selectPreset("200") }
        dialogBinding.chipAmt500.setOnClickListener { selectPreset("500") }
        dialogBinding.chipAmt1000.setOnClickListener { selectPreset("1000") }

        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.collect_set_amount_dialog_title)
            .setView(dialogBinding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.collect_set_amount_apply, null)

        if (!state.formattedAmount.isNullOrBlank()) {
            builder.setNeutralButton(R.string.collect_set_amount_clear) { _, _ ->
                onResetAmount()
            }
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            val applyButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            applyButton.setOnClickListener {
                val raw = dialogBinding.etSetAmount.text?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    onResetAmount()
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val check = UpiUriBuilder.validateAndBuild(
                    rawUpiId = state.upiId,
                    rawPayeeName = state.payeeName,
                    rawAmount = raw,
                    rawNote = state.noteInput,
                    baseUpiUri = state.baseUpiUri,
                )
                if (check.errors.amountError != null) {
                    dialogBinding.tilSetAmount.error = check.errors.amountError
                    return@setOnClickListener
                }
                onAmountChanged(raw)
                dialog.dismiss()
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        dialogBinding.etSetAmount.requestFocus()
    }

    fun render(state: QrUiState) {
        lastRenderedState = state
        val previewCard = binding.cardQrPreview

        if (state.isReadOnlySharedQr) {
            binding.btnEditMerchantProfile.visibility = View.GONE
            binding.cardMerchantSetup.visibility = View.GONE
        } else if (state.isMerchantConfigured) {
            binding.btnEditMerchantProfile.visibility = View.VISIBLE
            binding.cardMerchantSetup.visibility = View.GONE
        } else {
            binding.btnEditMerchantProfile.visibility = View.GONE
            binding.cardMerchantSetup.visibility = View.VISIBLE
        }

        previewCard.tvQrPayeeName.text = when {
            state.isMerchantConfigured -> state.payeeName
            state.isReadOnlySharedQr -> activity.getString(R.string.collect_qr_not_ready_title)
            else -> activity.getString(R.string.collect_qr_configure_prompt)
        }

        val fixedAmount = state.formattedAmount
        if (!fixedAmount.isNullOrBlank() && state.isMerchantConfigured) {
            previewCard.tvQrModeBadge.visibility = View.VISIBLE
            previewCard.tvQrModeBadge.text = activity.getString(
                R.string.collect_mode_fixed_badge_fmt,
                fixedAmount,
            )
            previewCard.btnSetAmount.text = activity.getString(
                R.string.collect_amount_btn_fmt,
                fixedAmount,
            )
        } else {
            previewCard.tvQrModeBadge.visibility = View.GONE
            previewCard.btnSetAmount.setText(R.string.collect_set_amount_btn)
        }

        previewCard.progressQrGenerating.visibility = if (state.isGenerating) View.VISIBLE else View.GONE
        val bmp = state.qrBitmap
        if ((bmp != null) && state.isMerchantConfigured && (state.upiUri != null)) {
            previewCard.ivUpiQrCode.setImageBitmap(bmp)
            previewCard.ivUpiQrCode.visibility = View.VISIBLE
            previewCard.tvQrEmptyMessage.visibility = View.GONE
            previewCard.tvQrUpiIdInsideBox.visibility = View.VISIBLE
            previewCard.tvQrUpiIdInsideBox.text = state.upiId
            previewCard.btnSetAmount.isEnabled = true
            previewCard.btnShareQr.isEnabled = true
        } else {
            previewCard.ivUpiQrCode.setImageDrawable(null)
            previewCard.ivUpiQrCode.visibility = View.INVISIBLE
            previewCard.tvQrEmptyMessage.visibility = View.VISIBLE
            previewCard.tvQrUpiIdInsideBox.visibility = View.GONE
            previewCard.tvQrEmptyMessage.setText(
                if (state.isReadOnlySharedQr) {
                    R.string.collect_qr_not_ready_desc
                } else {
                    R.string.collect_qr_empty_hint
                },
            )
            previewCard.btnSetAmount.isEnabled = false
            previewCard.btnShareQr.isEnabled = false
        }
    }
}
