package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.core.net.toUri
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.size
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceDataStore
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import io.nekohasekai.sagernet.GroupOrder
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.proto.UrlTest
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.databinding.LayoutProfileListBinding
import io.nekohasekai.sagernet.databinding.LayoutProgressListBinding
import io.nekohasekai.sagernet.fmt.toUniversalLink
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.getColour
import io.nekohasekai.sagernet.ktx.isIpAddress
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.ktx.scrollTo
import io.nekohasekai.sagernet.ktx.showAllowingStateLoss
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ktx.startFilesForResult
import io.nekohasekai.sagernet.ktx.tryToShow
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.widget.QRCodeDialog
import io.nekohasekai.sagernet.widget.UndoSnackbarManager
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.Protocols.getProtocolColor
import moe.matsuri.nb4a.ui.ConnectionTestNotification
import moe.matsuri.nb4a.ui.ModernSheetMenu
import moe.matsuri.nb4a.ui.ProfileShareSheet
import okhttp3.internal.closeQuietly
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

enum class ProfileCategory { PRIVATE, PUBLIC, HOSTING }

private fun classifyProfile(entity: ProxyEntity): ProfileCategory {
    if (entity.isHostNode()) return ProfileCategory.HOSTING
    if (entity.isPublicServer()) return ProfileCategory.PUBLIC
    return ProfileCategory.PRIVATE
}

