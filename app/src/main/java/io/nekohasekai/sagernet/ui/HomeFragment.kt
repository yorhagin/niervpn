package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutHomeBinding
import io.nekohasekai.sagernet.databinding.LayoutHomeProfileItemBinding
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ktx.snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import libcore.Libcore
import moe.matsuri.nb4a.proxy.host.UpnpPortMapper
import moe.matsuri.nb4a.utils.Util
import org.json.JSONObject

class HomeFragment : ToolbarFragment(R.layout.layout_home), ProfileManager.Listener {

    data class IpLocation(
        val ip: String,
        val city: String,
        val country: String,
        val countryCode: String,
        val lat: Double,
        val lon: Double,
        val connected: Boolean
    ) {
        fun displayPlace(): String {
            return listOf(city, country).filter { it.isNotBlank() }.joinToString(", ")
        }
    }

    companion object {
        @Volatile
        private var lastLocation: IpLocation? = null
    }

    private var _binding: LayoutHomeBinding? = null
    private val binding get() = _binding!!

    private val locationAdapter = LocationAdapter()
    private var profiles: List<ProxyEntity> = emptyList()
    private var allProfilesMap: Map<Long, ProxyEntity> = emptyMap()
    private var visibleProfiles: List<ProxyEntity> = emptyList()
    private var locationsExpanded = false
    private var geoJob: Job? = null
    private var lastFetchedConnectedState: Boolean? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = LayoutHomeBinding.bind(view)

