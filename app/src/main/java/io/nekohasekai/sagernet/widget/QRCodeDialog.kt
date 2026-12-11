package io.nekohasekai.sagernet.widget

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.os.bundleOf
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ui.MainActivity
import moe.matsuri.nb4a.ui.ThemedQrGenerator
import kotlin.math.roundToInt

class QRCodeDialog() : BottomSheetDialogFragment() {

    companion object {
        private const val KEY_URL = "io.nekohasekai.sagernet.QRCodeDialog.KEY_URL"
        private const val KEY_NAME = "io.nekohasekai.sagernet.QRCodeDialog.KEY_NAME"
    }

    constructor(url: String, displayName: String) : this() {
        arguments = bundleOf(
            Pair(KEY_URL, url), Pair(KEY_NAME, displayName)
        )
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View? = try {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val url = arguments?.getString(KEY_URL).orEmpty()
        val displayName = arguments?.getString(KEY_NAME).orEmpty()

        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
        val sizePx = (240 * dp).roundToInt().coerceAtLeast(240)
        val bitmap = ThemedQrGenerator.generate(ctx, url, sizePx)

        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())

            addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply {
                    bottomMargin = (14 * dp).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 2f * dp
                    setColor(ColorUtils.setAlphaComponent(textPrimary, 60))
                }
            })

            addView(TextView(ctx).apply {
                text = displayName
                textSize = 18f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(textPrimary)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (16 * dp).toInt()
                }
            })

            if (bitmap != null) {
                val qrCard = MaterialCardView(ctx).apply {
                    radius = 20f * dp
                    cardElevation = 2f * dp
                    setCardBackgroundColor(ThemedQrGenerator.qrBackgroundColor(ctx))
                    strokeWidth = (1 * dp).toInt().coerceAtLeast(1)
                    strokeColor = ThemedQrGenerator.qrStrokeColor(ctx)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = (18 * dp).toInt()
                    }
                    addView(ImageView(ctx).apply {
                        val p = (12 * dp).toInt()
                        setPadding(p, p, p, p)
                        layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(bitmap)
                    })
                }
                addView(qrCard)
            }

            addView(MaterialButton(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (48 * dp).toInt()
                )
                setText(R.string.share_copy)
                isAllCaps = false
                setIconResource(R.drawable.ic_baseline_content_copy_24)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconTint = ColorStateList.valueOf(ctx.getColorAttr(android.R.attr.textColorPrimaryInverse))
                backgroundTintList = ColorStateList.valueOf(primaryColor)
                setOnClickListener {
                    val ok = SagerNet.trySetPrimaryClip(url)
                    Toast.makeText(
                        ctx,
                        if (ok) R.string.action_export_msg else R.string.action_export_err,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })
        }
    } catch (e: Exception) {
        Logs.w(e)
        (activity as? MainActivity)?.snackbar(e.readableMessage)?.show()
        dismiss()
        null
    }
}
