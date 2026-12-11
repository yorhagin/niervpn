package io.nekohasekai.sagernet.ui.profile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.component1
import androidx.activity.result.component2
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.databinding.LayoutAddEntityBinding
import io.nekohasekai.sagernet.databinding.LayoutChainHopBinding
import io.nekohasekai.sagernet.fmt.internal.ChainBean
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.ui.ProfileSelectActivity

class ChainSettingsActivity : ProfileSettingsActivity<ChainBean>(R.layout.layout_chain_settings) {

    override fun createEntity() = ChainBean()

    val proxyList = ArrayList<ProxyEntity>()

    override fun ChainBean.init() {
        DataStore.profileName = name
        DataStore.serverProtocol = proxies.joinToString(",")
    }

    override fun ChainBean.serialize() {
        name = DataStore.profileName
        proxies = proxyList.map { it.id }
        initializeDefaultValues()
    }

    override fun PreferenceFragmentCompat.createPreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        addPreferencesFromResource(R.xml.name_preferences)
    }

    lateinit var configurationList: RecyclerView
    lateinit var configurationAdapter: ProxiesAdapter
    lateinit var layoutManager: LinearLayoutManager
    private lateinit var chainRouteBanner: LinearLayout
    private lateinit var chainRouteSummary: TextView
    private lateinit var chainHopCount: TextView

    @SuppressLint("InlinedApi")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar!!.setTitle(R.string.chain_settings)
        chainRouteBanner = findViewById(R.id.chain_route_banner)
        chainRouteSummary = findViewById(R.id.chain_route_summary)
        chainHopCount = findViewById(R.id.chain_hop_count)
        configurationList = findViewById(R.id.configuration_list)
        layoutManager = FixedLinearLayoutManager(configurationList)
        configurationList.layoutManager = layoutManager
        configurationAdapter = ProxiesAdapter()
        configurationList.adapter = configurationAdapter

        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.START
        ) {
            override fun getSwipeDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ) = if (viewHolder is ProfileHolder) {
                super.getSwipeDirs(recyclerView, viewHolder)
            } else 0

            override fun getDragDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ) = if (viewHolder is ProfileHolder) {
                super.getDragDirs(recyclerView, viewHolder)
            } else 0

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                return if (target !is ProfileHolder) false else {
                    configurationAdapter.move(
                        viewHolder.bindingAdapterPosition, target.bindingAdapterPosition
                    )
                    true
                }
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                configurationAdapter.remove(viewHolder.bindingAdapterPosition)
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ) {
                super.clearView(recyclerView, viewHolder)
                if (proxyList.isNotEmpty()) {
                    configurationAdapter.notifyItemRangeChanged(0, proxyList.size)
                }
                updateChainSummary()
            }

        }).attachToRecyclerView(configurationList)
    }

    private fun updateChainSummary() {
        if (!::chainRouteBanner.isInitialized) return
        if (proxyList.isEmpty()) {
            chainRouteBanner.isVisible = false
            return
        }
        chainRouteBanner.isVisible = true
        chainRouteSummary.text = when (proxyList.size) {
            1 -> "${proxyList.first().displayName()}  (${getString(R.string.chain_hop_first)})"
            else -> "${proxyList.first().displayName()} → ${proxyList.last().displayName()}"
        }
        chainHopCount.text = "${proxyList.size} ${if (proxyList.size == 1) "hop" else "hops"}"
    }

    override fun PreferenceFragmentCompat.viewCreated(view: View, savedInstanceState: Bundle?) {
        view.rootView.findViewById<RecyclerView>(R.id.recycler_view).apply {
            (layoutParams ?: LinearLayout.LayoutParams(-1, -2)).apply {
                height = -2
                layoutParams = this
            }
        }

        runOnDefaultDispatcher {
            configurationAdapter.reload()
        }
    }

    inner class ProxiesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        suspend fun reload() {
            val idList = DataStore.serverProtocol.split(",")
                .mapNotNull { it.takeIf { it.isNotBlank() }?.toLong() }
            if (idList.isNotEmpty()) {
                val profiles = ProfileManager.getProfiles(idList).associateBy { it.id }
                for (id in idList) {
                    proxyList.add(profiles[id] ?: continue)
                }
            }
            onMainDispatcher {
                notifyDataSetChanged()
                updateChainSummary()
            }
        }

        fun move(from: Int, to: Int) {
            if (from !in proxyList.indices || to !in proxyList.indices) return
            val toMove = proxyList[to]
            proxyList[to] = proxyList[from]
            proxyList[from] = toMove
            notifyItemMoved(from, to)
            DataStore.dirty = true
            updateChainSummary()
        }

        fun remove(index: Int) {
            if (index !in proxyList.indices) return
            proxyList.removeAt(index)
            notifyItemRemoved(index)
            if (proxyList.isNotEmpty()) {
                notifyItemRangeChanged(0, proxyList.size)
            }
            DataStore.dirty = true
            updateChainSummary()
        }

        override fun getItemId(position: Int): Long {
            return if (position == proxyList.size) -1L else proxyList[position].id
        }

        override fun getItemViewType(position: Int): Int {
            return if (position == proxyList.size) 1 else 0
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return if (viewType == 1) {
                AddHolder(LayoutAddEntityBinding.inflate(layoutInflater, parent, false))
            } else {
                ProfileHolder(LayoutChainHopBinding.inflate(layoutInflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is AddHolder) {
                holder.bind()
            } else if (holder is ProfileHolder) {
                holder.bind(proxyList[position], position, proxyList.size)
            }
        }

        override fun getItemCount(): Int {
            return proxyList.size + 1
        }

    }

    fun testProfileAllowed(profile: ProxyEntity): Boolean {
        if (profile.id == DataStore.editingId) return false

        for (entity in proxyList) {
            if (testProfileContains(entity, profile)) return false
        }

        return true
    }

    fun testProfileContains(profile: ProxyEntity, anotherProfile: ProxyEntity): Boolean {
        if (profile.type != 8 || anotherProfile.type != 8) return false
        if (profile.id == anotherProfile.id) return true
        val proxies = profile.chainBean!!.proxies
        if (proxies.contains(anotherProfile.id)) return true
        if (proxies.isNotEmpty()) {
            for (entity in ProfileManager.getProfiles(proxies)) {
                if (testProfileContains(entity, anotherProfile)) {
                    return true
                }
            }
        }
        return false
    }

    var replacing = -1

    val selectProfileForAdd =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { (resultCode, data) ->
            if (resultCode == Activity.RESULT_OK) runOnDefaultDispatcher {
                DataStore.dirty = true

                val profile = ProfileManager.getProfile(
                    data!!.getLongExtra(
                        ProfileSelectActivity.EXTRA_PROFILE_ID, 0
                    )
                )!!

                if (!testProfileAllowed(profile)) {
                    onMainDispatcher {
                        MaterialAlertDialogBuilder(this@ChainSettingsActivity).setTitle(R.string.circular_reference)
                            .setMessage(R.string.circular_reference_sum)
                            .setPositiveButton(android.R.string.ok, null).show()
                    }
                } else {
                    configurationList.post {
                        if (replacing in proxyList.indices) {
                            proxyList[replacing] = profile
                            configurationAdapter.notifyItemChanged(replacing)
                        } else {
                            proxyList.add(profile)
                            configurationAdapter.notifyItemInserted(proxyList.lastIndex)
                        }
                        if (proxyList.isNotEmpty()) {
                            configurationAdapter.notifyItemRangeChanged(0, proxyList.size)
                        }
                        updateChainSummary()
                    }
                }
            }
        }

    inner class AddHolder(val binding: LayoutAddEntityBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind() {
            binding.root.setOnClickListener {
                replacing = -1
                selectProfileForAdd.launch(
                    Intent(
                        this@ChainSettingsActivity, ProfileSelectActivity::class.java
                    )
                )
            }
        }
    }

    inner class ProfileHolder(val binding: LayoutChainHopBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(proxyEntity: ProxyEntity, hopIndex: Int, totalCount: Int) {
            val ctx = itemView.context
            val dp = ctx.resources.displayMetrics.density
            val primaryColor = ctx.getColorAttr(R.attr.colorPrimary)
            val surfaceColor = ctx.getColorAttr(R.attr.colorSurface)
            val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
            val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)
            val isFirstOrLast = hopIndex == 0 || hopIndex == totalCount - 1

            binding.hopLineTop.visibility = if (hopIndex > 0) View.VISIBLE else View.INVISIBLE
            binding.hopLineBottom.visibility = if (hopIndex < totalCount - 1) View.VISIBLE else View.INVISIBLE

            binding.hopNumber.text = "${hopIndex + 1}"
            binding.hopNumber.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (isFirstOrLast) {
                    setColor(primaryColor)
                } else {
                    setColor(surfaceColor)
                    setStroke((1.5f * dp).toInt().coerceAtLeast(1), primaryColor)
                }
            }
            binding.hopNumber.setTextColor(
                if (isFirstOrLast) Color.WHITE else textPrimary
            )

            binding.hopName.text = proxyEntity.displayName()
            val roleLabel = when {
                hopIndex == 0 -> getString(R.string.chain_hop_first)
                hopIndex == totalCount - 1 -> getString(R.string.chain_hop_last)
                else -> getString(R.string.chain_hop_middle)
            }
            binding.hopMeta.text = "${proxyEntity.displayType()} • $roleLabel"
            binding.hopMeta.setTextColor(if (isFirstOrLast) primaryColor else textSecondary)

            binding.hopEdit.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos !in proxyList.indices) return@setOnClickListener
                replacing = pos
                selectProfileForAdd.launch(Intent(
                    this@ChainSettingsActivity, ProfileSelectActivity::class.java
                ).apply {
                    putExtra(ProfileSelectActivity.EXTRA_SELECTED, proxyEntity)
                })
            }

            binding.hopRemove.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos in proxyList.indices) {
                    configurationAdapter.remove(pos)
                }
            }
        }
    }
}
