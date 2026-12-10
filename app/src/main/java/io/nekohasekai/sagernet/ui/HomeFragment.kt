package io.nekohasekai.sagernet.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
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
import io.nekohasekai.sagernet.ktx.snackbar

class HomeFragment : ToolbarFragment(R.layout.layout_home), ProfileManager.Listener {

    private var _binding: LayoutHomeBinding? = null
    private val binding get() = _binding!!

    private val locationAdapter = LocationAdapter()
    private var profiles: List<ProxyEntity> = emptyList()
    private var pulseAnimator: ObjectAnimator? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = LayoutHomeBinding.bind(view)

        toolbar.setTitle(R.string.app_name)

        binding.locationsList.layoutManager = LinearLayoutManager(requireContext())
        binding.locationsList.adapter = locationAdapter

        binding.btnConnect.setOnClickListener {
            val mainActivity = activity as? MainActivity ?: return@setOnClickListener
            if (!DataStore.serviceState.canStop && DataStore.selectedProxy == 0L && profiles.isNotEmpty()) {
                DataStore.selectedProxy = profiles[0].id
                updateSelectedCard()
                locationAdapter.notifyDataSetChanged()
            }
            if (!DataStore.serviceState.canStop && DataStore.selectedProxy == 0L) {
                mainActivity.displayFragmentWithId(R.id.nav_configuration)
                return@setOnClickListener
            }
            mainActivity.toggleService()
        }

        val openProfiles: (View) -> Unit = {
            (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_configuration)
        }
        binding.btnAddProfile.setOnClickListener(openProfiles)
        binding.btnEmptyAdd.setOnClickListener(openProfiles)

        binding.btnTestPing.setOnClickListener {
            runLivePingTest()
        }

