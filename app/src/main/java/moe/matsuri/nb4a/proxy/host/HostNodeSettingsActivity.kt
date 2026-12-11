package moe.matsuri.nb4a.proxy.host

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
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
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import moe.matsuri.nb4a.proxy.config.ConfigBean

class HostNodeSettingsActivity : ThemedActivity() {

    companion object {
        const val EXTRA_HOST_PROTOCOL = "host_protocol"
    }

    private lateinit var binding: LayoutHostNodeBinding
    private var editingId: Long = 0L
    private var editingEntity: ProxyEntity? = null
    private var selectedProtocol: String = HostNodeConfig.PROTO_TAILSCALE
    private var lanIp: String = "127.0.0.1"
    private var publicIp: String? = null
    private var detectedTailscaleIp: String? = null
    private var cachedWgClientPrivateKey: String = ""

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
        val requestedProtocol = intent.getStringExtra(EXTRA_HOST_PROTOCOL)
            ?.takeIf { it.isNotBlank() }
            ?: HostNodeConfig.PROTO_TAILSCALE

        binding.chipProtoWg.setOnClickListener { selectDirectProtocol(HostNodeConfig.PROTO_WIREGUARD) }
        binding.chipProtoMixed.setOnClickListener { selectDirectProtocol(HostNodeConfig.PROTO_MIXED) }
        binding.chipProtoSocks.setOnClickListener { selectDirectProtocol(HostNodeConfig.PROTO_SOCKS) }
        binding.chipProtoHttp.setOnClickListener { selectDirectProtocol(HostNodeConfig.PROTO_HTTP) }
        binding.chipProtoDirect.setOnClickListener { selectDirectProtocol(HostNodeConfig.PROTO_DIRECT) }

