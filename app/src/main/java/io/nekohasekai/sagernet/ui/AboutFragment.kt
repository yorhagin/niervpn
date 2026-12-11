package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.LayoutAboutBinding
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.plugin.PluginManager.loadString
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.widget.ListListener
import moe.matsuri.nb4a.plugin.Plugins

class AboutFragment : ToolbarFragment(R.layout.layout_about) {

    override val showBackButton: Boolean = true

    private var _binding: LayoutAboutBinding? = null
    private val binding get() = _binding!!

    private val requestIgnoreBatteryOptimizations = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            updateBatteryRow()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = LayoutAboutBinding.bind(view)

        ViewCompat.setOnApplyWindowInsetsListener(binding.aboutScroll, ListListener)
        toolbar.setTitle(R.string.menu_about)

        val version = SagerNet.appVersionNameForDisplay
        binding.aboutVersionBadge.text = version
        binding.aboutVersionText.text = version

        binding.rowVersion.setOnClickListener {
            val ok = SagerNet.trySetPrimaryClip(version)
            Toast.makeText(
                requireContext(),
                if (ok) R.string.action_export_msg else R.string.action_export_err,
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.rowDeveloper.setOnClickListener {
            requireContext().launchCustomTab("https://github.com/yorhagin")
        }

        binding.rowInstagram.setOnClickListener {
            requireContext().launchCustomTab("https://www.instagram.com/n14gin/")
        }

        binding.rowGithub.setOnClickListener {
            requireContext().launchCustomTab("https://github.com/yorhagin")
        }

        updateBatteryRow()
        populatePlugins()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            updateBatteryRow()
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun updateBatteryRow() {
        val b = _binding ?: return
        val needsPrompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm != null && !pm.isIgnoringBatteryOptimizations(app.packageName)
        } else {
            false
        }
        b.rowBatteryContainer.isVisible = needsPrompt
        if (needsPrompt) {
            b.rowBattery.setOnClickListener {
                requestIgnoreBatteryOptimizations.launch(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        "package:${app.packageName}".toUri()
                    )
                )
            }
        }
    }

    private fun populatePlugins() {
        val b = _binding ?: return
        val ctx = context ?: return
        b.aboutPluginsContainer.removeAllViews()
        PackageCache.awaitLoadSync()
        val packages = PackageCache.installedPluginPackages
        if (packages.isEmpty()) {
            b.aboutPluginsContainer.isVisible = false
            return
        }

        val dp = resources.displayMetrics.density
        val padH = (20 * dp).toInt()
        val padV = (15 * dp).toInt()
        val iconSize = (24 * dp).toInt()
        val dividerStart = (64 * dp).toInt()
        val primaryColor = ctx.getColorAttr(R.attr.primaryOrTextPrimary)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)

        val selectableAttr = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, selectableAttr, true)
        val dividerAttr = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.listDivider, dividerAttr, true)

        var addedCount = 0
        for ((_, pkg) in packages) {
            try {
                val pluginId = pkg.providers?.get(0)?.loadString(Plugins.METADATA_KEY_ID)
                if (pluginId.isNullOrBlank()) continue

                val divider = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (1 * dp).toInt().coerceAtLeast(1)
                    ).apply { marginStart = dividerStart }
                    alpha = 0.3f
                    if (dividerAttr.resourceId != 0) {
                        setBackgroundResource(dividerAttr.resourceId)
                    } else {
                        setBackgroundColor(textSecondary)
                    }
                }
                b.aboutPluginsContainer.addView(divider)

                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    setBackgroundResource(selectableAttr.resourceId)
                    setPadding(padH, padV, padH, padV)
                    setOnClickListener {
                        startActivity(Intent().apply {
                            action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                            data = Uri.fromParts("package", pkg.packageName, null)
                        })
                    }
                }

                val icon = ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                    setImageResource(R.drawable.ic_baseline_nfc_24)
                    imageTintList = ColorStateList.valueOf(primaryColor)
                }

                val texts = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply { marginStart = padH }
                }

                val title = TextView(ctx).apply {
                    text = getString(R.string.version_x, pluginId) +
                        " (${Plugins.displayExeProvider(pkg.packageName)})"
                    textSize = 15f
                    setTextColor(textPrimary)
                }

                val subtitle = TextView(ctx).apply {
                    text = "v" + pkg.versionName
                    textSize = 12f
                    setTextColor(textSecondary)
                }

                texts.addView(title)
                texts.addView(subtitle)
                row.addView(icon)
                row.addView(texts)
                b.aboutPluginsContainer.addView(row)
                addedCount++
            } catch (e: Exception) {
                Logs.w(e)
            }
        }
        b.aboutPluginsContainer.isVisible = addedCount > 0
    }
}
