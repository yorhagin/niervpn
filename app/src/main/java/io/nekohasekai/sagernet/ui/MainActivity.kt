package io.nekohasekai.sagernet.ui

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.RemoteException
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.annotation.IdRes
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceDataStore
import androidx.transition.TransitionManager
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.databinding.LayoutMainBinding
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.PluginEntry
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.isPreview
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.parseProxies
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.utils.Theme

class MainActivity : ThemedActivity(),
    SagerConnection.Callback,
    OnPreferenceDataStoreChangeListener {

    lateinit var binding: LayoutMainBinding
    private var selectedNavId: Int = R.id.nav_home

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutMainBinding.inflate(layoutInflater)

        val baseNavMargin = (14 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.floatingNav) { v, insets ->
            val bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = baseNavMargin + bottomInset
            }
            insets
        }
        ViewCompat.requestApplyInsets(binding.floatingNav)

        binding.mainPager.adapter = MainPagerAdapter()
        binding.mainPager.offscreenPageLimit = 2
        binding.mainPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val navId = navIdForPos(position)
                val changed = selectedNavId != navId
                selectedNavId = navId
                if (!binding.fragmentHolder.isVisible) {
                    binding.floatingNav.isVisible = true
                    updateFloatingNavUI(navId, animate = changed)
                }
                if (position == 0) {
                    findHomeFragment()?.refreshProfiles()
                }
            }
        })

        binding.navItemHome.setOnClickListener { displayFragmentWithId(R.id.nav_home) }
        binding.navItemProfiles.setOnClickListener { displayFragmentWithId(R.id.nav_configuration) }
        binding.navItemSettings.setOnClickListener {
            if (selectedNavId != R.id.nav_settings || binding.fragmentHolder.isVisible) {
                displayFragmentWithId(R.id.nav_settings)
            }
        }

        if (savedInstanceState == null) {
            selectedNavId = R.id.nav_home
            binding.mainPager.setCurrentItem(0, false)
            binding.floatingNav.isVisible = true
            updateFloatingNavUI(R.id.nav_home, animate = false)
        } else {
            selectedNavId = savedInstanceState.getInt("selected_nav_id", R.id.nav_home)
            val hasSubPage = supportFragmentManager.findFragmentById(R.id.fragment_holder) != null
            binding.fragmentHolder.isVisible = hasSubPage
            binding.floatingNav.isVisible = !hasSubPage
            binding.mainPager.isUserInputEnabled = !hasSubPage
            binding.mainPager.setCurrentItem(navPosForId(selectedNavId), false)
            updateFloatingNavUI(selectedNavId, animate = false)
        }
        onBackPressedDispatcher.addCallback {
            when {
                binding.fragmentHolder.isVisible -> {
                    navigateBackFromSubPage()
                }

                binding.mainPager.currentItem == 0 -> {
                    moveTaskToBack(true)
                }

                else -> {
                    displayFragmentWithId(R.id.nav_home)
                }
            }
        }

        setContentView(binding.root)
        changeState(BaseService.State.Idle)
        connection.connect(this, this)
        DataStore.configurationStore.registerChangeListener(this)

        if (intent?.action == Intent.ACTION_VIEW) {
            onNewIntent(intent)
        }

        // sdk 33 notification
        if (Build.VERSION.SDK_INT >= 33) {
            val checkPermission =
                ContextCompat.checkSelfPermission(this@MainActivity, POST_NOTIFICATIONS)
            if (checkPermission != PackageManager.PERMISSION_GRANTED) {
                //动态申请
                ActivityCompat.requestPermissions(
                    this@MainActivity, arrayOf(POST_NOTIFICATIONS), 0
                )
            }
        }

        if (isPreview) {
            MaterialAlertDialogBuilder(this)
                .setTitle(BuildConfig.PRE_VERSION_NAME)
                .setMessage(R.string.preview_version_hint)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        val uri = intent.data ?: return

        runOnDefaultDispatcher {
            importProfile(uri)
        }
    }

    fun toggleService() {
        if (DataStore.serviceState.canStop) SagerNet.stopService() else connect.launch(null)
    }

    fun urlTest(): Int {
        if (!DataStore.serviceState.connected || connection.service == null) {
            error("not started")
        }
        return connection.service!!.urlTest()
    }

    suspend fun importProfile(uri: Uri) {
        val profile = try {
            parseProxies(uri.toString()).getOrNull(0) ?: error(getString(R.string.no_proxies_found))
        } catch (e: Exception) {
            onMainDispatcher {
                alert(e.readableMessage).show()
            }
            return
        }

        onMainDispatcher {
            MaterialAlertDialogBuilder(this@MainActivity).setTitle(R.string.profile_import)
                .setMessage(getString(R.string.profile_import_message, profile.displayName()))
                .setPositiveButton(R.string.yes) { _, _ ->
                    runOnDefaultDispatcher {
                        finishImportProfile(profile)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

    }

    private suspend fun finishImportProfile(profile: AbstractBean) {
        val targetId = DataStore.selectedGroupForImport()

        ProfileManager.createProfile(targetId, profile)

        onMainDispatcher {
            displayFragmentWithId(R.id.nav_configuration)

            snackbar(resources.getQuantityString(R.plurals.added, 1, 1)).show()
        }
    }

    override fun missingPlugin(profileName: String, pluginName: String) {
        val pluginEntity = PluginEntry.find(pluginName)

        // unknown exe or neko plugin
        if (pluginEntity == null) {
            snackbar(getString(R.string.plugin_unknown, pluginName)).show()
            return
        }

        // official exe

        MaterialAlertDialogBuilder(this).setTitle(R.string.missing_plugin)
            .setMessage(
                getString(
                    R.string.profile_requiring_plugin, profileName, pluginEntity.displayName
                )
            )
            .setPositiveButton(R.string.action_download) { _, _ ->
                showDownloadDialog(pluginEntity)
            }
            .setNeutralButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.action_learn_more) { _, _ ->
                launchCustomTab("https://matsuridayo.github.io/nb4a-plugin/")
            }
            .show()
    }

    private fun showDownloadDialog(pluginEntry: PluginEntry) {
        var index = 0
        var playIndex = -1
        var fdroidIndex = -1

        val items = mutableListOf<String>()
        if (pluginEntry.downloadSource.playStore) {
            items.add(getString(R.string.install_from_play_store))
            playIndex = index++
        }
        if (pluginEntry.downloadSource.fdroid) {
            items.add(getString(R.string.install_from_fdroid))
            fdroidIndex = index++
        }

        items.add(getString(R.string.download))
        val downloadIndex = index

        MaterialAlertDialogBuilder(this).setTitle(pluginEntry.name)
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    playIndex -> launchCustomTab("https://play.google.com/store/apps/details?id=${pluginEntry.packageName}")
                    fdroidIndex -> launchCustomTab("https://f-droid.org/packages/${pluginEntry.packageName}/")
                    downloadIndex -> launchCustomTab(pluginEntry.downloadSource.downloadLink)
                }
            }
            .show()
    }

    private fun navPosForId(@IdRes id: Int): Int = when (id) {
        R.id.nav_configuration -> 1
        R.id.nav_settings -> 2
        else -> 0
    }

    private fun navIdForPos(pos: Int): Int = when (pos) {
        1 -> R.id.nav_configuration
        2 -> R.id.nav_settings
        else -> R.id.nav_home
    }

    private fun findHomeFragment(): HomeFragment? {
        return supportFragmentManager.findFragmentByTag("f0") as? HomeFragment
    }

    private inner class MainPagerAdapter : FragmentStateAdapter(this) {
        override fun getItemCount(): Int = 3

        override fun createFragment(position: Int): Fragment = when (position) {
            1 -> ConfigurationFragment()
            2 -> SettingsHubFragment()
            else -> HomeFragment()
        }
    }

    @SuppressLint("CommitTransaction")
    fun displayFragment(fragment: ToolbarFragment, addToBackStack: Boolean = false) {
        binding.fragmentHolder.isVisible = true
        binding.floatingNav.isVisible = false
        binding.mainPager.isUserInputEnabled = false
        val tx = supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, fragment)
        if (addToBackStack) {
            tx.addToBackStack(null)
        }
        tx.commitAllowingStateLoss()
    }

    private fun closeSettingsSubPage() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStackImmediate(
                null,
                FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
        }
        val current = supportFragmentManager.findFragmentById(R.id.fragment_holder)
        if (current != null) {
            supportFragmentManager.beginTransaction()
                .remove(current)
                .commitAllowingStateLoss()
        }
        binding.fragmentHolder.isVisible = false
        binding.mainPager.isUserInputEnabled = true
        binding.floatingNav.isVisible = true
    }

    fun navigateBackFromSubPage() {
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        } else {
            displayFragmentWithId(R.id.nav_settings)
        }
    }

    fun openSettingsSubPage(fragment: ToolbarFragment, addToBackStack: Boolean = false) {
        selectedNavId = R.id.nav_settings
        if (binding.mainPager.currentItem != 2) {
            binding.mainPager.setCurrentItem(2, false)
        }
        displayFragment(fragment, addToBackStack)
    }

    fun displayFragmentWithId(@IdRes id: Int): Boolean {
        val targetPos = when (id) {
            R.id.nav_home -> 0
            R.id.nav_configuration -> 1
            R.id.nav_settings -> 2
            else -> return false
        }
        closeSettingsSubPage()
        val changed = selectedNavId != id
        selectedNavId = id
        if (binding.mainPager.currentItem != targetPos) {
            binding.mainPager.setCurrentItem(targetPos, true)
        }
        updateFloatingNavUI(id, animate = changed)
        return true
    }

    private fun updateFloatingNavUI(@IdRes activeId: Int, animate: Boolean) {
        if (animate) {
            TransitionManager.beginDelayedTransition(binding.floatingNavInner)
        }
        val density = resources.displayMetrics.density
        val primaryColor = getColorAttr(R.attr.colorPrimary)
        val inactiveColor = getColorAttr(android.R.attr.textColorSecondary)
        val isNight = Theme.usingNightMode()
        val pillBgColor = ColorUtils.setAlphaComponent(primaryColor, if (isNight) 54 else 38)
        val activeTint = if (isNight) {
            ColorUtils.blendARGB(primaryColor, Color.WHITE, 0.45f)
        } else {
            primaryColor
        }

        data class NavTab(
            val id: Int,
            val container: LinearLayout,
            val icon: ImageView,
            val label: TextView
        )

        val tabs = listOf(
            NavTab(R.id.nav_home, binding.navItemHome, binding.navIconHome, binding.navLabelHome),
            NavTab(R.id.nav_configuration, binding.navItemProfiles, binding.navIconProfiles, binding.navLabelProfiles),
            NavTab(R.id.nav_settings, binding.navItemSettings, binding.navIconSettings, binding.navLabelSettings)
        )

        for (tab in tabs) {
            val isActive = tab.id == activeId
            tab.icon.isVisible = isActive
            if (isActive) {
                tab.container.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 22f * density
                    setColor(pillBgColor)
                }
                tab.icon.imageTintList = ColorStateList.valueOf(activeTint)
                tab.label.setTextColor(activeTint)
                tab.label.setTypeface(null, Typeface.BOLD)
            } else {
                tab.container.background = null
                tab.label.setTextColor(inactiveColor)
                tab.label.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    private fun changeState(
        state: BaseService.State,
        msg: String? = null,
        animate: Boolean = false,
    ) {
        DataStore.serviceState = state

        findHomeFragment()?.updateState(state)
        if (msg != null) snackbar(getString(R.string.vpn_error, msg)).show()
    }

    override fun snackbarInternal(text: CharSequence): Snackbar {
        return Snackbar.make(binding.coordinator, text, Snackbar.LENGTH_LONG).apply {
            if (binding.floatingNav.isVisible) {
                anchorView = binding.floatingNav
            }
        }
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        changeState(state, msg, true)
    }

    val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, true)
    override fun onServiceConnected(service: ISagerNetService) = changeState(
        try {
            BaseService.State.values()[service.state]
        } catch (_: RemoteException) {
            BaseService.State.Idle
        }
    )

    override fun onServiceDisconnected() = changeState(BaseService.State.Idle)
    override fun onBinderDied() {
        connection.disconnect(this)
        connection.connect(this, this)
    }

    private val connect = registerForActivityResult(VpnRequestActivity.StartService()) {
        if (it) snackbar(R.string.vpn_permission_denied).show()
    }

    // may NOT called when app is in background
    // ONLY do UI update here, write DB in bg process
    override fun cbSpeedUpdate(stats: SpeedDisplayData) {
        findHomeFragment()?.updateSpeed(stats)
    }

    override fun cbTrafficUpdate(data: TrafficData) {
        runOnDefaultDispatcher {
            ProfileManager.postUpdate(data)
        }
    }

    override fun cbSelectorUpdate(id: Long) {
        val old = DataStore.selectedProxy
        DataStore.selectedProxy = id
        DataStore.currentProfile = id
        runOnDefaultDispatcher {
            ProfileManager.postUpdate(old, true)
            ProfileManager.postUpdate(id, true)
        }
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        when (key) {
            Key.SERVICE_MODE -> onBinderDied()
            Key.PROXY_APPS, Key.BYPASS_MODE, Key.INDIVIDUAL -> {
                if (DataStore.serviceState.canStop) {
                    snackbar(getString(R.string.need_reload)).setAction(R.string.apply) {
                        SagerNet.reloadService()
                    }.show()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("selected_nav_id", selectedNavId)
    }

    override fun onStart() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
        super.onStart()
    }

    override fun onStop() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        DataStore.configurationStore.unregisterChangeListener(this)
        connection.disconnect(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (super.onKeyDown(keyCode, event)) return true

        val fragment = if (binding.fragmentHolder.isVisible) {
            supportFragmentManager.findFragmentById(R.id.fragment_holder) as? ToolbarFragment
        } else {
            supportFragmentManager.findFragmentByTag("f${binding.mainPager.currentItem}") as? ToolbarFragment
        }
        return fragment != null && fragment.onKeyDown(keyCode, event)
    }

}
