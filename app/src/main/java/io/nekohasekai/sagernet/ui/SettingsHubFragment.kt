package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutSettingsHubBinding
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.utils.Theme
import moe.matsuri.nb4a.ui.ModernSheetMenu

class SettingsHubFragment : ToolbarFragment(R.layout.layout_settings_hub) {

    private var _binding: LayoutSettingsHubBinding? = null
    private val binding get() = _binding!!

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = LayoutSettingsHubBinding.bind(view)

        toolbar.setTitle(R.string.settings)

        binding.itemTheme.setOnClickListener {
            showThemePickerDialog()
        }

        binding.itemMaterialYou.setOnClickListener {
            binding.switchMaterialYou.toggle()
        }

        binding.itemMaterialYouPalette.setOnClickListener {
            showMaterialYouPaletteSheet()
        }

        binding.itemNightMode.setOnClickListener {
            showNightModeSheet()
        }

        binding.itemBypassApps.setOnClickListener {
            startActivity(Intent(requireContext(), AppManagerActivity::class.java))
        }

        binding.itemAdvancedSettings.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(SettingsFragment())
        }
        binding.itemLogcat.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(LogcatFragment())
        }
        binding.itemAbout.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(AboutFragment())
        }

        syncAppearanceAndVpnUi()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            syncAppearanceAndVpnUi()
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun syncAppearanceAndVpnUi() {
        val b = _binding ?: return
        val ctx = context ?: return

        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
        b.themeColorDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(primaryColor)
        }
        b.itemTheme.isEnabled = !DataStore.materialYou
        b.itemTheme.alpha = if (DataStore.materialYou) 0.45f else 1f

        b.switchMaterialYou.setOnCheckedChangeListener(null)
        b.switchMaterialYou.isChecked = DataStore.materialYou
        b.switchMaterialYou.setOnCheckedChangeListener { _, checked ->
            DataStore.materialYou = checked
            if (DataStore.serviceState.started) {
                SagerNet.reloadService()
            }
            val theme = if (checked) {
                Theme.getDynamicTheme(DataStore.materialYouPalette)
            } else {
                Theme.getTheme(DataStore.appTheme)
            }
            app.setTheme(theme)
            requireActivity().apply {
                setTheme(theme)
                ActivityCompat.recreate(this)
            }
        }

        b.itemMaterialYouPalette.isEnabled = DataStore.materialYou
        b.itemMaterialYouPalette.alpha = if (DataStore.materialYou) 1f else 0.45f
        val paletteEntries = resources.getStringArray(R.array.material_you_palette_entry)
        b.materialYouPaletteSummary.text = paletteEntries.getOrElse(DataStore.materialYouPalette) {
            paletteEntries.firstOrNull().orEmpty()
        }

        val nightEntries = resources.getStringArray(R.array.night_mode)
        b.nightModeSummary.text = nightEntries.getOrElse(DataStore.nightTheme) {
            nightEntries.firstOrNull().orEmpty()
        }

        b.switchBypassApps.setOnCheckedChangeListener(null)
        b.switchBypassApps.isChecked = DataStore.proxyApps
        b.switchBypassApps.setOnCheckedChangeListener { _, checked ->
            DataStore.proxyApps = checked
            DataStore.dirty = true
            if (DataStore.serviceState.canStop) {
                (activity as? MainActivity)?.snackbar(getString(R.string.need_reload))
                    ?.setAction(R.string.apply) { SagerNet.reloadService() }
                    ?.show()
            }
            if (checked) {
                startActivity(Intent(requireContext(), AppManagerActivity::class.java))
            }
        }
    }

    private fun showThemePickerDialog() {
        val ctx = context ?: return
        lateinit var dialog: AlertDialog
        val density = ctx.resources.displayMetrics.density
        val sizePx = (56 * density).toInt()
        val colors = ctx.resources.getIntArray(R.array.material_colors)

        val grid = GridLayout(ctx).apply {
            columnCount = 4
            for ((idx, color) in colors.withIndex()) {
                val themeId = idx + 1
                val icon = ImageView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
                    val drawable = ResourcesCompat.getDrawable(
                        resources,
                        R.drawable.ic_baseline_fiber_manual_record_24,
                        null
                    )!!.mutate()
                    DrawableCompat.setTint(drawable, color)
                    setImageDrawable(drawable)
                    setOnClickListener {
                        dialog.dismiss()
                        DataStore.appTheme = themeId
                        if (DataStore.serviceState.started) {
                            SagerNet.reloadService()
                        }
                        val theme = Theme.getTheme(themeId)
                        app.setTheme(theme)
                        requireActivity().apply {
                            setTheme(theme)
                            ActivityCompat.recreate(this)
                        }
                    }
                }
                addView(icon)
            }
        }

        dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.theme)
            .setView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                addView(grid)
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showMaterialYouPaletteSheet() {
        val ctx = context ?: return
        val entries = resources.getStringArray(R.array.material_you_palette_entry)
        val sheet = ModernSheetMenu(ctx, getString(R.string.material_you_palette))
        entries.forEachIndexed { idx, label ->
            sheet.addAction(label = label, checked = DataStore.materialYouPalette == idx) {
                if (DataStore.materialYouPalette == idx) return@addAction
                DataStore.materialYouPalette = idx
                _binding?.materialYouPaletteSummary?.text = label
                if (DataStore.materialYou) {
                    if (DataStore.serviceState.started) {
                        SagerNet.reloadService()
                    }
                    val theme = Theme.getDynamicTheme(idx)
                    app.setTheme(theme)
                    requireActivity().apply {
                        setTheme(theme)
                        ActivityCompat.recreate(this)
                    }
                }
            }
        }
        sheet.show()
    }

    private fun showNightModeSheet() {
        val ctx = context ?: return
        val entries = resources.getStringArray(R.array.night_mode)
        val sheet = ModernSheetMenu(ctx, getString(R.string.night_mode))
        entries.forEachIndexed { idx, label ->
            sheet.addAction(label = label, checked = DataStore.nightTheme == idx) {
                if (DataStore.nightTheme == idx) return@addAction
                DataStore.nightTheme = idx
                _binding?.nightModeSummary?.text = label
                Theme.currentNightMode = idx
                Theme.applyNightTheme()
            }
        }
        sheet.show()
    }
}
