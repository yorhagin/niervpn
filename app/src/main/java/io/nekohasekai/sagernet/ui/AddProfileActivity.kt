package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MenuItem
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.databinding.LayoutAddProfileBinding
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.group.RawUpdater
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.SubscriptionFoundException
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ui.profile.ChainSettingsActivity
import io.nekohasekai.sagernet.ui.profile.HttpSettingsActivity
import io.nekohasekai.sagernet.ui.profile.HysteriaSettingsActivity
import io.nekohasekai.sagernet.ui.profile.MieruSettingsActivity
import io.nekohasekai.sagernet.ui.profile.NaiveSettingsActivity
import io.nekohasekai.sagernet.ui.profile.SSHSettingsActivity
import io.nekohasekai.sagernet.ui.profile.ShadowsocksSettingsActivity
import io.nekohasekai.sagernet.ui.profile.SocksSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TrojanGoSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TrojanSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TuicSettingsActivity
import io.nekohasekai.sagernet.ui.profile.VMessSettingsActivity
import io.nekohasekai.sagernet.ui.profile.WireGuardSettingsActivity
import moe.matsuri.nb4a.proxy.anytls.AnyTLSSettingsActivity
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.config.ConfigSettingActivity
import moe.matsuri.nb4a.proxy.host.HostNodeConfig
import moe.matsuri.nb4a.proxy.host.HostNodeSettingsActivity
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSSettingsActivity
import okhttp3.internal.closeQuietly
import java.util.zip.ZipInputStream

class AddProfileActivity : ThemedActivity() {

    private enum class Step { CHOOSE_MODE, CONNECT_PEER, HOST_NODE }

    private lateinit var binding: LayoutAddProfileBinding
    private var currentStep = Step.CHOOSE_MODE

