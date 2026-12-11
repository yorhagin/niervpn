package moe.matsuri.nb4a.proxy.host

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutHostNodeBinding
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.ui.ModernSheetMenu

class HostNodeSettingsActivity : ThemedActivity() {

    private lateinit var binding: LayoutHostNodeBinding
    private var editingId: Long = 0L
    private var editingEntity: ProxyEntity? = null
    private var selectedProtocol: String = HostNodeConfig.PROTO_WIREGUARD
    private var lanIp: String = "127.0.0.1"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutHostNodeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.host_node_title)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
        }

        editingId = intent.getLongExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, 0L)

        binding.protocolPicker.setOnClickListener {
            showProtocolSheet()
        }

        binding.btnGenerateWgKey.setOnClickListener {
            binding.inputWgPrivateKey.setText(HostNodeConfig.generateWireGuardPrivateKey())
        }

        binding.btnSaveNode.setOnClickListener {
            saveNode()
        }

        runOnDefaultDispatcher {
            lanIp = HostNodeConfig.getDeviceLanIp()
            val entity = if (editingId != 0L) SagerDatabase.proxyDao.getById(editingId) else null
            editingEntity = entity
            val existingBean = entity?.configBean
            val existingSpec = existingBean?.let { HostNodeConfig.parseSpec(it) }

            onMainDispatcher {
                binding.lanIpText.text = getString(R.string.host_local_ip, lanIp)
                binding.lanIpBanner.setOnClickListener {
                    val spec = buildSpecFromInputs()
                    val info = HostNodeConfig.buildShareHint(spec, lanIp)
                    val ok = SagerNet.trySetPrimaryClip(info)
                    Toast.makeText(
                        this@HostNodeSettingsActivity,
                        if (ok) R.string.action_export_msg else R.string.action_export_err,
                        Toast.LENGTH_SHORT
                    ).show()
                }

                if (existingBean != null && existingSpec != null) {
                    binding.inputName.setText(existingBean.name)
                    applySpecToInputs(existingSpec)
                } else {
                    val defaultSpec = HostNodeConfig.HostNodeSpec(
                        protocol = HostNodeConfig.PROTO_WIREGUARD,
                        port = 51820,
                        wgPrivateKey = HostNodeConfig.generateWireGuardPrivateKey()
                    )
                    applySpecToInputs(defaultSpec)
                }
            }
        }
    }

    private fun applySpecToInputs(spec: HostNodeConfig.HostNodeSpec) {
        selectedProtocol = spec.protocol
        binding.inputListenAddress.setText(spec.listen)
        binding.inputListenPort.setText(spec.port.toString())
        binding.inputUsername.setText(spec.username)
        binding.inputPassword.setText(spec.password)
        binding.inputWgPrivateKey.setText(
            spec.wgPrivateKey.ifBlank { HostNodeConfig.generateWireGuardPrivateKey() }
        )
        binding.inputWgLocalAddress.setText(spec.wgLocalAddress)
        binding.inputWgMtu.setText(spec.wgMtu.toString())
        binding.inputWgPeerPublicKey.setText(spec.wgPeerPublicKey)
        binding.inputWgPeerAllowedIps.setText(spec.wgPeerAllowedIps)
        binding.inputForwardHost.setText(spec.forwardHost)
        binding.inputForwardPort.setText(spec.forwardPort.toString())
        updateProtocolVisibility()
    }

    private fun updateProtocolVisibility() {
        val label = HostNodeConfig.protocols.firstOrNull { it.first == selectedProtocol }?.second
            ?: selectedProtocol
        binding.selectedProtocolText.text = label

        val isWg = selectedProtocol == HostNodeConfig.PROTO_WIREGUARD
        val isDirect = selectedProtocol == HostNodeConfig.PROTO_DIRECT
        val isAuth = selectedProtocol in listOf(
            HostNodeConfig.PROTO_MIXED,
            HostNodeConfig.PROTO_SOCKS,
            HostNodeConfig.PROTO_HTTP
        )

        binding.layoutListenAddress.isVisible = !isWg
        binding.sectionWireguard.isVisible = isWg
        binding.sectionAuth.isVisible = isAuth
        binding.sectionDirect.isVisible = isDirect
    }

    private fun showProtocolSheet() {
        val sheet = ModernSheetMenu(this, getString(R.string.host_protocol))
        for ((protoId, protoName) in HostNodeConfig.protocols) {
            sheet.addAction(
                label = protoName,
                checked = protoId == selectedProtocol
            ) {
                if (selectedProtocol != protoId) {
                    val prevPort = binding.inputListenPort.text?.toString()?.toIntOrNull()
                    selectedProtocol = protoId
                    if (protoId == HostNodeConfig.PROTO_WIREGUARD && (prevPort == null || prevPort == 10808)) {
                        binding.inputListenPort.setText("51820")
                    } else if (protoId != HostNodeConfig.PROTO_WIREGUARD && (prevPort == null || prevPort == 51820)) {
                        binding.inputListenPort.setText("10808")
                    }
                    updateProtocolVisibility()
                }
            }
        }
        sheet.show()
    }

    private fun buildSpecFromInputs(): HostNodeConfig.HostNodeSpec {
        val defaultPort = if (selectedProtocol == HostNodeConfig.PROTO_WIREGUARD) 51820 else 10808
        val port = binding.inputListenPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: defaultPort
        val wgMtu = binding.inputWgMtu.text?.toString()?.toIntOrNull()?.coerceIn(576, 9000) ?: 1408
        val forwardPort = binding.inputForwardPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: 80

        return HostNodeConfig.HostNodeSpec(
            protocol = selectedProtocol,
            listen = binding.inputListenAddress.text?.toString()?.trim().orEmpty().ifBlank { "0.0.0.0" },
            port = port,
            username = binding.inputUsername.text?.toString()?.trim().orEmpty(),
            password = binding.inputPassword.text?.toString()?.trim().orEmpty(),
            wgPrivateKey = binding.inputWgPrivateKey.text?.toString()?.trim().orEmpty(),
            wgLocalAddress = binding.inputWgLocalAddress.text?.toString()?.trim().orEmpty()
                .ifBlank { "10.0.0.1/24" },
            wgMtu = wgMtu,
            wgPeerPublicKey = binding.inputWgPeerPublicKey.text?.toString()?.trim().orEmpty(),
            wgPeerAllowedIps = binding.inputWgPeerAllowedIps.text?.toString()?.trim().orEmpty()
                .ifBlank { "10.0.0.2/32" },
            forwardHost = binding.inputForwardHost.text?.toString()?.trim().orEmpty(),
            forwardPort = forwardPort
        )
    }

    private fun saveNode() {
        val spec = buildSpecFromInputs()
        if (spec.protocol == HostNodeConfig.PROTO_WIREGUARD && spec.wgPrivateKey.isBlank()) {
            Toast.makeText(this, "Private Key is required for WireGuard Node", Toast.LENGTH_SHORT).show()
            return
        }
        if (spec.protocol == HostNodeConfig.PROTO_DIRECT && spec.forwardHost.isBlank()) {
            Toast.makeText(this, "Target Host is required for Direct Relay", Toast.LENGTH_SHORT).show()
            return
        }

        val name = binding.inputName.text?.toString()?.trim().orEmpty()
            .ifBlank { "${HostNodeConfig.displayType(spec)} (${spec.port})" }
        val singConfig = HostNodeConfig.buildSingBoxConfig(spec)
        val metaJson = HostNodeConfig.toMetaJson(spec)

        runOnDefaultDispatcher {
            val existing = editingEntity
            if (existing != null) {
                if (existing.id == DataStore.selectedProxy && DataStore.serviceState.started) {
                    SagerNet.stopService()
                }
                val bean = (existing.configBean ?: ConfigBean()).apply {
                    type = 0
                    this.name = name
                    this.config = singConfig
                    this.customOutboundJson = metaJson
                }
                existing.putBean(bean)
                ProfileManager.updateProfile(existing)
            } else {
                val bean = ConfigBean().apply {
                    type = 0
                    this.name = name
                    this.config = singConfig
                    this.customOutboundJson = metaJson
                }
                ProfileManager.createProfile(DataStore.selectedGroupForImport(), bean)
            }
            onMainDispatcher {
                finish()
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.profile_config_menu, menu)
        menu.findItem(R.id.action_delete)?.isVisible = editingId != 0L
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            R.id.action_apply -> {
                saveNode()
                true
            }

            R.id.action_delete -> {
                val entity = editingEntity ?: return true
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.delete_confirm_prompt)
                    .setPositiveButton(R.string.yes) { _, _ ->
                        runOnDefaultDispatcher {
                            ProfileManager.deleteProfile(entity.groupId, entity.id)
                            onMainDispatcher { finish() }
                        }
                    }
                    .setNegativeButton(R.string.no, null)
                    .show()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }
}
