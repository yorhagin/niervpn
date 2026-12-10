package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.view.View
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.LayoutSettingsHubBinding

class SettingsHubFragment : ToolbarFragment(R.layout.layout_settings_hub) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        toolbar.setTitle(R.string.settings)

        val binding = LayoutSettingsHubBinding.bind(view)
        binding.itemAdvancedSettings.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(SettingsFragment())
        }
        binding.itemRoute.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(RouteFragment())
        }
        binding.itemLogcat.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(LogcatFragment())
        }
        binding.itemTools.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(ToolsFragment())
        }
        binding.itemAbout.setOnClickListener {
            (activity as? MainActivity)?.openSettingsSubPage(AboutFragment())
        }
    }
}