        val baseTopMargin = (14 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.mapStatusCard) { v, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = baseTopMargin + topInset
            }
            insets
        }
        ViewCompat.requestApplyInsets(binding.mapStatusCard)

        val baseBottomPadding = (92 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.homeScrollContent) { v, insets ->
            val bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.updatePadding(bottom = baseBottomPadding + bottomInset)
            insets
        }
        ViewCompat.requestApplyInsets(binding.homeScrollContent)

        binding.locationsList.layoutManager = LinearLayoutManager(requireContext())
        binding.locationsList.adapter = locationAdapter

        val openAddProfile: (View) -> Unit = {
            startActivity(Intent(requireContext(), AddProfileActivity::class.java))
        }

        binding.btnConnect.setOnClickListener {
            val mainActivity = activity as? MainActivity ?: return@setOnClickListener
            if (!DataStore.serviceState.canStop && DataStore.selectedProxy == 0L && profiles.isNotEmpty()) {
                DataStore.selectedProxy = profiles[0].id
                updateSelectedCard()
                locationAdapter.notifyDataSetChanged()
            }
            if (!DataStore.serviceState.canStop && DataStore.selectedProxy == 0L) {
                openAddProfile(it)
                return@setOnClickListener
            }
            mainActivity.toggleService()
        }

        binding.btnAddProfile.setOnClickListener(openAddProfile)
        binding.btnEmptyAdd.setOnClickListener(openAddProfile)

        binding.locationsHeader.setOnClickListener {
            if (profiles.size <= 1) return@setOnClickListener
            setLocationsExpanded(!locationsExpanded)
        }

        binding.btnTestPing.setOnClickListener {
            runLivePingTest()
        }

        binding.mapStatusCard.setOnClickListener {
            fetchIpLocation(force = true, delayMs = 0L)
        }

        // Restore cached location on the map immediately while fresh lookup runs
        lastLocation?.let { loc ->
            binding.worldMap.updateLocation(
                loc.lat, loc.lon, loc.countryCode, loc.displayPlace(), DataStore.serviceState.connected
            )
        }

        ProfileManager.addListener(this)
        refreshProfiles()
        updateState(DataStore.serviceState)
        fetchIpLocation(force = false, delayMs = 200L)
    }

    override fun onResume() {
        super.onResume()
        refreshProfiles()
        updateState(DataStore.serviceState)
    }

    override fun onDestroyView() {
        ProfileManager.removeListener(this)
        geoJob?.cancel()
        geoJob = null
        _binding = null
        super.onDestroyView()
    }

    private fun selectedProfile(): ProxyEntity? {
        return profiles.find { it.id == DataStore.selectedProxy } ?: profiles.firstOrNull()
    }

    private fun isSelectedHost(): Boolean {
        return selectedProfile()?.isHostNode() == true
    }

    fun refreshProfiles() {
        runOnDefaultDispatcher {
            val groupId = DataStore.currentGroupId()
            val list = SagerDatabase.proxyDao.getByGroup(groupId)
            val allGlobal = SagerDatabase.proxyDao.getAll()
            val all = if (list.isNotEmpty()) list else allGlobal
            val lookupMap = allGlobal.associateBy { it.id }
            if (DataStore.selectedProxy == 0L && all.isNotEmpty()) {
                DataStore.selectedProxy = all[0].id
            }
            onMainDispatcher {
                if (_binding == null) return@onMainDispatcher
                profiles = all
                allProfilesMap = lookupMap
                binding.emptyProfilesCard.isVisible = profiles.isEmpty()
                binding.locationsList.isVisible = profiles.isNotEmpty()
                if (profiles.size <= 1) {
                    locationsExpanded = false
                }
                updateSelectedCard()
                updateVisibleLocations()
                updateState(DataStore.serviceState)
            }
        }
    }

    private fun setLocationsExpanded(expanded: Boolean) {
        locationsExpanded = expanded
        _binding?.locationsExpandIcon?.animate()
            ?.rotation(if (expanded) 180f else 0f)
            ?.setDuration(180L)
            ?.start()
        updateVisibleLocations()
    }

    private fun updateVisibleLocations() {
        val b = _binding ?: return
        val hasMultiple = profiles.size > 1
        b.locationsExpandIcon.isVisible = hasMultiple
        b.locationsExpandIcon.rotation = if (locationsExpanded) 180f else 0f
        b.locationsTitle.text = if (hasMultiple) {
            "${getString(R.string.home_locations)} (${profiles.size})"
        } else {
            getString(R.string.home_locations)
        }

        visibleProfiles = when {
            profiles.isEmpty() -> emptyList()
            locationsExpanded -> profiles
            else -> {
                val active = profiles.find { it.id == DataStore.selectedProxy } ?: profiles.first()
                listOf(active)
            }
        }
        locationAdapter.notifyDataSetChanged()
    }

    private fun updateSelectedCard() {
        val b = _binding ?: return
        val selected = selectedProfile()
        val loc = lastLocation
        if (selected != null) {
            val isHost = selected.isHostNode()
            val isChain = selected.type == ProxyEntity.TYPE_CHAIN
            b.selectedProfileIcon.setImageResource(
                when {
                    isHost -> R.drawable.ic_hardware_router
                    isChain -> R.drawable.ic_baseline_shuffle_24
                    else -> R.drawable.baseline_public_24
                }
            )
            b.selectedProfileName.text = selected.displayName()
            val parts = mutableListOf(selected.displayType())
            val chainSummary = if (selected.type == ProxyEntity.TYPE_CHAIN) {
                selected.chainRouteSummary(allProfilesMap)
            } else {
                null
            }
            val validIp = loc?.ip?.takeIf { UpnpPortMapper.isValidIpv4(it) }
            if (!chainSummary.isNullOrBlank()) {
                parts.add(chainSummary)
            } else if (DataStore.alwaysShowAddress) {
                parts.add(selected.displayAddress())
            } else if (validIp != null && loc?.connected == (DataStore.serviceState.connected && !isHost)) {
                parts.add(validIp)
            }
            b.selectedProfileDetail.text = parts.joinToString(" • ")
        } else {
            b.selectedProfileIcon.setImageResource(R.drawable.baseline_public_24)
            b.selectedProfileName.setText(R.string.home_select_server)
            b.selectedProfileDetail.setText(R.string.home_no_profiles)
        }
    }

    private fun updateStatusPill(state: BaseService.State) {
        val b = _binding ?: return
        val ctx = context ?: return
        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
        val isHost = isSelectedHost()
        val loc = lastLocation

        when (state) {
            BaseService.State.Connected -> {
                val hostIp = loc?.ip?.takeIf { UpnpPortMapper.isValidIpv4(it) }
                if (isHost) {
                    b.mapStatusIcon.setImageResource(R.drawable.ic_hardware_router)
                    b.mapStatusText.text = if (hostIp != null) {
                        "${getString(R.string.home_hosting)} • $hostIp"
                    } else {
                        getString(R.string.home_hosting)
                    }
                } else {
                    b.mapStatusIcon.setImageResource(R.drawable.ic_baseline_security_24)
                    b.mapStatusText.setText(R.string.home_protected)
                }
                b.mapStatusText.setTextColor(primaryColor)
                b.mapStatusIcon.imageTintList = ColorStateList.valueOf(primaryColor)
            }

            BaseService.State.Connecting -> {
                b.mapStatusIcon.setImageResource(
                    if (isHost) R.drawable.ic_hardware_router else R.drawable.ic_baseline_security_24
                )
                b.mapStatusText.setText(if (isHost) R.string.home_starting_host else R.string.connecting)
                b.mapStatusText.setTextColor(primaryColor)
                b.mapStatusIcon.imageTintList = ColorStateList.valueOf(primaryColor)
            }

            BaseService.State.Stopping -> {
                b.mapStatusIcon.setImageResource(R.drawable.ic_baseline_security_24)
                b.mapStatusText.setText(R.string.stopping)
                val textColor = ctx.getColorAttr(android.R.attr.textColorPrimary)
                b.mapStatusText.setTextColor(textColor)
                b.mapStatusIcon.imageTintList = ColorStateList.valueOf(textColor)
            }

            else -> {
                b.mapStatusIcon.setImageResource(R.drawable.ic_baseline_security_24)
                val unprotectedIpv4 = loc?.takeIf { !it.connected }?.ip
                    ?.takeIf { UpnpPortMapper.isValidIpv4(it) }
                b.mapStatusText.text = if (unprotectedIpv4 != null) {
                    "${getString(R.string.home_unprotected)} • $unprotectedIpv4"
                } else {
                    getString(R.string.home_unprotected)
                }
                val textColor = ctx.getColorAttr(android.R.attr.textColorPrimary)
                b.mapStatusText.setTextColor(textColor)
                b.mapStatusIcon.imageTintList = ColorStateList.valueOf(primaryColor)
            }
        }
    }

    fun updateState(state: BaseService.State) {
        val b = _binding ?: return
        val ctx = context ?: return
        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
        val isHost = isSelectedHost()

        b.worldMap.setProtectedState(state == BaseService.State.Connected)
        updateStatusPill(state)

        when (state) {
            BaseService.State.Connected -> {
                b.btnConnect.setText(if (isHost) R.string.home_stop_hosting else R.string.home_disconnect)
                b.btnConnect.isEnabled = true
                b.btnConnect.backgroundTintList = ColorStateList.valueOf(primaryColor)
                b.speedRow.isVisible = true
                b.btnTestPing.isVisible = !isHost
                b.btnTestPing.setText(R.string.home_test_ping)
                val expectedProxyGeo = !isHost
                if (lastFetchedConnectedState != expectedProxyGeo) {
                    fetchIpLocation(force = true, delayMs = 700L)
                }
            }

            BaseService.State.Connecting -> {
                b.btnConnect.setText(if (isHost) R.string.home_starting_host else R.string.connecting)
                b.btnConnect.isEnabled = true
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
            }

            BaseService.State.Stopping -> {
                b.btnConnect.setText(R.string.stopping)
                b.btnConnect.isEnabled = false
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
            }

            else -> {
                b.btnConnect.setText(if (isHost) R.string.home_host else R.string.connect)
                b.btnConnect.isEnabled = true
                b.btnConnect.backgroundTintList = ColorStateList.valueOf(primaryColor)
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
                b.homeTxSpeed.text = "▲ 0 B/s"
                b.homeDataUsed.text = "0 B"
                b.homeRxSpeed.text = "▼ 0 B/s"
                if (lastFetchedConnectedState != false) {
                    fetchIpLocation(force = true, delayMs = 500L)
                }
            }
        }
        updateSelectedCard()
    }

    private fun fetchIpLocation(force: Boolean, delayMs: Long) {
        val currentlyConnected = DataStore.serviceState.connected && !isSelectedHost()
        if (!force && lastLocation != null && lastLocation?.connected == currentlyConnected) {
            lastFetchedConnectedState = currentlyConnected
            return
        }
        geoJob?.cancel()
        geoJob = runOnIoDispatcher {
            if (delayMs > 0L) delay(delayMs)
            val useProxy = DataStore.serviceState.connected && !isSelectedHost()
            val loc = queryIpLocation(useProxy) ?: return@runOnIoDispatcher
            lastLocation = loc
            lastFetchedConnectedState = useProxy
            onMainDispatcher {
                val b = _binding ?: return@onMainDispatcher
                if (!loc.lat.isNaN() && !loc.lon.isNaN()) {
                    b.worldMap.updateLocation(
                        loc.lat, loc.lon, loc.countryCode, loc.displayPlace(), useProxy
                    )
                }
                updateStatusPill(DataStore.serviceState)
                updateSelectedCard()
            }
        }
    }

    private fun queryIpLocation(useProxy: Boolean): IpLocation? {
        val client = try {
            Libcore.newHttpClient().apply {
                modernTLS()
                if (useProxy) {
                    trySocks5(DataStore.mixedPort)
                }
            }
        } catch (_: Exception) {
            return null
        }

        try {
            // Strictly resolve IPv4 first so UI never displays IPv6
            var ipv4: String? = null
            for (v4Endpoint in listOf(
                "https://api.ipify.org",
                "https://ipv4.icanhazip.com",
                "https://v4.ident.me"
            )) {
                val candidate = runCatching {
                    val resp = client.newRequest().apply {
                        setURL(v4Endpoint)
                        setUserAgent("NierVpn")
                    }.execute()
                    Util.getStringBox(resp.contentString).trim()
                }.getOrNull()
                if (!candidate.isNullOrBlank() && UpnpPortMapper.isValidIpv4(candidate)) {
                    ipv4 = candidate
                    break
                }
            }

            // Endpoint 1: ipwho.is (HTTPS, no key)
            runCatching {
                val resp = client.newRequest().apply {
                    setURL(if (ipv4 != null) "https://ipwho.is/$ipv4" else "https://ipwho.is/")
                    setUserAgent("NierVpn")
                }.execute()
                val obj = JSONObject(Util.getStringBox(resp.contentString))
                if (obj.optBoolean("success", false)) {
                    val lat = obj.optDouble("latitude", Double.NaN)
                    val lon = obj.optDouble("longitude", Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) {
                        val safeIp = ipv4 ?: obj.optString("ip", "")
                            .takeIf { UpnpPortMapper.isValidIpv4(it) }.orEmpty()
                        return IpLocation(
                            ip = safeIp,
                            city = obj.optString("city", ""),
                            country = obj.optString("country", ""),
                            countryCode = obj.optString("country_code", ""),
                            lat = lat,
                            lon = lon,
                            connected = useProxy
                        )
                    }
                }
            }

            // Endpoint 2: ipapi.co (HTTPS, no key)
            runCatching {
                val resp = client.newRequest().apply {
                    setURL(if (ipv4 != null) "https://ipapi.co/$ipv4/json/" else "https://ipapi.co/json/")
                    setUserAgent("NierVpn")
                }.execute()
                val obj = JSONObject(Util.getStringBox(resp.contentString))
                val lat = obj.optDouble("latitude", Double.NaN)
                val lon = obj.optDouble("longitude", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    val safeIp = ipv4 ?: obj.optString("ip", "")
                        .takeIf { UpnpPortMapper.isValidIpv4(it) }.orEmpty()
                    return IpLocation(
                        ip = safeIp,
                        city = obj.optString("city", ""),
                        country = obj.optString("country_name", ""),
                        countryCode = obj.optString("country_code", ""),
                        lat = lat,
                        lon = lon,
                        connected = useProxy
                    )
                }
            }

            // Endpoint 3: ip-api.com (fallback)
            runCatching {
                val resp = client.newRequest().apply {
                    setURL(
                        if (ipv4 != null) {
                            "http://ip-api.com/json/$ipv4?fields=status,country,countryCode,city,lat,lon,query"
                        } else {
                            "http://ip-api.com/json/?fields=status,country,countryCode,city,lat,lon,query"
                        }
                    )
                    setUserAgent("NierVpn")
                }.execute()
                val obj = JSONObject(Util.getStringBox(resp.contentString))
                if (obj.optString("status") == "success") {
                    val lat = obj.optDouble("lat", Double.NaN)
                    val lon = obj.optDouble("lon", Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) {
                        val safeIp = ipv4 ?: obj.optString("query", "")
                            .takeIf { UpnpPortMapper.isValidIpv4(it) }.orEmpty()
                        return IpLocation(
                            ip = safeIp,
                            city = obj.optString("city", ""),
                            country = obj.optString("country", ""),
                            countryCode = obj.optString("countryCode", ""),
                            lat = lat,
                            lon = lon,
                            connected = useProxy
                        )
                    }
                }
            }

            if (ipv4 != null) {
                return IpLocation(
                    ip = ipv4,
                    city = "",
                    country = "",
                    countryCode = "",
                    lat = Double.NaN,
                    lon = Double.NaN,
                    connected = useProxy
                )
            }
        } finally {
            runCatching { client.close() }
        }

        return null
    }

    @SuppressLint("SetTextI18n")
    fun updateSpeed(stats: SpeedDisplayData) {
        val b = _binding ?: return
        val ctx = context ?: return
        b.homeTxSpeed.text = "▲ ${
            ctx.getString(R.string.speed, Formatter.formatFileSize(ctx, stats.txRateProxy))
        }"
        b.homeDataUsed.text = Formatter.formatFileSize(ctx, stats.txTotal + stats.rxTotal)
        b.homeRxSpeed.text = "▼ ${
            ctx.getString(R.string.speed, Formatter.formatFileSize(ctx, stats.rxRateProxy))
        }"
    }

    private fun runLivePingTest() {
        val mainActivity = activity as? MainActivity ?: return
        val b = _binding ?: return
        if (!DataStore.serviceState.connected) return
        b.btnTestPing.isEnabled = false
        b.btnTestPing.setText(R.string.connection_test_testing)
        runOnDefaultDispatcher {
            try {
                val elapsed = mainActivity.urlTest()
                onMainDispatcher {
                    val bindingNow = _binding ?: return@onMainDispatcher
                    bindingNow.btnTestPing.isEnabled = true
                    bindingNow.btnTestPing.text = "${elapsed}ms"
                }
            } catch (e: Exception) {
                onMainDispatcher {
                    val bindingNow = _binding ?: return@onMainDispatcher
                    bindingNow.btnTestPing.isEnabled = true
                    bindingNow.btnTestPing.setText(R.string.home_test_ping)
                    snackbar(getString(R.string.connection_test_error, e.readableMessage)).show()
                }
            }
        }
    }

    override suspend fun onAdd(profile: ProxyEntity) = refreshProfiles()
    override suspend fun onUpdated(data: TrafficData) {}
    override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) = refreshProfiles()
    override suspend fun onRemoved(groupId: Long, profileId: Long) = refreshProfiles()

    private inner class LocationAdapter : RecyclerView.Adapter<LocationAdapter.Holder>() {

        inner class Holder(val itemBinding: LayoutHomeProfileItemBinding) :
            RecyclerView.ViewHolder(itemBinding.root) {

            fun bind(entity: ProxyEntity) {
                val isSelected = entity.id == DataStore.selectedProxy
                val isHost = entity.isHostNode()
                val isChain = entity.type == ProxyEntity.TYPE_CHAIN
                val ctx = itemBinding.root.context
                itemBinding.locationName.text = entity.displayName()
                itemBinding.locationIcon.setImageResource(
                    when {
                        isHost -> R.drawable.ic_hardware_router
                        isChain -> R.drawable.ic_baseline_shuffle_24
                        else -> R.drawable.baseline_public_24
                    }
                )
                itemBinding.locationIcon.imageTintList = ColorStateList.valueOf(
                    ctx.getColorAttr(if (isHost || isChain) R.attr.colorPrimary else R.attr.primaryOrTextSecondary)
                )
                val chainSummary = if (entity.type == ProxyEntity.TYPE_CHAIN) {
                    entity.chainRouteSummary(allProfilesMap)
                } else {
                    null
                }
                itemBinding.locationSubtitle.text = when {
                    !chainSummary.isNullOrBlank() -> "${entity.displayType()} • $chainSummary"
                    DataStore.alwaysShowAddress -> "${entity.displayType()} • ${entity.displayAddress()}"
                    else -> entity.displayType()
                }
                itemBinding.locationSelected.isVisible = isSelected
                if (entity.status == 1 && entity.ping > 0) {
                    itemBinding.locationPing.isVisible = true
                    itemBinding.locationPing.text = "${entity.ping}ms"
                } else {
                    itemBinding.locationPing.isVisible = false
                }

                if (isSelected) {
                    itemBinding.locationCard.strokeWidth =
                        (ctx.resources.displayMetrics.density * 1.5f).toInt()
                    itemBinding.locationCard.strokeColor = ctx.getColorAttr(R.attr.colorPrimary)
                } else {
                    itemBinding.locationCard.strokeWidth = 0
                }

                itemBinding.locationCard.setOnClickListener {
                    val old = DataStore.selectedProxy
                    if (old != entity.id) {
                        DataStore.selectedProxy = entity.id
                        updateSelectedCard()
                        updateState(DataStore.serviceState)
                        if (locationsExpanded) {
                            setLocationsExpanded(false)
                        } else {
                            updateVisibleLocations()
                        }
                        runOnDefaultDispatcher {
                            ProfileManager.postUpdate(old, true)
                            ProfileManager.postUpdate(entity.id, true)
                        }
                        if (DataStore.serviceState.canStop) {
                            SagerNet.reloadService()
                            lastFetchedConnectedState = null
                        }
                    } else if (profiles.size > 1) {
                        setLocationsExpanded(!locationsExpanded)
                    }
                }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val b = LayoutHomeProfileItemBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return Holder(b)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(visibleProfiles[position])
        }

        override fun getItemCount(): Int = visibleProfiles.size
    }
}