    private val childProfileLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                finish()
            }
        }

    private val importFile =
        registerForActivityResult(ActivityResultContracts.GetContent()) { file ->
            if (file != null) runOnDefaultDispatcher {
                try {
                    val fileName =
                        contentResolver.query(file, null, null, null, null)?.use { cursor ->
                            cursor.moveToFirst()
                            cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
                                .let(cursor::getString)
                        }
                    val proxies = mutableListOf<AbstractBean>()
                    if (fileName != null && fileName.endsWith(".zip")) {
                        val zip = ZipInputStream(contentResolver.openInputStream(file)!!)
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            if (entry.isDirectory) continue
                            val fileText = zip.bufferedReader().readText()
                            RawUpdater.parseRaw(fileText, entry.name)?.let { proxies.addAll(it) }
                            zip.closeEntry()
                        }
                        zip.closeQuietly()
                    } else {
                        val fileText = contentResolver.openInputStream(file)!!.use {
                            it.bufferedReader().readText()
                        }
                        RawUpdater.parseRaw(fileText, fileName ?: "")?.let { proxies.addAll(it) }
                    }
                    if (proxies.isEmpty()) {
                        onMainDispatcher {
                            Toast.makeText(
                                this@AddProfileActivity,
                                R.string.no_proxies_found_in_file,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        importProxies(proxies)
                    }
                } catch (_: SubscriptionFoundException) {
                    onMainDispatcher {
                        Toast.makeText(
                            this@AddProfileActivity,
                            R.string.no_proxies_found_in_file,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } catch (e: Exception) {
                    Logs.w(e)
                    onMainDispatcher {
                        Toast.makeText(
                            this@AddProfileActivity,
                            e.readableMessage,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutAddProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.add_profile)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.baseline_arrow_back_24)
        }

        onBackPressedDispatcher.addCallback {
            if (currentStep != Step.CHOOSE_MODE) {
                showChooseModeStep()
            } else {
                finish()
            }
        }

        binding.cardConnectPeer.setOnClickListener {
            showConnectPeerStep()
        }

        binding.cardHostNode.setOnClickListener {
            showHostNodeStep()
        }

        binding.cardProxyChain.setOnClickListener {
            childProfileLauncher.launch(Intent(this, ChainSettingsActivity::class.java))
        }

        val launchHost: (String) -> Unit = { protocol ->
            childProfileLauncher.launch(Intent(this, HostNodeSettingsActivity::class.java).apply {
                putExtra(HostNodeSettingsActivity.EXTRA_HOST_PROTOCOL, protocol)
            })
        }
        binding.cardHostTailscale.setOnClickListener { launchHost(HostNodeConfig.PROTO_TAILSCALE) }
        binding.cardHostRelay.setOnClickListener { launchHost(HostNodeConfig.PROTO_RELAY) }
        binding.cardHostDirect.setOnClickListener { launchHost(HostNodeConfig.PROTO_WIREGUARD) }

        binding.rowScanQr.setOnClickListener {
            childProfileLauncher.launch(Intent(this, ScannerActivity::class.java))
        }

        binding.rowImportClipboard.setOnClickListener {
            importFromClipboard()
        }

        binding.rowImportFile.setOnClickListener {
            importFile.launch("*/*")
        }

        populateProtocolGrid()
        showChooseModeStep()
    }

    private fun showChooseModeStep() {
        currentStep = Step.CHOOSE_MODE
        supportActionBar?.setTitle(R.string.add_profile)
        binding.stepChooseMode.isVisible = true
        binding.stepConnectPeer.isVisible = false
        binding.stepHostNode.isVisible = false
    }

    private fun showConnectPeerStep() {
        currentStep = Step.CONNECT_PEER
        supportActionBar?.setTitle(R.string.connect_to_peer)
        binding.stepChooseMode.isVisible = false
        binding.stepConnectPeer.isVisible = true
        binding.stepHostNode.isVisible = false
    }

    private fun showHostNodeStep() {
        currentStep = Step.HOST_NODE
        supportActionBar?.setTitle(R.string.host_a_node)
        binding.stepChooseMode.isVisible = false
        binding.stepConnectPeer.isVisible = false
        binding.stepHostNode.isVisible = true
    }

    private fun populateProtocolGrid() {
        val protocols: List<Pair<String, (() -> Intent)?>> = listOf(
            getString(R.string.action_hysteria) to {
                Intent(this, HysteriaSettingsActivity::class.java)
            },
            "VLESS" to {
                Intent(this, VMessSettingsActivity::class.java).apply { putExtra("vless", true) }
            },
            getString(R.string.action_vmess) to {
                Intent(this, VMessSettingsActivity::class.java)
            },
            getString(R.string.action_trojan) to {
                Intent(this, TrojanSettingsActivity::class.java)
            },
            getString(R.string.action_shadowsocks) to {
                Intent(this, ShadowsocksSettingsActivity::class.java)
            },
            getString(R.string.action_tuic) to {
                Intent(this, TuicSettingsActivity::class.java)
            },
            getString(R.string.action_anytls) to {
                Intent(this, AnyTLSSettingsActivity::class.java)
            },
            getString(R.string.action_shadowtls) to {
                Intent(this, ShadowTLSSettingsActivity::class.java)
            },
            getString(R.string.action_wireguard) to {
                Intent(this, WireGuardSettingsActivity::class.java)
            },
            getString(R.string.tailscale_peer) to null,
            getString(R.string.action_ssh) to {
                Intent(this, SSHSettingsActivity::class.java)
            },
            getString(R.string.action_socks) to {
                Intent(this, SocksSettingsActivity::class.java)
            },
            getString(R.string.action_http) to {
                Intent(this, HttpSettingsActivity::class.java)
            },
            getString(R.string.action_trojan_go) to {
                Intent(this, TrojanGoSettingsActivity::class.java)
            },
            getString(R.string.action_mieru) to {
                Intent(this, MieruSettingsActivity::class.java)
            },
            getString(R.string.action_naive) to {
                Intent(this, NaiveSettingsActivity::class.java)
            },
            getString(R.string.custom_config) to {
                Intent(this, ConfigSettingActivity::class.java)
            }
        )

        val dp = resources.displayMetrics.density
        val margin = (4 * dp).toInt()
        val padH = (12 * dp).toInt()
        val padV = (13 * dp).toInt()

        binding.protocolGrid.removeAllViews()
        for ((index, pair) in protocols.withIndex()) {
            val (label, intentFactory) = pair
            val card = MaterialCardView(this).apply {
                isClickable = true
                isFocusable = true
                cardElevation = 2f * dp
                layoutParams = GridLayout.LayoutParams(
                    GridLayout.spec(index / 2),
                    GridLayout.spec(index % 2, 1f)
                ).apply {
                    width = 0
                    setMargins(margin, margin, margin, margin)
                }
                val tv = TextView(context).apply {
                    text = label
                    textSize = 14f
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(padH, padV, padH, padV)
                }
                addView(tv)
                setOnClickListener {
                    if (intentFactory == null) {
                        showTailscalePeerDialog()
                    } else {
                        childProfileLauncher.launch(intentFactory())
                    }
                }
            }
            binding.protocolGrid.addView(card)
        }
    }

    private fun showTailscalePeerDialog() {
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val gap = (10 * dp).toInt()

        fun makeField(hint: String, defaultText: String = "", inputType: Int = android.text.InputType.TYPE_CLASS_TEXT): Pair<TextInputLayout, TextInputEditText> {
            val edit = TextInputEditText(this).apply {
                setText(defaultText)
                setInputType(inputType)
                maxLines = 1
            }
            val layout = TextInputLayout(this).apply {
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setHint(hint)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
                addView(edit)
            }
            return layout to edit
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
        }

        val (nameLayout, nameInput) = makeField(getString(R.string.profile_name), getString(R.string.tailscale_peer))
        val (exitLayout, exitInput) = makeField(getString(R.string.tailscale_exit_node_hint), "nier-exit-node")
        val (authLayout, authInput) = makeField(
            getString(R.string.host_ts_auth_key),
            "",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val (ctrlLayout, ctrlInput) = makeField(
            getString(R.string.host_ts_control_url),
            "",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        )

        container.addView(nameLayout)
        container.addView(exitLayout)
        container.addView(authLayout)
        container.addView(ctrlLayout)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.tailscale_peer)
            .setView(container)
            .setPositiveButton(R.string.add_profile) { _, _ ->
                val exitNode = exitInput.text?.toString()?.trim().orEmpty()
                if (exitNode.isBlank()) {
                    Toast.makeText(this, R.string.tailscale_exit_node_hint, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val profileName = nameInput.text?.toString()?.trim().orEmpty()
                    .ifBlank { "Tailscale ($exitNode)" }
                val authKey = authInput.text?.toString()?.trim().orEmpty()
                val ctrlUrl = ctrlInput.text?.toString()?.trim().orEmpty()
                val configJson = HostNodeConfig.buildTailscaleClientConfig(
                    exitNode = exitNode,
                    authKey = authKey,
                    controlUrl = ctrlUrl
                )
                val bean = ConfigBean().apply {
                    applyDefaultValues()
                    type = 0
                    name = profileName
                    config = configJson
                }
                runOnDefaultDispatcher {
                    importProxies(listOf(bean))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importFromClipboard() {
        val text = SagerNet.getClipboardText()
        if (text.isBlank()) {
            Toast.makeText(this, R.string.clipboard_empty, Toast.LENGTH_SHORT).show()
            return
        }
        runOnDefaultDispatcher {
            try {
                val proxies = RawUpdater.parseRaw(text)
                if (proxies.isNullOrEmpty()) {
                    onMainDispatcher {
                        Toast.makeText(
                            this@AddProfileActivity,
                            R.string.no_proxies_found_in_clipboard,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    importProxies(proxies)
                }
            } catch (_: SubscriptionFoundException) {
                onMainDispatcher {
                    Toast.makeText(
                        this@AddProfileActivity,
                        R.string.no_proxies_found_in_clipboard,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Logs.w(e)
                onMainDispatcher {
                    Toast.makeText(
                        this@AddProfileActivity,
                        e.readableMessage,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private suspend fun importProxies(proxies: List<AbstractBean>) {
        val targetId = DataStore.selectedGroupForImport()
        for (proxy in proxies) {
            ProfileManager.createProfile(targetId, proxy)
        }
        onMainDispatcher {
            DataStore.editingGroup = targetId
            Toast.makeText(
                this@AddProfileActivity,
                resources.getQuantityString(R.plurals.added, proxies.size, proxies.size),
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            if (currentStep != Step.CHOOSE_MODE) {
                showChooseModeStep()
            } else {
                finish()
            }
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
