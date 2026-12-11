package moe.matsuri.nb4a.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import java.nio.charset.StandardCharsets

/**
 * Generates modern app-themed QR codes with rounded dots and themed finder patterns.
 */
object ThemedQrGenerator {

    fun qrBackgroundColor(context: Context): Int {
        val primaryColor = context.getColorAttr(R.attr.colorPrimary)
        return ColorUtils.blendARGB(Color.WHITE, primaryColor, 0.08f)
    }

    fun qrStrokeColor(context: Context): Int {
        val primaryColor = context.getColorAttr(R.attr.colorPrimary)
        return ColorUtils.setAlphaComponent(primaryColor, 76)
    }

    private fun themedForegroundColor(primaryColor: Int): Int {
        var fg = ColorUtils.blendARGB(primaryColor, Color.BLACK, 0.42f)
        var step = 0.52f
        while (ColorUtils.calculateLuminance(fg) > 0.14 && step <= 0.96f) {
            fg = ColorUtils.blendARGB(primaryColor, Color.BLACK, step)
            step += 0.12f
        }
        return fg
    }

    private fun themedFinderAccent(primaryColor: Int): Int {
        var accent = ColorUtils.blendARGB(primaryColor, Color.BLACK, 0.14f)
        var step = 0.24f
        while (ColorUtils.calculateLuminance(accent) > 0.22 && step <= 0.88f) {
            accent = ColorUtils.blendARGB(primaryColor, Color.BLACK, step)
            step += 0.12f
        }
        return accent
    }

    fun generate(context: Context, payload: String, sizePx: Int): Bitmap? {
        if (payload.isBlank() || sizePx <= 0) return null
        return runCatching {
            val hints = mutableMapOf<EncodeHintType, Any>()
            val encoder = StandardCharsets.ISO_8859_1.newEncoder()
            if (!encoder.canEncode(payload)) {
                hints[EncodeHintType.CHARACTER_SET] = StandardCharsets.UTF_8.name()
            }
            val qrCode = Encoder.encode(payload, ErrorCorrectionLevel.M, hints)
            val matrix = qrCode.matrix ?: return null
            val matrixSize = matrix.width
            val quietZone = 2
            val totalModules = matrixSize + quietZone * 2
            val moduleSize = sizePx.toFloat() / totalModules.toFloat()

            val primaryColor = context.getColorAttr(R.attr.colorPrimary)
            val bgColor = qrBackgroundColor(context)
            val fgColor = themedForegroundColor(primaryColor)
            val finderCoreColor = themedFinderAccent(primaryColor)

            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(bgColor)

            val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = fgColor
            }
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = bgColor
            }
            val finderCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = finderCoreColor
            }

            fun isFinderZone(x: Int, y: Int): Boolean {
                val topLeft = x < 7 && y < 7
                val topRight = x >= matrixSize - 7 && y < 7
                val bottomLeft = x < 7 && y >= matrixSize - 7
                return topLeft || topRight || bottomLeft
            }

            fun drawFinder(startCol: Int, startRow: Int) {
                val left = (quietZone + startCol) * moduleSize
                val top = (quietZone + startRow) * moduleSize
                val outerSpan = 7f * moduleSize
                val outerRect = RectF(left, top, left + outerSpan, top + outerSpan)
                canvas.drawRoundRect(outerRect, 1.8f * moduleSize, 1.8f * moduleSize, fgPaint)

                val innerRect = RectF(
                    left + moduleSize,
                    top + moduleSize,
                    left + 6f * moduleSize,
                    top + 6f * moduleSize
                )
                canvas.drawRoundRect(innerRect, 1.15f * moduleSize, 1.15f * moduleSize, bgPaint)

                val coreRect = RectF(
                    left + 2f * moduleSize,
                    top + 2f * moduleSize,
                    left + 5f * moduleSize,
                    top + 5f * moduleSize
                )
                canvas.drawRoundRect(coreRect, 0.85f * moduleSize, 0.85f * moduleSize, finderCorePaint)
            }

            drawFinder(0, 0)
            drawFinder(matrixSize - 7, 0)
            drawFinder(0, matrixSize - 7)

            val inset = moduleSize * 0.06f
            val dotRadius = moduleSize * 0.42f
            val dotRect = RectF()

            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (isFinderZone(x, y)) continue
                    if (matrix.get(x, y).toInt() != 1) continue
                    val left = (quietZone + x) * moduleSize + inset
                    val top = (quietZone + y) * moduleSize + inset
                    dotRect.set(
                        left,
                        top,
                        left + moduleSize - inset * 2f,
                        top + moduleSize - inset * 2f
                    )
                    canvas.drawRoundRect(dotRect, dotRadius, dotRadius, fgPaint)
                }
            }

            bitmap
        }.getOrNull()
    }
}