        ProfileManager.addListener(this)
        refreshProfiles()
        updateState(DataStore.serviceState)
    }

    override fun onResume() {
        super.onResume()
        refreshProfiles()
        updateState(DataStore.serviceState)
    }

    override fun onDestroyView() {
        ProfileManager.removeListener(this)
        stopPulse()
        _binding = null
        super.onDestroyView()
    }

    fun refreshProfiles() {
        runOnDefaultDispatcher {
            val groupId = DataStore.currentGroupId()
            val list = SagerDatabase.proxyDao.getByGroup(groupId)
            val all = if (list.isNotEmpty()) list else SagerDatabase.proxyDao.getAll()
            if (DataStore.selectedProxy == 0L && all.isNotEmpty()) {
                DataStore.selectedProxy = all[0].id
            }
            onMainDispatcher {
                if (_binding == null) return@onMainDispatcher
                profiles = all
                binding.emptyProfilesCard.isVisible = profiles.isEmpty()
                binding.locationsList.isVisible = profiles.isNotEmpty()
                updateSelectedCard()
                locationAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun updateSelectedCard() {
        val b = _binding ?: return
        val selected = profiles.find { it.id == DataStore.selectedProxy } ?: profiles.firstOrNull()
        if (selected != null) {
            b.selectedProfileName.text = selected.displayName()
            val addr = if (DataStore.alwaysShowAddress) {
                "${selected.displayType()} • ${selected.displayAddress()}"
            } else {
                selected.displayType()
            }
            b.selectedProfileDetail.text = addr
        } else {
            b.selectedProfileName.setText(R.string.home_select_server)
            b.selectedProfileDetail.setText(R.string.home_no_profiles)
        }
    }

    fun updateState(state: BaseService.State) {
        val b = _binding ?: return
        val ctx = context ?: return
        val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)

        when (state) {
            BaseService.State.Connected -> {
                b.mapStatusText.setText(R.string.home_protected)
                b.mapStatusText.setTextColor(primaryColor)
                b.worldMap.alpha = 0.36f
                b.mapBackdrop.alpha = 0.14f
                b.btnConnect.setText(R.string.home_disconnect)
                b.btnConnect.isEnabled = true
                b.btnConnect.backgroundTintList = ColorStateList.valueOf(primaryColor)
                b.speedRow.isVisible = true
                b.btnTestPing.isVisible = true
                b.btnTestPing.setText(R.string.home_test_ping)
                startPulse()
            }

            BaseService.State.Connecting -> {
                b.mapStatusText.setText(R.string.connecting)
                b.mapStatusText.setTextColor(primaryColor)
                b.worldMap.alpha = 0.28f
                b.mapBackdrop.alpha = 0.10f
                b.btnConnect.setText(R.string.connecting)
                b.btnConnect.isEnabled = true
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
                startPulse()
            }

            BaseService.State.Stopping -> {
                b.mapStatusText.setText(R.string.stopping)
                b.btnConnect.setText(R.string.stopping)
                b.btnConnect.isEnabled = false
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
                stopPulse()
            }

            else -> {
                b.mapStatusText.setText(R.string.home_unprotected)
                b.mapStatusText.setTextColor(ctx.getColorAttr(android.R.attr.textColorPrimary))
                b.worldMap.alpha = 0.22f
                b.mapBackdrop.alpha = 0.08f
                b.btnConnect.setText(R.string.connect)
                b.btnConnect.isEnabled = true
                b.btnConnect.backgroundTintList = ColorStateList.valueOf(primaryColor)
                b.speedRow.isVisible = false
                b.btnTestPing.isVisible = false
                b.homeTxSpeed.text = "▲ 0 B/s"
                b.homeRxSpeed.text = "▼ 0 B/s"
                stopPulse()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    fun updateSpeed(stats: SpeedDisplayData) {
        val b = _binding ?: return
        val ctx = context ?: return
        b.homeTxSpeed.text = "▲ ${
            ctx.getString(R.string.speed, Formatter.formatFileSize(ctx, stats.txRateProxy))
        }"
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

    private fun startPulse() {
        val b = _binding ?: return
        if (pulseAnimator?.isRunning == true) return
        b.mapPulseRing.isVisible = true
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            b.mapPulseRing,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.8f, 1.9f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.8f, 1.9f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.45f, 0.0f)
        ).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        _binding?.mapPulseRing?.apply {
            scaleX = 1f
            scaleY = 1f
            alpha = 0.18f
        }
    }

    override suspend fun onAdd(profile: ProxyEntity) = refreshProfiles()
    override suspend fun onUpdated(data: io.nekohasekai.sagernet.aidl.TrafficData) {}
    override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) = refreshProfiles()
    override suspend fun onRemoved(groupId: Long, profileId: Long) = refreshProfiles()

    private inner class LocationAdapter : RecyclerView.Adapter<LocationAdapter.Holder>() {

        inner class Holder(val itemBinding: LayoutHomeProfileItemBinding) :
            RecyclerView.ViewHolder(itemBinding.root) {

            fun bind(entity: ProxyEntity) {
                val isSelected = entity.id == DataStore.selectedProxy
                itemBinding.locationName.text = entity.displayName()
                itemBinding.locationSubtitle.text = if (DataStore.alwaysShowAddress) {
                    "${entity.displayType()} • ${entity.displayAddress()}"
                } else {
                    entity.displayType()
                }
                itemBinding.locationSelected.isVisible = isSelected
                if (entity.status == 1 && entity.ping > 0) {
                    itemBinding.locationPing.isVisible = true
                    itemBinding.locationPing.text = "${entity.ping}ms"
                } else {
                    itemBinding.locationPing.isVisible = false
                }

                val ctx = itemBinding.root.context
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
                        notifyDataSetChanged()
                        runOnDefaultDispatcher {
                            ProfileManager.postUpdate(old, true)
                            ProfileManager.postUpdate(entity.id, true)
                        }
                        if (DataStore.serviceState.canStop) {
                            SagerNet.reloadService()
                        }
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
            holder.bind(profiles[position])
        }

        override fun getItemCount(): Int = profiles.size
    }
}
