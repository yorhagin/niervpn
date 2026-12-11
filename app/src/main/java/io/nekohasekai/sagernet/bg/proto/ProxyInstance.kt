package io.nekohasekai.sagernet.bg.proto

import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ServiceNotification
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.proxy.host.HostNodeConfig
import moe.matsuri.nb4a.proxy.host.NierRelayClient
import moe.matsuri.nb4a.proxy.host.UpnpPortMapper
import moe.matsuri.nb4a.utils.JavaUtil

class ProxyInstance(profile: ProxyEntity, var service: BaseService.Interface? = null) :
    BoxInstance(profile) {

    var notTmp = true

    var lastSelectorGroupId = -1L
    var displayProfileName = ServiceNotification.genTitle(profile)

    // for TrafficLooper
    var looper: TrafficLooper? = null

    private var relayClient: NierRelayClient? = null
    private var tsIpJob: Job? = null
    @Volatile
    private var upnpMapping: UpnpPortMapper.MappingResult? = null

    override fun buildConfig() {
        super.buildConfig()
        lastSelectorGroupId = super.config.selectorGroupId
        //
        if (notTmp) Logs.d(config.config)
        if (notTmp && BuildConfig.DEBUG) Logs.d(JavaUtil.gson.toJson(config.trafficMap))
    }

    // only use this in temporary instance
    fun buildConfigTmp() {
        notTmp = false
        buildConfig()
    }

    override suspend fun init() {
        super.init()
        pluginConfigs.forEach { (_, plugin) ->
            val (_, content) = plugin
            Logs.d(content)
        }
    }

    override suspend fun loadConfig() {
        super.loadConfig()
    }

    override fun launch() {
        box.setAsMain()
        super.launch() // start box
        if (notTmp && profile.isHostNode()) {
            val spec = profile.configBean?.let { HostNodeConfig.parseSpec(it) }
            if (spec != null) {
                if (spec.protocol == HostNodeConfig.PROTO_TAILSCALE) {
                    tsIpJob?.cancel()
                    tsIpJob = runOnIoDispatcher {
                        for (attempt in 0 until 30) {
                            if (!isActive || !isInitialized()) break
                            val tsIp = runCatching { box.queryTailscaleIP() }.getOrNull()
                            if (!tsIp.isNullOrBlank()) {
                                HostNodeConfig.saveHostTailscaleIp(spec.tsHostname, tsIp)
                                Logs.d("HostNode Tailscale IP: $tsIp")
                                break
                            }
                            delay(1000L)
                        }
                    }
                } else if (spec.protocol == HostNodeConfig.PROTO_RELAY) {
                    relayClient = NierRelayClient(spec).also { it.start() }
                } else if (spec.enableUpnp && HostNodeConfig.isDirectProtocol(spec.protocol)) {
                    runOnIoDispatcher {
                        val proto = if (spec.protocol == HostNodeConfig.PROTO_WIREGUARD) "UDP" else "TCP"
                        val result = UpnpPortMapper.mapPort(
                            localIp = HostNodeConfig.getDeviceLanIp(),
                            port = spec.port,
                            protocol = proto,
                            description = "NierVpn ${profile.displayName()}"
                        )
                        Logs.d("HostNode UPnP: ${result.message}")
                        if (result.success) {
                            upnpMapping = result
                        }
                    }
                }
            }
        }
        runOnDefaultDispatcher {
            looper = service?.let { TrafficLooper(it.data, this) }
            looper?.start()
        }
    }

    override fun close() {
        tsIpJob?.cancel()
        tsIpJob = null
        relayClient?.stop()
        relayClient = null
        val mapping = upnpMapping
        upnpMapping = null
        if (mapping != null) {
            runOnIoDispatcher {
                UpnpPortMapper.unmapPort(mapping)
            }
        }
        super.close()
        runBlocking {
            looper?.stop()
            looper = null
        }
    }
}
