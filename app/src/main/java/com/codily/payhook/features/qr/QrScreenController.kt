package com.codily.payhook.features.qr

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.codily.payhook.R
import com.codily.payhook.core.sharing.QrShareManager
import com.codily.payhook.databinding.DialogQrPreviewBinding
import com.codily.payhook.databinding.TabCollectBinding
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.UpiUriBuilder

class QrScreenController(
    private val activity: AppCompatActivity,
    private val binding: TabCollectBinding,
    private val onShareLaunched: () -> Unit = {},
    private val onSaveMerchantProfile: (
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        onResult: (Result<Unit>) -> Unit,
    ) -> Unit,
) {

    private var lastRenderedState: QrUiState = QrUiState()
    private var editorExpanded = false

    fun bind() {
        val profileCard = binding.cardMerchantProfile
        val previewCard = binding.cardQrPreview

        profileCard.btnEditMerchantProfile.setOnClickListener {
            toggleEditor(!editorExpanded)
        }
        profileCard.btnSetupMerchantNow.setOnClickListener {
            toggleEditor(true)
        }
        profileCard.btnCancelMerchantEdit.setOnClickListener {
            toggleEditor(false)
        }
        profileCard.btnSaveMerchantProfile.setOnClickListener {
            val payee = profileCard.etMerchantPayeeName.text?.toString().orEmpty()
            val vpa = profileCard.etMerchantUpiId.text?.toString().orEmpty()
            val defNote = profileCard.etMerchantDefaultNote.text?.toString()
            val errors = UpiUriBuilder.validateMerchantProfile(vpa, payee, defNote)
            profileCard.tilMerchantPayeeName.error = errors.payeeNameError
            profileCard.tilMerchantUpiId.error = errors.upiIdError
            profileCard.tilMerchantDefaultNote.error = errors.noteError
            if (errors.hasErrors) return@setOnClickListener

            profileCard.btnSaveMerchantProfile.isEnabled = false
            onSaveMerchantProfile(vpa, payee, defNote) { result ->
                profileCard.btnSaveMerchantProfile.isEnabled = true
                result.onSuccess {
                    toggleEditor(false)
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

        val copyVpaAction = View.OnClickListener {
            val vpa = lastRenderedState.upiId.trim()
            if (vpa.isEmpty()) return@OnClickListener
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("UPI ID", vpa))
            Toast.makeText(activity, R.string.collect_upi_copied, Toast.LENGTH_SHORT).show()
        }
        previewCard.btnCopyUpiIdPreview.setOnClickListener(copyVpaAction)

        previewCard.ivUpiQrCode.setOnClickListener {
            val state = lastRenderedState
            val bitmap = state.qrBitmap ?: return@setOnClickListener
            val dialogBinding = DialogQrPreviewBinding.inflate(activity.layoutInflater)
            dialogBinding.tvQrDialogMerchantName.text = state.payeeName
            dialogBinding.ivQrDialogImage.setImageBitmap(bitmap)
            dialogBinding.tvQrDialogUpiId.text = activity.getString(
                R.string.qr_dialog_upi_id_fmt,
                state.upiId,
            )
            Dialog(activity).apply {
                setContentView(dialogBinding.root)
                window?.setBackgroundDrawableResource(android.R.color.transparent)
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

    private fun toggleEditor(expand: Boolean) {
        editorExpanded = expand && !lastRenderedState.isReadOnlySharedQr
        val profileCard = binding.cardMerchantProfile
        profileCard.layoutMerchantEditor.visibility = if (editorExpanded) View.VISIBLE else View.GONE
        if (editorExpanded) {
            profileCard.etMerchantPayeeName.setText(lastRenderedState.payeeName)
            profileCard.etMerchantUpiId.setText(lastRenderedState.upiId)
            profileCard.etMerchantDefaultNote.setText(lastRenderedState.defaultNote)
            profileCard.tilMerchantPayeeName.error = null
            profileCard.tilMerchantUpiId.error = null
            profileCard.tilMerchantDefaultNote.error = null
        }
    }

    fun openMerchantEditor() {
        if (lastRenderedState.isReadOnlySharedQr) return
        toggleEditor(true)
        binding.scrollCollect.smoothScrollTo(0, 0)
        binding.cardMerchantProfile.etMerchantPayeeName.requestFocus()
    }

    fun render(state: QrUiState) {
        lastRenderedState = state
        val profileCard = binding.cardMerchantProfile
        val previewCard = binding.cardQrPreview

        if (state.isReadOnlySharedQr) {
            profileCard.btnEditMerchantProfile.visibility = View.GONE
            profileCard.layoutMerchantEditor.visibility = View.GONE
            profileCard.layoutMerchantEmptyCta.visibility = View.GONE

            if (state.isMerchantConfigured) {
                profileCard.layoutMerchantSummary.visibility = View.VISIBLE
                profileCard.tvCollectPayeeName.text = state.payeeName
                profileCard.tvCollectUpiId.text = state.upiId
                profileCard.tvCollectSourceTag.visibility = View.VISIBLE
                profileCard.tvCollectSourceTag.setText(R.string.collect_mode_shared_badge)
            } else {
                profileCard.layoutMerchantSummary.visibility = View.GONE
                profileCard.tvCollectSourceTag.visibility = View.GONE
            }
        } else {
            profileCard.btnEditMerchantProfile.visibility = View.VISIBLE

            if (state.isMerchantConfigured) {
                profileCard.layoutMerchantSummary.visibility = View.VISIBLE
                profileCard.layoutMerchantEmptyCta.visibility = View.GONE
                profileCard.tvCollectPayeeName.text = state.payeeName
                profileCard.tvCollectUpiId.text = state.upiId
                if (state.sourceType == QrSourceType.UPLOADED) {
                    profileCard.tvCollectSourceTag.visibility = View.VISIBLE
                    profileCard.tvCollectSourceTag.setText(R.string.collect_qr_uploaded_tag)
                } else {
                    profileCard.tvCollectSourceTag.visibility = View.GONE
                }
            } else {
                profileCard.layoutMerchantSummary.visibility = View.GONE
                profileCard.layoutMerchantEmptyCta.visibility = View.VISIBLE
                profileCard.tvCollectSourceTag.visibility = View.GONE
            }
        }

        val fixedAmount = state.formattedAmount
        when {
            !state.isMerchantConfigured && !state.isReadOnlySharedQr -> {
                previewCard.tvQrModeBadge.visibility = View.VISIBLE
                previewCard.tvQrModeBadge.setText(R.string.collect_mode_setup_needed)
            }
            !fixedAmount.isNullOrBlank() -> {
                previewCard.tvQrModeBadge.visibility = View.VISIBLE
                previewCard.tvQrModeBadge.text = activity.getString(
                    R.string.collect_mode_fixed_badge_fmt,
                    fixedAmount,
                )
            }
            state.isReadOnlySharedQr && state.isMerchantConfigured -> {
                previewCard.tvQrModeBadge.visibility = View.VISIBLE
                previewCard.tvQrModeBadge.setText(R.string.collect_mode_shared_badge)
            }
            else -> {
                previewCard.tvQrModeBadge.visibility = View.GONE
            }
        }

        previewCard.tvQrPayeePreview.text = when {
            state.isMerchantConfigured -> "${state.payeeName} · ${state.upiId}"
            state.isReadOnlySharedQr -> activity.getString(R.string.collect_qr_waiting_owner)
            else -> activity.getString(R.string.collect_qr_configure_prompt)
        }

        previewCard.progressQrGenerating.visibility = if (state.isGenerating) View.VISIBLE else View.GONE
        val bmp = state.qrBitmap
        if (bmp != null && state.isMerchantConfigured && state.upiUri != null) {
            previewCard.ivUpiQrCode.setImageBitmap(bmp)
            previewCard.ivUpiQrCode.visibility = View.VISIBLE
            previewCard.layoutQrEmptyState.visibility = View.GONE
            previewCard.btnShareQr.isEnabled = true
            previewCard.btnCopyUpiIdPreview.isEnabled = true
        } else {
            previewCard.ivUpiQrCode.setImageDrawable(null)
            previewCard.ivUpiQrCode.visibility = View.INVISIBLE
            previewCard.layoutQrEmptyState.visibility = View.VISIBLE
            previewCard.tvQrEmptyMessage.text = when {
                state.isReadOnlySharedQr -> activity.getString(R.string.collect_qr_waiting_owner)
                !state.isMerchantConfigured -> activity.getString(R.string.collect_qr_empty_hint)
                else -> activity.getString(R.string.collect_qr_empty_hint)
            }
            previewCard.btnShareQr.isEnabled = false
            previewCard.btnCopyUpiIdPreview.isEnabled = state.upiId.isNotBlank()
        }
    }
}