        binding.inputTsHostname.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshDetectedTailscaleIp()
            }
        })

        binding.inputWgPrivateKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshDerivedWgPublicKey()
            }
        })

        binding.btnGenerateWgKey.setOnClickListener {
            binding.inputWgPrivateKey.setText(HostNodeConfig.generateWireGuardPrivateKey())
        }

        binding.inputWgPublicKey.setOnClickListener {
            val pub = binding.inputWgPublicKey.text?.toString().orEmpty()
            if (pub.isNotBlank()) {
                val ok = SagerNet.trySetPrimaryClip(pub)
                Toast.makeText(
                    this,
                    if (ok) R.string.action_export_msg else R.string.action_export_err,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnGenerateClientWgKey.setOnClickListener {
            val (clientPriv, clientPub) = Curve25519.generateKeyPair()
            cachedWgClientPrivateKey = clientPriv
            binding.inputWgPeerPublicKey.setText(clientPub)
            Toast.makeText(
                this,
                "Generated client keypair. Tap Show Client Config to pair peer.",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnTestUpnp.setOnClickListener {
            val spec = buildSpecFromInputs()
            val proto = if (spec.protocol == HostNodeConfig.PROTO_WIREGUARD) "UDP" else "TCP"
            binding.btnTestUpnp.isEnabled = false
            binding.btnTestUpnp.setText(R.string.host_upnp_testing)
            runOnIoDispatcher {
                val result = UpnpPortMapper.mapPort(
                    localIp = lanIp,
                    port = spec.port,
                    protocol = proto,
                    description = "NierVpn Test"
                )
                onMainDispatcher {
                    binding.btnTestUpnp.isEnabled = true
                    binding.btnTestUpnp.setText(R.string.host_upnp_test)
                    Toast.makeText(this@HostNodeSettingsActivity, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnShowClientConfig.setOnClickListener {
            refreshDetectedTailscaleIp()
            val spec = buildSpecFromInputs()
            val payload = buildSharePayload()
            val bestHostIp = publicIp?.takeIf { it.isNotBlank() } ?: lanIp
            val title = binding.inputName.text?.toString()?.trim().orEmpty()
                .ifBlank { HostNodeConfig.displayType(spec) }
            val qrPayload = HostNodeConfig.buildClientQrPayload(spec, bestHostIp, title)
            val subtitle = if (spec.protocol == HostNodeConfig.PROTO_TAILSCALE) {
                val tsIp = detectedTailscaleIp
                if (!tsIp.isNullOrBlank()) {
                    "$title • Tailscale ($tsIp)"
                } else {
                    "$title • Tailscale (${spec.tsHostname}) — start Host first to embed IP"
                }
            } else {
                "$title • ${HostNodeConfig.displayType(spec)}"
            }
            HostClientConfigSheet.show(
                this,
                getString(R.string.host_client_config_title),
                subtitle,
                payload,
                qrPayload
            )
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
                updateNetworkBanner()
                binding.lanIpBanner.setOnClickListener {
                    val info = buildSharePayload()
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
                        protocol = requestedProtocol,
                        port = if (requestedProtocol == HostNodeConfig.PROTO_WIREGUARD) 51820 else 10808,
                        wgPrivateKey = HostNodeConfig.generateWireGuardPrivateKey(),
                        relayNodeId = HostNodeConfig.generateRandomNodeId()
                    )
                    applySpecToInputs(defaultSpec)
                }
            }

            val fetchedPublic = UpnpPortMapper.fetchPublicIp()
            if (!fetchedPublic.isNullOrBlank()) {
                publicIp = fetchedPublic
                onMainDispatcher {
                    if (!isFinishing && !isDestroyed) {
                        updateNetworkBanner()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            refreshDetectedTailscaleIp()
        }
    }

    private fun refreshDetectedTailscaleIp() {
        val hostname = binding.inputTsHostname.text?.toString()?.trim().orEmpty()
            .ifBlank { "nier-exit-node" }
        detectedTailscaleIp = HostNodeConfig.getHostTailscaleIp(hostname)
        if (selectedProtocol == HostNodeConfig.PROTO_TAILSCALE) {
            updateNetworkBanner()
        }
    }

    private fun updateNetworkBanner() {
        if (selectedProtocol == HostNodeConfig.PROTO_TAILSCALE) {
            val tsIp = detectedTailscaleIp
            binding.lanIpText.text = if (!tsIp.isNullOrBlank()) {
                "Tailscale IP: $tsIp (tap to copy client config)"
            } else {
                "Tailscale IP: start Host first to auto-detect (hostname still works)"
            }
            return
        }
        val pubLabel = publicIp ?: getString(R.string.host_ip_checking)
        binding.lanIpText.text = getString(R.string.host_network_ips, pubLabel, lanIp)
    }

    private fun refreshDerivedWgPublicKey() {
        val priv = binding.inputWgPrivateKey.text?.toString().orEmpty()
        binding.inputWgPublicKey.setText(Curve25519.publicKeyFromPrivateKey(priv).orEmpty())
    }

    private fun buildSharePayload(): String {
        val spec = buildSpecFromInputs()
        val bestHostIp = publicIp?.takeIf { it.isNotBlank() } ?: lanIp
        val title = binding.inputName.text?.toString()?.trim().orEmpty()
            .ifBlank { HostNodeConfig.displayType(spec) }
        return HostNodeConfig.buildClientSharePayload(spec, bestHostIp, title)
    }

    private fun applySpecToInputs(spec: HostNodeConfig.HostNodeSpec) {
        selectedProtocol = spec.protocol
        cachedWgClientPrivateKey = spec.wgClientPrivateKey
        binding.switchUpnp.isChecked = spec.enableUpnp

        binding.inputListenAddress.setText(spec.listen)
        binding.inputListenPort.setText(spec.port.toString())
        binding.inputUsername.setText(spec.username)
        binding.inputPassword.setText(spec.password)

        binding.inputTsHostname.setText(spec.tsHostname.ifBlank { "nier-exit-node" })
        binding.inputTsAuthKey.setText(spec.tsAuthKey)
        binding.inputTsControlUrl.setText(spec.tsControlUrl)
        binding.switchTsEphemeral.isChecked = spec.tsEphemeral

        binding.inputRelayServer.setText(spec.relayServer)
        binding.inputRelayControlPort.setText(spec.relayControlPort.toString())
        binding.inputRelayClientPort.setText(spec.relayClientPort.toString())
        binding.inputRelayToken.setText(spec.relayToken)
        binding.inputRelayNodeId.setText(
            spec.relayNodeId.ifBlank { HostNodeConfig.generateRandomNodeId() }
        )
        binding.switchRelayTls.isChecked = spec.relayUseTls

        binding.inputWgPrivateKey.setText(
            spec.wgPrivateKey.ifBlank { HostNodeConfig.generateWireGuardPrivateKey() }
        )
        binding.inputWgLocalAddress.setText(spec.wgLocalAddress)
        binding.inputWgMtu.setText(spec.wgMtu.toString())
        binding.inputWgPeerPublicKey.setText(spec.wgPeerPublicKey)
        binding.inputWgPeerAllowedIps.setText(spec.wgPeerAllowedIps)
        binding.inputForwardHost.setText(spec.forwardHost)
        binding.inputForwardPort.setText(spec.forwardPort.toString())
        refreshDerivedWgPublicKey()
        refreshDetectedTailscaleIp()
        updateProtocolVisibility()
    }

    private fun selectDirectProtocol(protoId: String) {
        if (selectedProtocol == protoId) return
        val prevPort = binding.inputListenPort.text?.toString()?.toIntOrNull()
        selectedProtocol = protoId
        if (protoId == HostNodeConfig.PROTO_WIREGUARD && (prevPort == null || prevPort == 10808)) {
            binding.inputListenPort.setText("51820")
        } else if (protoId != HostNodeConfig.PROTO_WIREGUARD && (prevPort == null || prevPort == 51820)) {
            binding.inputListenPort.setText("10808")
        }
        updateProtocolVisibility()
    }

    private fun updateProtocolVisibility() {
        val isTailscale = selectedProtocol == HostNodeConfig.PROTO_TAILSCALE
        val isRelay = selectedProtocol == HostNodeConfig.PROTO_RELAY
        val isWg = selectedProtocol == HostNodeConfig.PROTO_WIREGUARD
        val isDirectRelay = selectedProtocol == HostNodeConfig.PROTO_DIRECT
        val isDirectProto = HostNodeConfig.isDirectProtocol(selectedProtocol)
        val isAuth = selectedProtocol in listOf(
            HostNodeConfig.PROTO_RELAY,
            HostNodeConfig.PROTO_MIXED,
            HostNodeConfig.PROTO_SOCKS,
            HostNodeConfig.PROTO_HTTP
        )

        supportActionBar?.title = when {
            isTailscale -> getString(R.string.host_mode_tailscale)
            isRelay -> getString(R.string.host_mode_relay)
            else -> getString(R.string.host_mode_direct)
        }

        binding.directProtocolScroll.isVisible = isDirectProto
        binding.chipProtoWg.isChecked = isWg
        binding.chipProtoMixed.isChecked = selectedProtocol == HostNodeConfig.PROTO_MIXED
        binding.chipProtoSocks.isChecked = selectedProtocol == HostNodeConfig.PROTO_SOCKS
        binding.chipProtoHttp.isChecked = selectedProtocol == HostNodeConfig.PROTO_HTTP
        binding.chipProtoDirect.isChecked = isDirectRelay

        binding.sectionUpnp.isVisible = isDirectProto
        binding.sectionTailscale.isVisible = isTailscale
        binding.sectionRelay.isVisible = isRelay
        binding.layoutListenRow.isVisible = !isTailscale
        binding.layoutListenAddress.isVisible = !isTailscale && !isWg && !isRelay
        binding.sectionWireguard.isVisible = isWg
        binding.sectionAuth.isVisible = isAuth
        binding.sectionDirect.isVisible = isDirectRelay
        updateNetworkBanner()
    }

    private fun buildSpecFromInputs(): HostNodeConfig.HostNodeSpec {
        val defaultPort = if (selectedProtocol == HostNodeConfig.PROTO_WIREGUARD) 51820 else 10808
        val port = binding.inputListenPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: defaultPort
        val wgMtu = binding.inputWgMtu.text?.toString()?.toIntOrNull()?.coerceIn(576, 9000) ?: 1408
        val forwardPort = binding.inputForwardPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: 80
        val relayControlPort = binding.inputRelayControlPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: 7443
        val relayClientPort = binding.inputRelayClientPort.text?.toString()?.toIntOrNull()
            ?.coerceIn(1, 65535) ?: 10808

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
            wgClientPrivateKey = cachedWgClientPrivateKey,
            forwardHost = binding.inputForwardHost.text?.toString()?.trim().orEmpty(),
            forwardPort = forwardPort,
            tsControlUrl = binding.inputTsControlUrl.text?.toString()?.trim().orEmpty(),
            tsAuthKey = binding.inputTsAuthKey.text?.toString()?.trim().orEmpty(),
            tsHostname = binding.inputTsHostname.text?.toString()?.trim().orEmpty()
                .ifBlank { "nier-exit-node" },
            tsEphemeral = binding.switchTsEphemeral.isChecked,
            relayServer = binding.inputRelayServer.text?.toString()?.trim().orEmpty(),
            relayControlPort = relayControlPort,
            relayClientPort = relayClientPort,
            relayToken = binding.inputRelayToken.text?.toString()?.trim().orEmpty(),
            relayNodeId = binding.inputRelayNodeId.text?.toString()?.trim().orEmpty()
                .ifBlank { HostNodeConfig.generateRandomNodeId() },
            relayUseTls = binding.switchRelayTls.isChecked,
            enableUpnp = binding.switchUpnp.isChecked
        )
    }

    private fun saveNode() {
        val spec = buildSpecFromInputs()
        when (spec.protocol) {
            HostNodeConfig.PROTO_TAILSCALE -> {
                if (spec.tsHostname.isBlank()) {
                    Toast.makeText(this, "Hostname is required for Tailscale Exit Node", Toast.LENGTH_SHORT).show()
                    return
                }
            }

            HostNodeConfig.PROTO_RELAY -> {
                if (spec.relayServer.isBlank()) {
                    Toast.makeText(this, "Relay Server IP/domain is required", Toast.LENGTH_SHORT).show()
                    return
                }
            }

            HostNodeConfig.PROTO_WIREGUARD -> {
                if (spec.wgPrivateKey.isBlank()) {
                    Toast.makeText(this, "Private Key is required for WireGuard Node", Toast.LENGTH_SHORT).show()
                    return
                }
            }

            HostNodeConfig.PROTO_DIRECT -> {
                if (spec.forwardHost.isBlank()) {
                    Toast.makeText(this, "Target Host is required for Direct Relay", Toast.LENGTH_SHORT).show()
                    return
                }
            }
        }

        val name = binding.inputName.text?.toString()?.trim().orEmpty()
            .ifBlank {
                when (spec.protocol) {
                    HostNodeConfig.PROTO_TAILSCALE -> "${HostNodeConfig.displayType(spec)} (${spec.tsHostname})"
                    HostNodeConfig.PROTO_RELAY -> "${HostNodeConfig.displayType(spec)} (${spec.relayClientPort})"
                    else -> "${HostNodeConfig.displayType(spec)} (${spec.port})"
                }
            }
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
                setResult(RESULT_OK)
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