class ConfigurationFragment @JvmOverloads constructor(
    val select: Boolean = false, val selectedItem: ProxyEntity? = null, val titleRes: Int = 0
) : ToolbarFragment(R.layout.layout_group_list),
    Toolbar.OnMenuItemClickListener,
    SearchView.OnQueryTextListener,
    OnPreferenceDataStoreChangeListener {

    interface SelectCallback {
        fun returnProfile(profileId: Long)
    }

    lateinit var adapter: GroupPagerAdapter
    lateinit var tabLayout: TabLayout
    lateinit var groupPager: ViewPager2
    private var autoClearTestJob: Job? = null

    val alwaysShowAddress by lazy { DataStore.alwaysShowAddress }

    fun getCurrentGroupFragment(): GroupFragment? {
        return try {
            childFragmentManager.findFragmentByTag("f" + DataStore.selectedGroup) as GroupFragment?
        } catch (e: Exception) {
            Logs.e(e)
            null
        }
    }

    val updateSelectedCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(
            position: Int, positionOffset: Float, positionOffsetPixels: Int
        ) {
            if (adapter.groupList.size > position) {
                DataStore.selectedGroup = adapter.groupList[position].id
            }
        }
    }

    override fun onQueryTextChange(query: String): Boolean {
        getCurrentGroupFragment()?.adapter?.filter(query)
        return false
    }

    override fun onQueryTextSubmit(query: String): Boolean = false

    @SuppressLint("DetachAndAttachSameFragment")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            parentFragmentManager.beginTransaction()
                .setReorderingAllowed(false)
                .detach(this)
                .attach(this)
                .commit()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (!select) {
            toolbar.setTitle(R.string.menu_profiles)
            toolbar.inflateMenu(R.menu.add_profile_menu)
            toolbar.setOnMenuItemClickListener(this)
        } else {
            toolbar.setTitle(titleRes)
            toolbar.setNavigationIcon(R.drawable.ic_navigation_close)
            toolbar.setNavigationOnClickListener {
                requireActivity().finish()
            }
        }

        val searchView = toolbar.findViewById<SearchView>(R.id.action_search)
        if (searchView != null) {
            searchView.setOnQueryTextListener(this)
            searchView.maxWidth = Int.MAX_VALUE

            searchView.setOnQueryTextFocusChangeListener { _, hasFocus ->
                if (!hasFocus) {
                    cancelSearch(searchView)
                }
            }
        }

        groupPager = view.findViewById(R.id.group_pager)
        tabLayout = view.findViewById(R.id.group_tab)
        adapter = GroupPagerAdapter()
        ProfileManager.addListener(adapter)
        GroupManager.addListener(adapter)

        groupPager.adapter = adapter
        groupPager.offscreenPageLimit = 2

        TabLayoutMediator(tabLayout, groupPager) { tab, position ->
            if (adapter.groupList.size > position) {
                tab.text = adapter.groupList[position].displayName()
            }
            tab.view.setOnLongClickListener { // clear toast
                true
            }
        }.attach()

        toolbar.setOnClickListener {
            val fragment = getCurrentGroupFragment()

            if (fragment != null) {
                val selectedProxy = selectedItem?.id ?: DataStore.selectedProxy
                val selectedProfileIndex =
                    fragment.adapter!!.findDisplayPosition(selectedProxy)
                if (selectedProfileIndex != -1) {
                    val layoutManager = fragment.layoutManager
                    val first = layoutManager.findFirstVisibleItemPosition()
                    val last = layoutManager.findLastVisibleItemPosition()

                    if (selectedProfileIndex !in first..last) {
                        fragment.configurationListView.scrollTo(selectedProfileIndex, true)
                        return@setOnClickListener
                    }

                }

                fragment.configurationListView.scrollTo(0)
            }

        }

        DataStore.profileCacheStore.registerChangeListener(this)
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        runOnMainDispatcher {
            // editingGroup
            if (key == Key.PROFILE_GROUP) {
                val targetId = DataStore.editingGroup
                if (targetId > 0 && targetId != DataStore.selectedGroup) {
                    DataStore.selectedGroup = targetId
                    val targetIndex = adapter.groupList.indexOfFirst { it.id == targetId }
                    if (targetIndex >= 0) {
                        groupPager.setCurrentItem(targetIndex, false)
                    } else {
                        adapter.reload()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        autoClearTestJob?.cancel()
        autoClearTestJob = null
        DataStore.profileCacheStore.unregisterChangeListener(this)

        if (::adapter.isInitialized) {
            GroupManager.removeListener(adapter)
            ProfileManager.removeListener(adapter)
        }

        super.onDestroy()
    }

    override fun onKeyDown(ketCode: Int, event: KeyEvent): Boolean {
        val fragment = getCurrentGroupFragment()
        fragment?.configurationListView?.apply {
            if (!hasFocus()) requestFocus()
        }
        return super.onKeyDown(ketCode, event)
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_add -> {
                startActivity(Intent(requireActivity(), AddProfileActivity::class.java))
            }

            R.id.action_misc -> {
                showMoreOptionsSheet()
            }
        }
        return true
    }

    private fun showMoreOptionsSheet() {
        val ctx = context ?: return
        val group = DataStore.currentGroup()
        val sheet = ModernSheetMenu(ctx, getString(R.string.more_options))

        sheet.addHeader(getString(R.string.sort), R.drawable.ic_baseline_sort_24)
        fun setOrder(order: Int) {
            if (group.order == order) return
            runOnDefaultDispatcher {
                group.order = order
                GroupManager.updateGroup(group)
            }
        }
        sheet.addAction(
            label = getString(R.string.group_order_origin),
            checked = group.order == GroupOrder.ORIGIN
        ) { setOrder(GroupOrder.ORIGIN) }
        sheet.addAction(
            label = getString(R.string.group_order_by_name),
            checked = group.order == GroupOrder.BY_NAME
        ) { setOrder(GroupOrder.BY_NAME) }
        sheet.addAction(
            label = getString(R.string.group_order_by_delay),
            checked = group.order == GroupOrder.BY_DELAY
        ) { setOrder(GroupOrder.BY_DELAY) }

        sheet.addHeader(getString(R.string.menu_profiles))
        sheet.addAction(
            label = getString(R.string.test_servers),
            iconRes = R.drawable.ic_baseline_speed_24
        ) { urlTest() }
        sheet.addAction(
            label = getString(R.string.remove_duplicate),
            iconRes = R.drawable.baseline_delete_sweep_24
        ) { removeDuplicateProfiles() }

        sheet.show()
    }

    private fun clearTrafficStats() {
        runOnDefaultDispatcher {
            val profiles = SagerDatabase.proxyDao.getByGroup(DataStore.currentGroupId())
            val toClear = mutableListOf<ProxyEntity>()
            if (profiles.isNotEmpty()) for (profile in profiles) {
                if (profile.tx != 0L || profile.rx != 0L) {
                    profile.tx = 0
                    profile.rx = 0
                    toClear.add(profile)
                }
            }
            if (toClear.isNotEmpty()) {
                ProfileManager.updateProfile(toClear)
            }
        }
    }

    private fun clearTestResults() {
        runOnDefaultDispatcher {
            val profiles = SagerDatabase.proxyDao.getByGroup(DataStore.currentGroupId())
            val toClear = mutableListOf<ProxyEntity>()
            if (profiles.isNotEmpty()) for (profile in profiles) {
                if (profile.status != 0) {
                    profile.status = 0
                    profile.ping = 0
                    profile.error = null
                    toClear.add(profile)
                }
            }
            if (toClear.isNotEmpty()) {
                ProfileManager.updateProfile(toClear)
            }
        }
    }

    private fun deleteUnavailableProfiles() {
        runOnDefaultDispatcher {
            val profiles = SagerDatabase.proxyDao.getByGroup(DataStore.currentGroupId())
            val toClear = mutableListOf<ProxyEntity>()
            if (profiles.isNotEmpty()) for (profile in profiles) {
                if (profile.status != 0 && profile.status != 1) {
                    toClear.add(profile)
                }
            }
            if (toClear.isNotEmpty()) {
                onMainDispatcher {
                    MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
                        .setMessage(R.string.delete_confirm_prompt)
                        .setPositiveButton(R.string.yes) { _, _ ->
                            for (profile in toClear) {
                                adapter.groupFragments[DataStore.selectedGroup]?.adapter?.removeProfileById(
                                    profile.id
                                )
                            }
                            runOnDefaultDispatcher {
                                for (profile in toClear) {
                                    ProfileManager.deleteProfile2(
                                        profile.groupId, profile.id
                                    )
                                }
                            }
                        }
                        .setNegativeButton(R.string.no, null)
                        .show()
                }
            }
        }
    }

    private fun removeDuplicateProfiles() {
        runOnDefaultDispatcher {
            val profiles = SagerDatabase.proxyDao.getByGroup(DataStore.currentGroupId())
            val toClear = mutableListOf<ProxyEntity>()
            val uniqueProxies = LinkedHashSet<Protocols.Deduplication>()
            for (pf in profiles) {
                val proxy = Protocols.Deduplication(pf.requireBean(), pf.displayType())
                if (!uniqueProxies.add(proxy)) {
                    toClear += pf
                }
            }
            if (toClear.isNotEmpty()) {
                onMainDispatcher {
                    MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.confirm)
                        .setMessage(
                            getString(R.string.delete_confirm_prompt) + "\n" +
                                    toClear.mapIndexedNotNull { index, proxyEntity ->
                                        if (index < 20) {
                                            proxyEntity.displayName()
                                        } else if (index == 20) {
                                            "......"
                                        } else {
                                            null
                                        }
                                    }.joinToString("\n")
                        )
                        .setPositiveButton(R.string.yes) { _, _ ->
                            for (profile in toClear) {
                                adapter.groupFragments[DataStore.selectedGroup]?.adapter?.removeProfileById(
                                    profile.id
                                )
                            }
                            runOnDefaultDispatcher {
                                for (profile in toClear) {
                                    ProfileManager.deleteProfile2(
                                        profile.groupId, profile.id
                                    )
                                }
                            }
                        }
                        .setNegativeButton(R.string.no, null)
                        .show()
                }
            }
        }
    }

    inner class TestDialog {
        val binding = LayoutProgressListBinding.inflate(layoutInflater)
        val builder = MaterialAlertDialogBuilder(requireContext()).setView(binding.root)
            .setPositiveButton(R.string.minimize) { _, _ ->
                minimize()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                cancel()
            }
            .setCancelable(false)

        lateinit var cancel: () -> Unit
        lateinit var minimize: () -> Unit

        val dialogStatus = AtomicInteger(0) // 1: hidden 2: cancelled
        var notification: ConnectionTestNotification? = null

        val results: MutableSet<ProxyEntity> = ConcurrentHashMap.newKeySet()
        var proxyN = 0
        val finishedN = AtomicInteger(0)

        fun update(profile: ProxyEntity) {
            if (dialogStatus.get() != 2) {
                results.add(profile)
            }
            runOnMainDispatcher {
                val context = context ?: return@runOnMainDispatcher
                val progress = finishedN.addAndGet(1)
                val status = dialogStatus.get()
                notification?.updateNotification(
                    progress,
                    proxyN,
                    progress >= proxyN || status == 2
                )
                if (status >= 1) return@runOnMainDispatcher
                if (!isAdded) return@runOnMainDispatcher

                // refresh dialog

                var profileStatusText: String? = null
                var profileStatusColor = 0

                when (profile.status) {
                    -1 -> {
                        profileStatusText = profile.error
                        profileStatusColor = context.getColorAttr(android.R.attr.textColorSecondary)
                    }

                    0 -> {
                        profileStatusText = getString(R.string.connection_test_testing)
                        profileStatusColor = context.getColorAttr(android.R.attr.textColorSecondary)
                    }

                    1 -> {
                        profileStatusText = getString(R.string.available, profile.ping)
                        profileStatusColor = context.getColorAttr(R.attr.colorPrimary)
                    }

                    2 -> {
                        profileStatusText = profile.error
                        profileStatusColor = context.getColorAttr(android.R.attr.textColorSecondary)
                    }

                    3 -> {
                        val err = profile.error ?: ""
                        val msg = Protocols.genFriendlyMsg(err)
                        profileStatusText = if (msg != err) msg else getString(R.string.unavailable)
                        profileStatusColor = context.getColorAttr(android.R.attr.textColorSecondary)
                    }
                }

                val text = SpannableStringBuilder().apply {
                    append("\n" + profile.displayName())
                    append("\n")
                    append(
                        profile.displayType(),
                        ForegroundColorSpan(context.getProtocolColor(profile.type)),
                        SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    append(" ")
                    append(
                        profileStatusText,
                        ForegroundColorSpan(profileStatusColor),
                        SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    append("\n")
                }

                binding.nowTesting.text = text
                binding.progress.text = "$progress / $proxyN"
            }
        }

    }

    @OptIn(DelicateCoroutinesApi::class)
    @Suppress("EXPERIMENTAL_API_USAGE")
    fun pingTest(icmpPing: Boolean) {
        if (DataStore.runningTest) return else DataStore.runningTest = true
        val test = TestDialog()
        val dialog = test.builder.show()
        val testJobs = mutableListOf<Job>()
        val group = DataStore.currentGroup()

        val mainJob = runOnDefaultDispatcher {
            val profilesList = SagerDatabase.proxyDao.getByGroup(group.id).filter {
                if (icmpPing) {
                    if (it.requireBean().canICMPing()) {
                        return@filter true
                    }
                } else {
                    if (it.requireBean().canTCPing()) {
                        return@filter true
                    }
                }
                return@filter false
            }
            test.proxyN = profilesList.size
            val profiles = ConcurrentLinkedQueue(profilesList)
            repeat(DataStore.connectionTestConcurrent) {
                testJobs.add(launch(Dispatchers.IO) {
                    while (isActive) {
                        val profile = profiles.poll() ?: break

                        profile.status = 0
                        var address = profile.requireBean().serverAddress
                        if (!address.isIpAddress()) {
                            try {
                                SagerNet.underlyingNetwork!!.getAllByName(address).apply {
                                    if (isNotEmpty()) {
                                        address = this[0].hostAddress
                                    }
                                }
                            } catch (ignored: UnknownHostException) {
                            }
                        }
                        if (!isActive) break
                        if (!address.isIpAddress()) {
                            profile.status = 2
                            profile.error = app.getString(R.string.connection_test_domain_not_found)
                            test.update(profile)
                            continue
                        }
                        try {
                            if (icmpPing) {
                                // removed
                            } else {
                                val socket =
                                    SagerNet.underlyingNetwork?.socketFactory?.createSocket()
                                        ?: Socket()
                                try {
                                    socket.soTimeout = 3000
                                    socket.bind(InetSocketAddress(0))
                                    val start = SystemClock.elapsedRealtime()
                                    socket.connect(
                                        InetSocketAddress(
                                            address, profile.requireBean().serverPort
                                        ), 3000
                                    )
                                    if (!isActive) break
                                    profile.status = 1
                                    profile.ping = (SystemClock.elapsedRealtime() - start).toInt()
                                    test.update(profile)
                                } finally {
                                    socket.closeQuietly()
                                }
                            }
                        } catch (e: Exception) {
                            if (!isActive) break
                            val message = e.readableMessage

                            if (icmpPing) {
                                profile.status = 2
                                profile.error = getString(R.string.connection_test_unreachable)
                            } else {
                                profile.status = 2
                                when {
                                    !message.contains("failed:") -> profile.error =
                                        getString(R.string.connection_test_timeout)

                                    else -> when {
                                        message.contains("ECONNREFUSED") -> {
                                            profile.error =
                                                getString(R.string.connection_test_refused)
                                        }

                                        message.contains("ENETUNREACH") -> {
                                            profile.error =
                                                getString(R.string.connection_test_unreachable)
                                        }

                                        else -> {
                                            profile.status = 3
                                            profile.error = message
                                        }
                                    }
                                }
                            }
                            test.update(profile)
                        }
                    }
                })
            }

            testJobs.joinAll()

            runOnMainDispatcher {
                test.cancel()
            }
        }
        test.cancel = {
            test.dialogStatus.set(2)
            dialog.dismiss()
            runOnDefaultDispatcher {
                mainJob.cancel()
                testJobs.forEach { it.cancel() }
                test.results.forEach {
                    try {
                        ProfileManager.updateProfile(it)
                    } catch (e: Exception) {
                        Logs.w(e)
                    }
                }
                GroupManager.postReload(DataStore.currentGroupId())
                DataStore.runningTest = false
                autoClearTestJob?.cancel()
                autoClearTestJob = runOnDefaultDispatcher {
                    delay(5000L)
                    clearTestResults()
                }
            }
        }
        test.minimize = {
            test.dialogStatus.set(1)
            test.notification = ConnectionTestNotification(
                dialog.context,
                "[${group.displayName()}] ${getString(R.string.connection_test)}"
            )
            dialog.hide()
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun urlTest() {
        if (DataStore.runningTest) return else DataStore.runningTest = true
        val test = TestDialog()
        val dialog = test.builder.show()
        val testJobs = mutableListOf<Job>()
        val group = DataStore.currentGroup()

        val mainJob = runOnDefaultDispatcher {
            val profilesList = SagerDatabase.proxyDao.getByGroup(group.id)
            test.proxyN = profilesList.size
            val profiles = ConcurrentLinkedQueue(profilesList)
            repeat(DataStore.connectionTestConcurrent) {
                testJobs.add(launch(Dispatchers.IO) {
                    val urlTest = UrlTest() // note: this is NOT in bg process
                    while (isActive) {
                        val profile = profiles.poll() ?: break
                        profile.status = 0

                        try {
                            val result = urlTest.doTest(profile)
                            profile.status = 1
                            profile.ping = result
                        } catch (e: PluginManager.PluginNotFoundException) {
                            profile.status = 2
                            profile.error = e.readableMessage
                        } catch (e: Exception) {
                            profile.status = 3
                            profile.error = e.readableMessage
                        }

                        test.update(profile)
                    }
                })
            }

            testJobs.joinAll()

            runOnMainDispatcher {
                test.cancel()
            }
        }
        test.cancel = {
            test.dialogStatus.set(2)
            dialog.dismiss()
            runOnDefaultDispatcher {
                mainJob.cancel()
                testJobs.forEach { it.cancel() }
                test.results.forEach {
                    try {
                        ProfileManager.updateProfile(it)
                    } catch (e: Exception) {
                        Logs.w(e)
                    }
                }
                GroupManager.postReload(DataStore.currentGroupId())
                DataStore.runningTest = false
                autoClearTestJob?.cancel()
                autoClearTestJob = runOnDefaultDispatcher {
                    delay(5000L)
                    clearTestResults()
                }
            }
        }
        test.minimize = {
            test.dialogStatus.set(1)
            test.notification = ConnectionTestNotification(
                dialog.context,
                "[${group.displayName()}] ${getString(R.string.connection_test)}"
            )
            dialog.hide()
        }
    }

    inner class GroupPagerAdapter : FragmentStateAdapter(this),
        ProfileManager.Listener,
        GroupManager.Listener {

        var selectedGroupIndex = 0
        var groupList: ArrayList<ProxyGroup> = ArrayList()
        var groupFragments: HashMap<Long, GroupFragment> = HashMap()

        fun reload(now: Boolean = false) {

            if (!select) {
                groupPager.unregisterOnPageChangeCallback(updateSelectedCallback)
            }

            runOnDefaultDispatcher {
                var newGroupList = ArrayList(SagerDatabase.groupDao.allGroups())
                if (newGroupList.isEmpty()) {
                    SagerDatabase.groupDao.createGroup(ProxyGroup(ungrouped = true))
                    newGroupList = ArrayList(SagerDatabase.groupDao.allGroups())
                }
                newGroupList.find { it.ungrouped }?.let {
                    if (SagerDatabase.proxyDao.countByGroup(it.id) == 0L) {
                        newGroupList.remove(it)
                    }
                }

                var selectedGroup = selectedItem?.groupId ?: DataStore.currentGroupId()
                var set = false
                if (selectedGroup > 0L) {
                    selectedGroupIndex = newGroupList.indexOfFirst { it.id == selectedGroup }
                    set = true
                } else if (groupList.size == 1) {
                    selectedGroup = groupList[0].id
                    if (DataStore.selectedGroup != selectedGroup) {
                        DataStore.selectedGroup = selectedGroup
                    }
                }

                val runFunc = if (now) activity?.let { it::runOnUiThread } else groupPager::post
                if (runFunc != null) {
                    runFunc {
                        groupList = newGroupList
                        notifyDataSetChanged()
                        if (set) groupPager.setCurrentItem(selectedGroupIndex, false)
                        val hideTab = groupList.size < 2
                        tabLayout.isGone = hideTab
                        groupPager.isUserInputEnabled = !hideTab
                        toolbar.elevation = if (hideTab) 0F else dp2px(4).toFloat()
                        if (!select) {
                            groupPager.registerOnPageChangeCallback(updateSelectedCallback)
                        }
                    }
                }
            }
        }

        init {
            reload(true)
        }

        override fun getItemCount(): Int {
            return groupList.size
        }

        override fun createFragment(position: Int): Fragment {
            return GroupFragment().apply {
                proxyGroup = groupList[position]
                groupFragments[proxyGroup.id] = this
                if (position == selectedGroupIndex) {
                    selected = true
                }
            }
        }

        override fun getItemId(position: Int): Long {
            return groupList[position].id
        }

        override fun containsItem(itemId: Long): Boolean {
            return groupList.any { it.id == itemId }
        }

        override suspend fun groupAdd(group: ProxyGroup) {
            tabLayout.post {
                groupList.add(group)

                if (groupList.any { !it.ungrouped }) tabLayout.post {
                    tabLayout.visibility = View.VISIBLE
                }

                notifyItemInserted(groupList.size - 1)
                tabLayout.getTabAt(groupList.size - 1)?.select()
            }
        }

        override suspend fun groupRemoved(groupId: Long) {
            val index = groupList.indexOfFirst { it.id == groupId }
            if (index == -1) return

            tabLayout.post {
                groupList.removeAt(index)
                notifyItemRemoved(index)
            }
        }

        override suspend fun groupUpdated(group: ProxyGroup) {
            val index = groupList.indexOfFirst { it.id == group.id }
            if (index == -1) return

            tabLayout.post {
                tabLayout.getTabAt(index)?.text = group.displayName()
            }
        }

        override suspend fun groupUpdated(groupId: Long) = Unit

        override suspend fun onAdd(profile: ProxyEntity) {
            if (groupList.find { it.id == profile.groupId } == null) {
                DataStore.selectedGroup = profile.groupId
                reload()
            }
        }

        override suspend fun onUpdated(data: TrafficData) = Unit

        override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) = Unit

        override suspend fun onRemoved(groupId: Long, profileId: Long) {
            val group = groupList.find { it.id == groupId } ?: return
            if (group.ungrouped && SagerDatabase.proxyDao.countByGroup(groupId) == 0L) {
                reload()
            }
        }
    }

    class GroupFragment : Fragment() {

        lateinit var proxyGroup: ProxyGroup
        var selected = false

        override fun onCreateView(
            inflater: LayoutInflater,
            container: ViewGroup?,
            savedInstanceState: Bundle?,
        ): View {
            return LayoutProfileListBinding.inflate(inflater).root
        }

        lateinit var undoManager: UndoSnackbarManager<ProxyEntity>
        var adapter: ConfigurationAdapter? = null

        override fun onSaveInstanceState(outState: Bundle) {
            super.onSaveInstanceState(outState)

            if (::proxyGroup.isInitialized) {
                outState.putParcelable("proxyGroup", proxyGroup)
            }
        }

        override fun onViewStateRestored(savedInstanceState: Bundle?) {
            super.onViewStateRestored(savedInstanceState)

            savedInstanceState?.getParcelable<ProxyGroup>("proxyGroup")?.also {
                proxyGroup = it
                onViewCreated(requireView(), null)
            }
        }

        private val isEnabled: Boolean
            get() {
                return DataStore.serviceState.let { it.canStop || it == BaseService.State.Stopped }
            }

        lateinit var layoutManager: LinearLayoutManager
        lateinit var configurationListView: RecyclerView

        val select by lazy {
            try {
                (parentFragment as ConfigurationFragment).select
            } catch (e: Exception) {
                Logs.e(e)
                false
            }
        }
        val selectedItem by lazy {
            try {
                (parentFragment as ConfigurationFragment).selectedItem
            } catch (e: Exception) {
                Logs.e(e)
                null
            }
        }

        override fun onResume() {
            super.onResume()

            if (::configurationListView.isInitialized && configurationListView.size == 0) {
                configurationListView.adapter = adapter
                runOnDefaultDispatcher {
                    adapter?.reloadProfiles()
                }
            } else if (!::configurationListView.isInitialized) {
                onViewCreated(requireView(), null)
            }
            configurationListView.requestFocus()
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            if (!::proxyGroup.isInitialized) return

            configurationListView = view.findViewById(R.id.configuration_list)
            layoutManager = FixedLinearLayoutManager(configurationListView)
            configurationListView.layoutManager = layoutManager
            adapter = ConfigurationAdapter()
            ProfileManager.addListener(adapter!!)
            GroupManager.addListener(adapter!!)
            configurationListView.adapter = adapter
            configurationListView.setItemViewCacheSize(20)

            if (!select) {

                undoManager = UndoSnackbarManager(activity as MainActivity, adapter!!)

                ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                    ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.START
                ) {
                    override fun getSwipeDirs(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ): Int {
                        return 0
                    }

                    override fun getDragDirs(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ) = if (isEnabled && viewHolder is ConfigurationHolder) super.getDragDirs(
                        recyclerView, viewHolder
                    ) else 0

                    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    }

                    override fun onMove(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder,
                    ): Boolean {
                        if (target !is ConfigurationHolder) return false
                        return adapter?.moveDisplayPositions(
                            viewHolder.bindingAdapterPosition, target.bindingAdapterPosition
                        ) ?: false
                    }

                    override fun clearView(
                        recyclerView: RecyclerView,
                        viewHolder: RecyclerView.ViewHolder,
                    ) {
                        super.clearView(recyclerView, viewHolder)
                        adapter?.commitMove()
                    }
                }).attachToRecyclerView(configurationListView)

            }

        }

        override fun onDestroy() {
            adapter?.let {
                ProfileManager.removeListener(it)
                GroupManager.removeListener(it)
            }

            super.onDestroy()

            if (!::undoManager.isInitialized) return
            undoManager.flush()
        }

        sealed class DisplayRow {
            data class Header(
                val category: ProfileCategory,
                val count: Int,
                val expanded: Boolean
            ) : DisplayRow()

            data class Profile(val entity: ProxyEntity) : DisplayRow()
        }

        inner class CategoryHeaderHolder(val view: View) : RecyclerView.ViewHolder(view) {
            private val icon: ImageView = view.findViewById(R.id.category_icon)
            private val title: TextView = view.findViewById(R.id.category_title)
            private val countText: TextView = view.findViewById(R.id.category_count)
            private val chevron: ImageView = view.findViewById(R.id.category_chevron)

            fun bind(row: DisplayRow.Header) {
                when (row.category) {
                    ProfileCategory.PRIVATE -> {
                        icon.setImageResource(R.drawable.ic_baseline_lock_24)
                        title.setText(R.string.category_private)
                    }

                    ProfileCategory.PUBLIC -> {
                        icon.setImageResource(R.drawable.baseline_public_24)
                        title.setText(R.string.category_public)
                    }

                    ProfileCategory.HOSTING -> {
                        icon.setImageResource(R.drawable.ic_hardware_router)
                        title.setText(R.string.category_hosting)
                    }
                }
                countText.text = "(${row.count})"
                chevron.rotation = if (row.expanded) 180f else 0f
                view.setOnClickListener {
                    adapter?.toggleCategory(row.category)
                }
            }
        }

        inner class ConfigurationAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>(),
            ProfileManager.Listener,
            GroupManager.Listener,
            UndoSnackbarManager.Interface<ProxyEntity> {

            init {
                setHasStableIds(true)
            }

            var configurationIdList: MutableList<Long> = mutableListOf()
            val configurationList = HashMap<Long, ProxyEntity>()
            val chainLookupCache = HashMap<Long, ProxyEntity>()
            private val displayRows = mutableListOf<DisplayRow>()
            private val expandedCategories = hashSetOf(
                ProfileCategory.PRIVATE,
                ProfileCategory.PUBLIC,
                ProfileCategory.HOSTING
            )
            private var activeSearchQuery: String = ""

            private fun getItem(profileId: Long): ProxyEntity {
                var profile = configurationList[profileId]
                if (profile == null) {
                    profile = ProfileManager.getProfile(profileId)
                    if (profile != null) {
                        configurationList[profileId] = profile
                    }
                }
                return profile!!
            }

            fun findDisplayPosition(profileId: Long): Int {
                return displayRows.indexOfFirst { it is DisplayRow.Profile && it.entity.id == profileId }
            }

            fun toggleCategory(category: ProfileCategory) {
                if (expandedCategories.contains(category)) {
                    expandedCategories.remove(category)
                } else {
                    expandedCategories.add(category)
                }
                rebuildDisplayRows()
                notifyDataSetChanged()
            }

            private fun rebuildDisplayRows() {
                displayRows.clear()
                val lower = activeSearchQuery.trim().lowercase()
                val buckets = LinkedHashMap<ProfileCategory, MutableList<ProxyEntity>>().apply {
                    for (cat in ProfileCategory.values()) {
                        put(cat, mutableListOf())
                    }
                }
                for (id in configurationIdList) {
                    val entity = configurationList[id] ?: continue
                    if (lower.isNotEmpty()) {
                        val matches = entity.displayName().lowercase().contains(lower) ||
                            entity.displayType().lowercase().contains(lower) ||
                            entity.displayAddress().lowercase().contains(lower)
                        if (!matches) continue
                    }
                    buckets[classifyProfile(entity)]?.add(entity)
                }
                for ((cat, list) in buckets) {
                    if (list.isEmpty()) continue
                    val isExpanded = lower.isNotEmpty() || expandedCategories.contains(cat)
                    displayRows.add(DisplayRow.Header(cat, list.size, isExpanded))
                    if (isExpanded) {
                        for (entity in list) {
                            displayRows.add(DisplayRow.Profile(entity))
                        }
                    }
                }
            }

            override fun getItemViewType(position: Int): Int {
                return when (val row = displayRows[position]) {
                    is DisplayRow.Header -> 0
                    is DisplayRow.Profile -> if (classifyProfile(row.entity) == ProfileCategory.PUBLIC) 2 else 1
                }
            }

            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int,
            ): RecyclerView.ViewHolder {
                val inflater = LayoutInflater.from(parent.context)
                return when (viewType) {
                    0 -> CategoryHeaderHolder(
                        inflater.inflate(R.layout.layout_profile_category_header, parent, false)
                    )
                    2 -> ConfigurationHolder(
                        inflater.inflate(R.layout.layout_profile_public_row, parent, false)
                    )
                    else -> ConfigurationHolder(
                        inflater.inflate(R.layout.layout_profile, parent, false)
                    )
                }
            }

            override fun getItemId(position: Int): Long {
                return when (val row = displayRows[position]) {
                    is DisplayRow.Header -> -1000L - row.category.ordinal
                    is DisplayRow.Profile -> row.entity.id
                }
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                try {
                    when (val row = displayRows[position]) {
                        is DisplayRow.Header -> (holder as CategoryHeaderHolder).bind(row)
                        is DisplayRow.Profile -> (holder as ConfigurationHolder).bind(getItem(row.entity.id))
                    }
                } catch (ignored: NullPointerException) { // when group deleted
                }
            }

            override fun getItemCount(): Int {
                return displayRows.size
            }

            private val updated = HashSet<ProxyEntity>()

            fun filter(name: String) {
                activeSearchQuery = name
                if (name.isEmpty()) {
                    reloadProfiles()
                    return
                }
                rebuildDisplayRows()
                notifyDataSetChanged()
            }

            fun moveDisplayPositions(fromPos: Int, toPos: Int): Boolean {
                val fromRow = displayRows.getOrNull(fromPos) as? DisplayRow.Profile ?: return false
                val toRow = displayRows.getOrNull(toPos) as? DisplayRow.Profile ?: return false
                if (classifyProfile(fromRow.entity) != classifyProfile(toRow.entity)) return false
                val fromIdIndex = configurationIdList.indexOf(fromRow.entity.id)
                val toIdIndex = configurationIdList.indexOf(toRow.entity.id)
                if (fromIdIndex < 0 || toIdIndex < 0) return false
                moveIdList(fromIdIndex, toIdIndex)
                displayRows.removeAt(fromPos)
                displayRows.add(toPos, fromRow)
                notifyItemMoved(fromPos, toPos)
                return true
            }

            private fun moveIdList(from: Int, to: Int) {
                val first = getItem(configurationIdList[from])
                var previousOrder = first.userOrder
                val (step, range) = if (from < to) Pair(1, from until to) else Pair(
                    -1, to + 1 downTo from
                )
                for (i in range) {
                    val next = getItem(configurationIdList[i + step])
                    val order = next.userOrder
                    next.userOrder = previousOrder
                    previousOrder = order
                    configurationIdList[i] = next.id
                    updated.add(next)
                }
                first.userOrder = previousOrder
                configurationIdList[to] = first.id
                updated.add(first)
            }

            fun commitMove() = runOnDefaultDispatcher {
                updated.forEach { SagerDatabase.proxyDao.updateProxy(it) }
                updated.clear()
            }

            fun removeProfileById(profileId: Long) {
                configurationIdList.remove(profileId)
                configurationList.remove(profileId)
                rebuildDisplayRows()
                notifyDataSetChanged()
            }

            override fun undo(actions: List<Pair<Int, ProxyEntity>>) {
                configurationListView.post {
                    for ((index, item) in actions) {
                        configurationList[item.id] = item
                        if (!configurationIdList.contains(item.id)) {
                            configurationIdList.add(index.coerceIn(0, configurationIdList.size), item.id)
                        }
                    }
                    rebuildDisplayRows()
                    notifyDataSetChanged()
                }
            }

            override fun commit(actions: List<Pair<Int, ProxyEntity>>) {
                val profiles = actions.map { it.second }
                runOnDefaultDispatcher {
                    for (entity in profiles) {
                        ProfileManager.deleteProfile(entity.groupId, entity.id)
                    }
                }
            }

            override suspend fun onAdd(profile: ProxyEntity) {
                if (profile.groupId != proxyGroup.id) return

                configurationListView.post {
                    if (::undoManager.isInitialized) {
                        undoManager.flush()
                    }
                    configurationList[profile.id] = profile
                    if (!configurationIdList.contains(profile.id)) {
                        configurationIdList.add(profile.id)
                    }
                    expandedCategories.add(classifyProfile(profile))
                    rebuildDisplayRows()
                    notifyDataSetChanged()
                }
            }

            override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) {
                if (profile.groupId != proxyGroup.id) return
                if (!configurationIdList.contains(profile.id)) return
                configurationListView.post {
                    if (::undoManager.isInitialized) {
                        undoManager.flush()
                    }
                    val oldProfile = configurationList[profile.id]
                    configurationList[profile.id] = profile
                    val displayPos = findDisplayPosition(profile.id)
                    if (displayPos >= 0) {
                        rebuildDisplayRows()
                        val newDisplayPos = findDisplayPosition(profile.id)
                        if (newDisplayPos == displayPos) {
                            notifyItemChanged(displayPos)
                        } else {
                            notifyDataSetChanged()
                        }
                    }
                    if (noTraffic && oldProfile != null) {
                        runOnDefaultDispatcher {
                            onUpdated(
                                TrafficData(
                                    id = profile.id,
                                    rx = oldProfile.rx,
                                    tx = oldProfile.tx
                                )
                            )
                        }
                    }
                }
            }

            override suspend fun onUpdated(data: TrafficData) {
                try {
                    val index = findDisplayPosition(data.id)
                    if (index != -1) {
                        val holder = layoutManager.findViewByPosition(index)
                            ?.let { configurationListView.getChildViewHolder(it) } as ConfigurationHolder?
                        if (holder != null) {
                            onMainDispatcher {
                                holder.bind(holder.entity, data)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Logs.w(e)
                }
            }

            override suspend fun onRemoved(groupId: Long, profileId: Long) {
                if (groupId != proxyGroup.id) return
                if (!configurationIdList.contains(profileId)) return

                configurationListView.post {
                    configurationIdList.remove(profileId)
                    configurationList.remove(profileId)
                    rebuildDisplayRows()
                    notifyDataSetChanged()
                }
            }

            override suspend fun groupAdd(group: ProxyGroup) = Unit
            override suspend fun groupRemoved(groupId: Long) = Unit

            override suspend fun groupUpdated(group: ProxyGroup) {
                if (group.id != proxyGroup.id) return
                proxyGroup = group
                reloadProfiles()
            }

            override suspend fun groupUpdated(groupId: Long) {
                if (groupId != proxyGroup.id) return
                proxyGroup = SagerDatabase.groupDao.getById(groupId)!!
                reloadProfiles()
            }

            fun reloadProfiles() {
                var newProfiles = SagerDatabase.proxyDao.getByGroup(proxyGroup.id)
                when (proxyGroup.order) {
                    GroupOrder.BY_NAME -> {
                        newProfiles = newProfiles.sortedBy { it.displayName() }
                    }

                    GroupOrder.BY_DELAY -> {
                        newProfiles =
                            newProfiles.sortedBy { if (it.status == 1) it.ping else 114514 }
                    }
                }

                configurationList.clear()
                configurationList.putAll(newProfiles.associateBy { it.id })
                val lookupSnapshot = if (newProfiles.any { it.type == ProxyEntity.TYPE_CHAIN }) {
                    SagerDatabase.proxyDao.getAll().associateBy { it.id }
                } else {
                    emptyMap()
                }
                val newProfileIds = newProfiles.map { it.id }

                configurationListView.post {
                    chainLookupCache.clear()
                    chainLookupCache.putAll(lookupSnapshot)
                    configurationIdList.clear()
                    configurationIdList.addAll(newProfileIds)
                    rebuildDisplayRows()
                    notifyDataSetChanged()

                    val selectedProfileIndex = if (selected) {
                        val selectedProxy = selectedItem?.id ?: DataStore.selectedProxy
                        findDisplayPosition(selectedProxy)
                    } else {
                        -1
                    }
                    if (selectedProfileIndex != -1) {
                        configurationListView.scrollTo(selectedProfileIndex, true)
                    } else if (displayRows.isNotEmpty()) {
                        configurationListView.scrollTo(0, true)
                    }
                }
            }

        }

        val profileAccess = Mutex()
        val reloadAccess = Mutex()

        inner class ConfigurationHolder(val view: View) : RecyclerView.ViewHolder(view) {

            lateinit var entity: ProxyEntity

            val profileRoleIcon: ImageView = view.findViewById(R.id.profile_role_icon)
            val profileName: TextView = view.findViewById(R.id.profile_name)
            val profileType: TextView = view.findViewById(R.id.profile_type)
            val profileAddress: TextView = view.findViewById(R.id.profile_address)
            val profileStatus: TextView = view.findViewById(R.id.profile_status)

            val trafficText: TextView = view.findViewById(R.id.traffic_text)
            val selectedView: LinearLayout = view.findViewById(R.id.selected_view)
            val editButton: ImageView = view.findViewById(R.id.edit)
            val shareLayout: LinearLayout = view.findViewById(R.id.share)
            val shareLayer: LinearLayout = view.findViewById(R.id.share_layer)
            val shareButton: ImageView = view.findViewById(R.id.shareIcon)
            val removeButton: ImageView = view.findViewById(R.id.remove)

            fun bind(proxyEntity: ProxyEntity, trafficData: TrafficData? = null) {
                val pf = parentFragment as? ConfigurationFragment ?: return

                entity = proxyEntity

                if (select) {
                    view.setOnClickListener {
                        (requireActivity() as SelectCallback).returnProfile(proxyEntity.id)
                    }
                } else {
                    view.setOnClickListener {
                        runOnDefaultDispatcher {
                            var update: Boolean
                            var lastSelected: Long
                            profileAccess.withLock {
                                update = DataStore.selectedProxy != proxyEntity.id
                                lastSelected = DataStore.selectedProxy
                                DataStore.selectedProxy = proxyEntity.id
                                onMainDispatcher {
                                    selectedView.visibility = View.VISIBLE
                                }
                            }

                            if (update) {
                                ProfileManager.postUpdate(lastSelected)
                                if (DataStore.serviceState.canStop && reloadAccess.tryLock()) {
                                    SagerNet.reloadService()
                                    reloadAccess.unlock()
                                }
                            } else if (SagerNet.isTv) {
                                if (DataStore.serviceState.started) {
                                    SagerNet.stopService()
                                } else {
                                    SagerNet.startService()
                                }
                            }
                        }

                    }
                }

                profileName.text = proxyEntity.displayName()
                val isHost = proxyEntity.isHostNode()
                val isChain = proxyEntity.type == ProxyEntity.TYPE_CHAIN
                val isPublic = proxyEntity.isPublicServer()
                profileRoleIcon.setImageResource(
                    when {
                        isHost -> R.drawable.ic_hardware_router
                        isChain -> R.drawable.ic_baseline_shuffle_24
                        else -> R.drawable.baseline_public_24
                    }
                )
                profileRoleIcon.imageTintList = ColorStateList.valueOf(
                    requireContext().getColorAttr(
                        if (isHost || isChain) R.attr.colorPrimary else android.R.attr.textColorSecondary
                    )
                )

                val chainRoute = if (isChain) {
                    proxyEntity.chainRouteSummary(
                        adapter?.chainLookupCache?.takeIf { it.isNotEmpty() } ?: adapter?.configurationList
                    )
                } else {
                    null
                }
                if (isChain && !chainRoute.isNullOrBlank()) {
                    val sb = SpannableStringBuilder().apply {
                        append(
                            proxyEntity.displayType(),
                            ForegroundColorSpan(requireContext().getProtocolColor(proxyEntity.type)),
                            SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                        append(
                            " • $chainRoute",
                            ForegroundColorSpan(requireContext().getColorAttr(android.R.attr.textColorSecondary)),
                            SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                    profileType.text = sb
                } else {
                    profileType.text = proxyEntity.displayType()
                    profileType.setTextColor(requireContext().getProtocolColor(proxyEntity.type))
                }

                var rx = proxyEntity.rx
                var tx = proxyEntity.tx
                if (trafficData != null) {
                    // use new data
                    tx = trafficData.tx
                    rx = trafficData.rx
                }

                val showTraffic = rx + tx != 0L
                trafficText.isVisible = showTraffic && !isPublic
                if (showTraffic) {
                    trafficText.text = view.context.getString(
                        R.string.traffic,
                        Formatter.formatFileSize(view.context, tx),
                        Formatter.formatFileSize(view.context, rx)
                    )
                }

                var address = if (isChain) "" else proxyEntity.displayAddress()
                if (showTraffic && address.length >= 30) {
                    address = address.substring(0, 27) + "..."
                }

                if (!isPublic && (proxyEntity.requireBean().name.isBlank() || !pf.alwaysShowAddress)) {
                    address = ""
                }

                profileAddress.text = address
                if (isPublic) {
                    profileAddress.isVisible = address.isNotBlank()
                } else {
                    (trafficText.parent as View).isGone =
                        (!showTraffic || proxyEntity.status <= 0) && address.isBlank()
                }

                if (proxyEntity.status <= 0) {
                    if (showTraffic) {
                        profileStatus.text = trafficText.text
                        profileStatus.setTextColor(requireContext().getColorAttr(android.R.attr.textColorSecondary))
                        trafficText.text = ""
                    } else {
                        profileStatus.text = ""
                    }
                } else if (proxyEntity.status == 1) {
                    profileStatus.text = getString(R.string.available, proxyEntity.ping)
                    profileStatus.setTextColor(requireContext().getColorAttr(R.attr.colorPrimary))
                } else {
                    profileStatus.setTextColor(requireContext().getColorAttr(android.R.attr.textColorSecondary))
                    if (proxyEntity.status == 2) {
                        profileStatus.text = proxyEntity.error
                    }
                }

                if (proxyEntity.status == 3) {
                    val err = proxyEntity.error ?: "<?>"
                    val msg = Protocols.genFriendlyMsg(err)
                    profileStatus.text = if (msg != err) msg else getString(R.string.unavailable)
                    profileStatus.setOnClickListener {
                        alert(err).tryToShow()
                    }
                } else {
                    profileStatus.setOnClickListener(null)
                }

                editButton.setOnClickListener {
                    if (DataStore.serviceState.started && DataStore.currentProfile == proxyEntity.id) {
                        (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_home)
                        Toast.makeText(
                            requireContext(),
                            R.string.disconnect_before_edit,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        it.context.startActivity(
                            proxyEntity.settingIntent(
                                it.context, false
                            )
                        )
                    }
                }

                removeButton.setOnClickListener {
                    adapter?.let {
                        val idIndex = it.configurationIdList.indexOf(proxyEntity.id)
                        it.removeProfileById(proxyEntity.id)
                        undoManager.remove(idIndex.coerceAtLeast(0) to proxyEntity)
                    }
                }

                val selectOrChain = select || proxyEntity.type == ProxyEntity.TYPE_CHAIN
                shareLayout.isGone = selectOrChain
                editButton.isGone = select
                removeButton.isGone = select

                proxyEntity.nekoBean?.apply {
                    shareLayout.isGone = true
                }

                runOnDefaultDispatcher {
                    val selected = (selectedItem?.id ?: DataStore.selectedProxy) == proxyEntity.id
                    val started =
                        selected && DataStore.serviceState.started && DataStore.currentProfile == proxyEntity.id
                    onMainDispatcher {
                        editButton.isEnabled = true
                        removeButton.isEnabled = !started
                        selectedView.visibility = if (selected) View.VISIBLE else View.INVISIBLE
                    }

                    fun showShareSheet() {
                        try {
                            ProfileShareSheet.show(
                                requireContext(),
                                proxyEntity
                            ) {
                                runCatching {
                                    val cfg = proxyEntity.exportConfig()
                                    DataStore.serverConfig = cfg.first
                                    startFilesForResult(
                                        (parentFragment as ConfigurationFragment).exportConfig,
                                        cfg.second
                                    )
                                }.onFailure {
                                    Logs.w(it)
                                    (activity as? MainActivity)?.snackbar(it.readableMessage)?.show()
                                }
                            }
                        } catch (e: Exception) {
                            Logs.w(e)
                            (activity as? MainActivity)?.snackbar(e.readableMessage)?.show()
                        }
                    }

                    if (!(select || proxyEntity.type == ProxyEntity.TYPE_CHAIN)) {
                        onMainDispatcher {
                            shareLayer.setBackgroundColor(Color.TRANSPARENT)
                            shareButton.setImageResource(R.drawable.ic_social_share)
                            shareButton.setColorFilter(Color.GRAY)
                            shareButton.isVisible = true

                            shareLayout.setOnClickListener {
                                showShareSheet()
                            }
                        }
                    }
                }

            }
        }

    }

    private val exportConfig =
        registerForActivityResult(ActivityResultContracts.CreateDocument()) { data ->
            if (data != null) {
                runOnDefaultDispatcher {
                    try {
                        (requireActivity() as MainActivity).contentResolver.openOutputStream(data)!!
                            .bufferedWriter()
                            .use {
                                it.write(DataStore.serverConfig)
                            }
                        onMainDispatcher {
                            snackbar(getString(R.string.action_export_msg)).show()
                        }
                    } catch (e: Exception) {
                        Logs.w(e)
                        onMainDispatcher {
                            snackbar(e.readableMessage).show()
                        }
                    }

                }
            }
        }

    private fun cancelSearch(searchView: SearchView) {
        searchView.onActionViewCollapsed()
        searchView.clearFocus()
    }

}
