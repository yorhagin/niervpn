package moe.matsuri.nb4a.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.transition.TransitionManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.fmt.toUniversalLink
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.utils.Theme
import moe.matsuri.nb4a.proxy.host.HostNodeConfig
import moe.matsuri.nb4a.proxy.host.UpnpPortMapper
import kotlin.math.roundToInt

/**
 * Unified modern Share sheet with segmented format tabs, live themed QR preview,
 * Copy, and Save File actions.
 */
object ProfileShareSheet {

    private data class ShareTab(
        val label: String,
        var copyPayload: String,
        var qrPayload: String? = null,
        val isJsonFallback: Boolean = false
    )

    fun show(
        context: Context,
        proxyEntity: ProxyEntity,
        onExportFile: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val primaryColor = context.getColorAttr(R.attr.colorPrimary)
        val surfaceColor = context.getColorAttr(R.attr.colorSurface)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val isNight = Theme.usingNightMode()

        val displayName = proxyEntity.displayName()
        val displayType = proxyEntity.displayType()
        val tabs = buildShareTabs(context, proxyEntity, displayName)
        if (tabs.isEmpty()) {
            Toast.makeText(context, R.string.action_export_err, Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }

        root.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply {
                bottomMargin = (14 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * dp
                setColor(ColorUtils.setAlphaComponent(textPrimary, 60))
            }
        })

        root.addView(TextView(context).apply {
            text = displayName
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            gravity = Gravity.CENTER
        })

        root.addView(TextView(context).apply {
            text = displayType
            textSize = 12f
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (2 * dp).toInt()
                bottomMargin = (14 * dp).toInt()
            }
        })

