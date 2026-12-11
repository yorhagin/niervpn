package moe.matsuri.nb4a.proxy.host

import android.content.Context
import android.view.LayoutInflater
import android.widget.Toast
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.LayoutClientConfigSheetBinding
import moe.matsuri.nb4a.ui.ThemedQrGenerator
import kotlin.math.roundToInt

/**
 * Ascending semi-page bottom sheet showing a Host node's app-themed QR code and copy button.
 */
object HostClientConfigSheet {

    fun show(
        context: Context,
        title: String,
        subtitle: String,
        payload: String,
        qrPayload: String = payload
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = LayoutClientConfigSheetBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        binding.sheetTitle.text = title
        binding.sheetSubtitle.text = subtitle
        binding.sheetSubtitle.isVisible = subtitle.isNotBlank()

        val sizePx = (240 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(240)
        val qrBitmap = ThemedQrGenerator.generate(context, qrPayload, sizePx)
        if (qrBitmap != null) {
            binding.qrCard.isVisible = true
            binding.qrCard.setCardBackgroundColor(ThemedQrGenerator.qrBackgroundColor(context))
            binding.qrCard.strokeColor = ThemedQrGenerator.qrStrokeColor(context)
            binding.qrImage.setImageBitmap(qrBitmap)
        } else {
            binding.qrCard.isVisible = false
        }

        binding.btnCopyConfig.setOnClickListener {
            val ok = SagerNet.trySetPrimaryClip(payload)
            Toast.makeText(
                context,
                if (ok) R.string.action_export_msg else R.string.action_export_err,
                Toast.LENGTH_SHORT
            ).show()
        }

        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }
}
