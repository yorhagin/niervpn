package moe.matsuri.nb4a.proxy.host

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.LayoutInflater
import android.widget.Toast
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.LayoutClientConfigSheetBinding
import java.nio.charset.StandardCharsets
import kotlin.math.roundToInt

/**
 * Ascending semi-page bottom sheet showing a Host node's client QR code, config payload, and copy button.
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
        binding.configText.text = payload

        val qrBitmap = renderQrBitmap(context, qrPayload)
        if (qrBitmap != null) {
            binding.qrCard.isVisible = true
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

    private fun renderQrBitmap(context: Context, payload: String): Bitmap? {
        if (payload.isBlank()) return null
        return runCatching {
            val sizePx = (220 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(220)
            val hints = mutableMapOf<EncodeHintType, Any>()
            val encoder = StandardCharsets.ISO_8859_1.newEncoder()
            if (!encoder.canEncode(payload)) {
                hints[EncodeHintType.CHARACTER_SET] = StandardCharsets.UTF_8.name()
            }
            val matrix = MultiFormatWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.RGB_565)
        }.getOrNull()
    }
}