        val tabPillContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val p = (4 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * dp
                setColor(ColorUtils.setAlphaComponent(textPrimary, 18))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (16 * dp).toInt()
            }
            isVisible = tabs.size > 1
        }
        root.addView(tabPillContainer)

        val qrSizePx = (224 * dp).roundToInt().coerceAtLeast(224)
        val qrImageView = ImageView(context).apply {
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
            layoutParams = ViewGroup.LayoutParams(qrSizePx, qrSizePx)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val qrCard = MaterialCardView(context).apply {
            radius = 20f * dp
            cardElevation = 2f * dp
            setCardBackgroundColor(ThemedQrGenerator.qrBackgroundColor(context))
            strokeWidth = (1 * dp).toInt().coerceAtLeast(1)
            strokeColor = ThemedQrGenerator.qrStrokeColor(context)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (18 * dp).toInt()
            }
            addView(qrImageView)
        }
        root.addView(qrCard)

        val jsonHintView = TextView(context).apply {
            text = context.getString(R.string.menu_configuration)
            textSize = 14f
            setTextColor(textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, (28 * dp).toInt(), 0, (34 * dp).toInt())
            isVisible = false
        }
        root.addView(jsonHintView)

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val btnCopy = MaterialButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, (48 * dp).toInt(), 1f)
            setText(R.string.share_copy)
            isAllCaps = false
            setIconResource(R.drawable.ic_baseline_content_copy_24)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            backgroundTintList = ColorStateList.valueOf(primaryColor)
        }
        actionRow.addView(btnCopy)

        if (proxyEntity.nekoBean == null) {
            val btnSave = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, (48 * dp).toInt(), 1f).apply {
                    marginStart = (10 * dp).toInt()
                }
                setText(R.string.share_export_file)
                isAllCaps = false
                setIconResource(R.drawable.baseline_save_24)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                setTextColor(textPrimary)
                iconTint = ColorStateList.valueOf(primaryColor)
                strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(textPrimary, 45))
                backgroundTintList = ColorStateList.valueOf(surfaceColor)
                setOnClickListener {
                    dialog.dismiss()
                    onExportFile()
                }
            }
            actionRow.addView(btnSave)
        }
        root.addView(actionRow)

        var selectedTabIndex = 0
        val tabViews = mutableListOf<TextView>()

        val activeBgColor = ColorUtils.setAlphaComponent(primaryColor, if (isNight) 54 else 38)
        val activeTextColor = if (isNight) {
            ColorUtils.blendARGB(primaryColor, Color.WHITE, 0.45f)
        } else {
            primaryColor
        }

        fun applySelectedTab(animate: Boolean) {
            if (animate) TransitionManager.beginDelayedTransition(tabPillContainer)
            val tab = tabs[selectedTabIndex]
            for (i in tabs.indices) {
                val tv = tabViews[i]
                val selected = i == selectedTabIndex
                if (selected) {
                    tv.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 18f * dp
                        setColor(activeBgColor)
                    }
                    tv.setTextColor(activeTextColor)
                    tv.setTypeface(null, Typeface.BOLD)
                } else {
                    tv.background = null
                    tv.setTextColor(textSecondary)
                    tv.setTypeface(null, Typeface.NORMAL)
                }
            }

            val qrContent = tab.qrPayload
            if (!tab.isJsonFallback && !qrContent.isNullOrBlank()) {
                val bmp = ThemedQrGenerator.generate(context, qrContent, qrSizePx)
                if (bmp != null) {
                    qrImageView.setImageBitmap(bmp)
                    qrCard.isVisible = true
                    jsonHintView.isVisible = false
                } else {
                    qrCard.isVisible = false
                    jsonHintView.isVisible = true
                }
            } else {
                qrCard.isVisible = false
                jsonHintView.isVisible = true
            }
        }

        for (i in tabs.indices) {
            val tv = TextView(context).apply {
                text = tabs[i].label
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener {
                    if (selectedTabIndex != i) {
                        selectedTabIndex = i
                        applySelectedTab(animate = true)
                    }
                }
            }
            tabViews.add(tv)
            tabPillContainer.addView(tv)
        }

        btnCopy.setOnClickListener {
            val payload = tabs[selectedTabIndex].copyPayload
            val ok = SagerNet.trySetPrimaryClip(payload)
            Toast.makeText(
                context,
                if (ok) R.string.action_export_msg else R.string.action_export_err,
                Toast.LENGTH_SHORT
            ).show()
        }

        applySelectedTab(animate = false)

        // For direct UPnP Host nodes, upgrade LAN IP to live public IP once fetched
        if (proxyEntity.isHostNode()) {
            val spec = proxyEntity.configBean?.let { HostNodeConfig.parseSpec(it) }
            if (spec != null && spec.protocol != HostNodeConfig.PROTO_TAILSCALE) {
                runOnIoDispatcher {
                    val pubIp = UpnpPortMapper.fetchPublicIp() ?: return@runOnIoDispatcher
                    val updatedCopy = HostNodeConfig.buildClientSharePayload(spec, pubIp, displayName)
                    val updatedQr = HostNodeConfig.buildClientQrPayload(spec, pubIp, displayName)
                    onMainDispatcher {
                        if (dialog.isShowing) {
                            tabs[0].copyPayload = updatedCopy
                            tabs[0].qrPayload = updatedQr
                            if (selectedTabIndex == 0) {
                                applySelectedTab(animate = false)
                            }
                        }
                    }
                }
            }
        }

        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }

    private fun buildShareTabs(
        context: Context,
        proxyEntity: ProxyEntity,
        displayName: String
    ): List<ShareTab> {
        val tabs = mutableListOf<ShareTab>()

        if (proxyEntity.isHostNode()) {
            val spec = proxyEntity.configBean?.let { HostNodeConfig.parseSpec(it) }
            if (spec != null) {
                val fallbackIp = HostNodeConfig.getDeviceLanIp()
                tabs.add(
                    ShareTab(
                        label = context.getString(R.string.host_client_config_title),
                        copyPayload = HostNodeConfig.buildClientSharePayload(spec, fallbackIp, displayName),
                        qrPayload = HostNodeConfig.buildClientQrPayload(spec, fallbackIp, displayName)
                    )
                )
            }
        } else if (proxyEntity.isTailscalePeer()) {
            val tsUri = HostNodeConfig.buildTailscalePeerQrUri(proxyEntity.configBean, displayName)
            if (!tsUri.isNullOrBlank()) {
                tabs.add(
                    ShareTab(
                        label = "Tailscale",
                        copyPayload = tsUri,
                        qrPayload = tsUri
                    )
                )
            } else if (proxyEntity.haveLink()) {
                runCatching { proxyEntity.requireBean().toUniversalLink() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        tabs.add(ShareTab(label = context.getString(R.string.share_format_neko), copyPayload = it, qrPayload = it))
                    }
            }
        } else {
            if (proxyEntity.haveLink() && proxyEntity.haveStandardLink()) {
                runCatching { proxyEntity.toStdLink() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        tabs.add(
                            ShareTab(
                                label = context.getString(R.string.share_format_link),
                                copyPayload = it,
                                qrPayload = it
                            )
                        )
                    }
            }
            if (proxyEntity.haveLink()) {
                runCatching { proxyEntity.requireBean().toUniversalLink() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        tabs.add(
                            ShareTab(
                                label = context.getString(R.string.share_format_neko),
                                copyPayload = it,
                                qrPayload = it
                            )
                        )
                    }
            }
        }

        if (proxyEntity.nekoBean == null) {
            runCatching { proxyEntity.exportConfig().first }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { json ->
                    tabs.add(
                        ShareTab(
                            label = context.getString(R.string.share_format_json),
                            copyPayload = json,
                            qrPayload = null,
                            isJsonFallback = true
                        )
                    )
                }
        }

        return tabs
    }
}
