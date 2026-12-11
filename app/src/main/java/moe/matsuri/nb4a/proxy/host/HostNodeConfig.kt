package moe.matsuri.nb4a.proxy.host

import android.net.Uri
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import io.nekohasekai.sagernet.ktx.urlSafe
import moe.matsuri.nb4a.proxy.config.ConfigBean
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object HostNodeConfig {

    const val PROTO_TAILSCALE = "tailscale"
    const val PROTO_RELAY = "relay"
    const val PROTO_WIREGUARD = "wireguard"
    const val PROTO_MIXED = "mixed"
    const val PROTO_SOCKS = "socks"
    const val PROTO_HTTP = "http"
    const val PROTO_DIRECT = "direct"
    const val TAILSCALE_PROXY_PORT = 10809

    data class HostNodeSpec(
        val protocol: String = PROTO_TAILSCALE,
        val listen: String = "0.0.0.0",
        val port: Int = 10808,
        val username: String = "",
        val password: String = "",
        val wgPrivateKey: String = "",
        val wgLocalAddress: String = "10.0.0.1/24",
        val wgMtu: Int = 1408,
        val wgPeerPublicKey: String = "",
        val wgPeerAllowedIps: String = "10.0.0.2/32",
        val wgClientPrivateKey: String = "",
        val forwardHost: String = "",
        val forwardPort: Int = 80,
        val tsControlUrl: String = "",
        val tsAuthKey: String = "",
        val tsHostname: String = "nier-exit-node",
        val tsEphemeral: Boolean = false,
        val relayServer: String = "",
        val relayControlPort: Int = 7443,
        val relayClientPort: Int = 10808,
        val relayToken: String = "",
        val relayNodeId: String = "",
        val relayUseTls: Boolean = false,
        val enableUpnp: Boolean = true
    )

    val protocols = listOf(
        PROTO_TAILSCALE to "Tailscale / Headscale Exit Node",
        PROTO_RELAY to "Nier VPS Reverse Relay",
        PROTO_WIREGUARD to "WireGuard Node (Direct / UPnP)",
        PROTO_MIXED to "Mixed SOCKS5 + HTTP (Direct / UPnP)",
        PROTO_SOCKS to "SOCKS5 Node (Direct / UPnP)",
        PROTO_HTTP to "HTTP Proxy Node (Direct / UPnP)",
        PROTO_DIRECT to "Direct Port Relay (Direct / UPnP)"
    )

    fun isDirectProtocol(protocol: String): Boolean {
        return protocol == PROTO_WIREGUARD ||
            protocol == PROTO_MIXED ||
            protocol == PROTO_SOCKS ||
            protocol == PROTO_HTTP ||
            protocol == PROTO_DIRECT
    }

    fun isHostNode(bean: ConfigBean?): Boolean {
        if (bean == null) return false
        val raw = bean.customOutboundJson
        if (raw.isNullOrBlank()) return false
        return runCatching { JSONObject(raw).optBoolean("hostNode", false) }.getOrDefault(false)
    }

    fun parseSpec(bean: ConfigBean): HostNodeSpec? {
        val raw = bean.customOutboundJson
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            if (!obj.optBoolean("hostNode", false)) return null
            HostNodeSpec(
                protocol = obj.optString("protocol", PROTO_WIREGUARD),
                listen = obj.optString("listen", "0.0.0.0"),
                port = obj.optInt("port", 10808),
                username = obj.optString("username", ""),
                password = obj.optString("password", ""),
                wgPrivateKey = obj.optString("wgPrivateKey", ""),
                wgLocalAddress = obj.optString("wgLocalAddress", "10.0.0.1/24"),
                wgMtu = obj.optInt("wgMtu", 1408),
                wgPeerPublicKey = obj.optString("wgPeerPublicKey", ""),
                wgPeerAllowedIps = obj.optString("wgPeerAllowedIps", "10.0.0.2/32"),
                wgClientPrivateKey = obj.optString("wgClientPrivateKey", ""),
                forwardHost = obj.optString("forwardHost", ""),
                forwardPort = obj.optInt("forwardPort", 80),
                tsControlUrl = obj.optString("tsControlUrl", ""),
                tsAuthKey = obj.optString("tsAuthKey", ""),
                tsHostname = obj.optString("tsHostname", "nier-exit-node"),
                tsEphemeral = obj.optBoolean("tsEphemeral", false),
                relayServer = obj.optString("relayServer", ""),
                relayControlPort = obj.optInt("relayControlPort", 7443),
                relayClientPort = obj.optInt("relayClientPort", 10808),
                relayToken = obj.optString("relayToken", ""),
                relayNodeId = obj.optString("relayNodeId", ""),
                relayUseTls = obj.optBoolean("relayUseTls", false),
                enableUpnp = obj.optBoolean("enableUpnp", true)
            )
        }.getOrNull()
    }

    fun isTailscalePeer(bean: ConfigBean?): Boolean {
        if (bean == null || isHostNode(bean)) return false
        return runCatching {
            val root = JSONObject(bean.config)
            val endpoints = root.optJSONArray("endpoints") ?: return@runCatching false
            for (i in 0 until endpoints.length()) {
                val ep = endpoints.optJSONObject(i) ?: continue
                if (ep.optString("type") == PROTO_TAILSCALE && !ep.optBoolean("advertise_exit_node", false)) {
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }

    fun extractTailscalePeerTarget(bean: ConfigBean?): String? {
        if (bean == null) return null
        return runCatching {
            val root = JSONObject(bean.config)
            val outbounds = root.optJSONArray("outbounds")
            if (outbounds != null) {
                for (i in 0 until outbounds.length()) {
                    val ob = outbounds.optJSONObject(i) ?: continue
                    if (ob.optString("type") == "socks" && ob.optString("detour") == "ts-mesh") {
                        val srv = ob.optString("server").trim()
                        if (srv.isNotBlank()) return@runCatching srv
                    }
                }
            }
            val endpoints = root.optJSONArray("endpoints")
            if (endpoints != null) {
                for (i in 0 until endpoints.length()) {
                    val ep = endpoints.optJSONObject(i) ?: continue
                    if (ep.optString("type") == PROTO_TAILSCALE) {
                        val exit = ep.optString("exit_node").trim()
                        if (exit.isNotBlank()) return@runCatching exit
                        val host = ep.optString("hostname").trim()
                        if (host.isNotBlank()) return@runCatching host
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun buildTailscalePeerQrUri(bean: ConfigBean?, profileName: String): String? {
        if (bean == null || !isTailscalePeer(bean)) return null
        return runCatching {
            val root = JSONObject(bean.config)
            val endpoints = root.optJSONArray("endpoints") ?: return@runCatching null
            var tsEp: JSONObject? = null
            for (i in 0 until endpoints.length()) {
                val ep = endpoints.optJSONObject(i) ?: continue
                if (ep.optString("type") == PROTO_TAILSCALE) {
                    tsEp = ep
                    break
                }
            }
            if (tsEp == null) return@runCatching null
            val target = extractTailscalePeerTarget(bean)?.takeIf { it.isNotBlank() } ?: return@runCatching null
            val auth = tsEp.optString("auth_key").trim()
            val ctrl = tsEp.optString("control_url").trim()
            val cleanName = profileName.trim().ifBlank { "Tailscale ($target)" }
            Uri.Builder()
                .scheme("nier-ts")
                .authority(target)
                .apply {
                    if (auth.isNotBlank()) appendQueryParameter("auth", auth)
                    if (ctrl.isNotBlank()) appendQueryParameter("ctrl", ctrl)
                    if (cleanName.isNotBlank()) appendQueryParameter("name", cleanName)
                }
                .build()
                .toString()
        }.getOrNull()
    }

    fun toMetaJson(spec: HostNodeSpec): String {
        return JSONObject().apply {
            put("hostNode", true)
            put("protocol", spec.protocol)
            put("listen", spec.listen)
            put("port", spec.port)
            put("username", spec.username)
            put("password", spec.password)
            put("wgPrivateKey", spec.wgPrivateKey)
            put("wgLocalAddress", spec.wgLocalAddress)
            put("wgMtu", spec.wgMtu)
            put("wgPeerPublicKey", spec.wgPeerPublicKey)
            put("wgPeerAllowedIps", spec.wgPeerAllowedIps)
            put("wgClientPrivateKey", spec.wgClientPrivateKey)
            put("forwardHost", spec.forwardHost)
            put("forwardPort", spec.forwardPort)
            put("tsControlUrl", spec.tsControlUrl)
            put("tsAuthKey", spec.tsAuthKey)
            put("tsHostname", spec.tsHostname)
            put("tsEphemeral", spec.tsEphemeral)
            put("relayServer", spec.relayServer)
            put("relayControlPort", spec.relayControlPort)
            put("relayClientPort", spec.relayClientPort)
            put("relayToken", spec.relayToken)
            put("relayNodeId", spec.relayNodeId)
            put("relayUseTls", spec.relayUseTls)
            put("enableUpnp", spec.enableUpnp)
        }.toString()
    }

    fun displayType(spec: HostNodeSpec): String {
        return when (spec.protocol) {
            PROTO_TAILSCALE -> "Tailscale Exit Node"
            PROTO_RELAY -> "Nier VPS Relay"
            PROTO_WIREGUARD -> "WireGuard Node"
            PROTO_MIXED -> "Mixed Node"
            PROTO_SOCKS -> "SOCKS5 Node"
            PROTO_HTTP -> "HTTP Node"
            PROTO_DIRECT -> "Direct Relay"
            else -> "Host Node"
        }
    }

    fun displayAddress(spec: HostNodeSpec): String {
        return when (spec.protocol) {
            PROTO_TAILSCALE -> "tailscale://${spec.tsHostname.ifBlank { "nier-exit-node" }}"
            PROTO_RELAY -> "${spec.relayServer.ifBlank { "relay" }}:${spec.relayClientPort}"
            else -> "${spec.listen}:${spec.port}"
        }
    }

    fun buildSingBoxConfig(spec: HostNodeSpec): String {
        val root = JSONObject()

        val logObj = JSONObject().apply {
            put("level", "info")
        }
        root.put("log", logObj)

        val outbounds = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "direct")
                put("tag", "direct")
            })
        }
        root.put("outbounds", outbounds)

        when (spec.protocol) {
            PROTO_TAILSCALE -> {
                val hostname = spec.tsHostname.trim().ifBlank { "nier-exit-node" }
                val safeState = hostname.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val endpoint = JSONObject().apply {
                    put("type", "tailscale")
                    put("tag", "ts-exit")
                    put("state_directory", "tailscale_host_$safeState")
                    if (spec.tsControlUrl.isNotBlank()) {
                        put("control_url", spec.tsControlUrl.trim())
                    }
                    if (spec.tsAuthKey.isNotBlank()) {
                        put("auth_key", spec.tsAuthKey.trim())
                    }
                    put("hostname", hostname)
                    put("ephemeral", spec.tsEphemeral)
                    put("advertise_exit_node", true)
                    put("accept_routes", true)
                }
                root.put("endpoints", JSONArray().put(endpoint))

                val proxyInbound = JSONObject().apply {
                    put("type", "mixed")
                    put("tag", "ts-proxy-in")
                    put("listen", "127.0.0.1")
                    put("listen_port", TAILSCALE_PROXY_PORT)
                    put("sniff", true)
                }
                root.put("inbounds", JSONArray().put(proxyInbound))
            }

            PROTO_RELAY -> {
                val inbound = JSONObject().apply {
                    put("type", "mixed")
                    put("tag", "relay-local")
                    put("listen", "127.0.0.1")
                    put("listen_port", spec.port)
                    if (spec.username.isNotBlank() || spec.password.isNotBlank()) {
                        val user = JSONObject().apply {
                            put("username", spec.username)
                            put("password", spec.password)
                        }
                        put("users", JSONArray().put(user))
                    }
                }
                root.put("inbounds", JSONArray().put(inbound))
            }

            PROTO_WIREGUARD -> {
                val endpoint = JSONObject().apply {
                    put("type", "wireguard")
                    put("tag", "wg-node")
                    put("system", false)
                    put("listen_port", spec.port)
                    put("private_key", spec.wgPrivateKey)
                    if (spec.wgMtu > 0) {
                        put("mtu", spec.wgMtu)
                    }
                    val addrList = JSONArray()
                    spec.wgLocalAddress.split(",", "\n")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { addrList.put(it) }
                    if (addrList.length() == 0) {
                        addrList.put("10.0.0.1/24")
                    }
                    put("address", addrList)

                    if (spec.wgPeerPublicKey.isNotBlank()) {
                        val peer = JSONObject().apply {
                            put("public_key", spec.wgPeerPublicKey.trim())
                            val allowed = JSONArray()
                            spec.wgPeerAllowedIps.split(",", "\n")
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .forEach { allowed.put(it) }
                            if (allowed.length() == 0) {
                                allowed.put("10.0.0.2/32")
                            }
                            put("allowed_ips", allowed)
                        }
                        put("peers", JSONArray().put(peer))
                    }
                }
                root.put("endpoints", JSONArray().put(endpoint))
            }

            PROTO_MIXED, PROTO_SOCKS, PROTO_HTTP -> {
                val inbound = JSONObject().apply {
                    put("type", spec.protocol)
                    put("tag", "node-in")
                    put("listen", spec.listen.ifBlank { "0.0.0.0" })
                    put("listen_port", spec.port)
                    if (spec.username.isNotBlank() || spec.password.isNotBlank()) {
                        val user = JSONObject().apply {
                            put("username", spec.username)
                            put("password", spec.password)
                        }
                        put("users", JSONArray().put(user))
                    }
                }
                root.put("inbounds", JSONArray().put(inbound))
            }

            PROTO_DIRECT -> {
                val inbound = JSONObject().apply {
                    put("type", "direct")
                    put("tag", "relay-in")
                    put("listen", spec.listen.ifBlank { "0.0.0.0" })
                    put("listen_port", spec.port)
                    if (spec.forwardHost.isNotBlank()) {
                        put("override_address", spec.forwardHost.trim())
                    }
                    if (spec.forwardPort > 0) {
                        put("override_port", spec.forwardPort)
                    }
                }
                root.put("inbounds", JSONArray().put(inbound))
            }
        }

        val dnsServers = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "local")
                put("tag", "dns-local")
            })
            put(JSONObject().apply {
                put("type", "udp")
                put("tag", "dns-udp")
                put("server", "1.1.1.1")
            })
        }
        root.put("dns", JSONObject().apply {
            put("servers", dnsServers)
            put("final", "dns-local")
        })

        val route = JSONObject().apply {
            put("auto_detect_interface", true)
            put("default_domain_resolver", "dns-local")
            put("final", "direct")
        }
        root.put("route", route)

        return root.toString(2)
    }

    fun buildTailscaleClientConfig(
        exitNode: String,
        authKey: String,
        controlUrl: String = "",
        hostname: String = ""
    ): String {
        val cleanExit = exitNode.trim()
        val clientHost = hostname.trim().ifBlank { "nier-peer-${generateRandomHex(4)}" }
        val safeState = clientHost.replace(Regex("[^a-zA-Z0-9_-]"), "_")

        val root = JSONObject()
        root.put("log", JSONObject().apply {
            put("level", "info")
        })

        val inbounds = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "tun")
                put("tag", "tun-in")
                put("stack", "gvisor")
                put("mtu", 9000)
                put("endpoint_independent_nat", true)
                put("sniff", true)
                put("inet4_address", JSONArray().put("172.19.0.1/28"))
            })
            put(JSONObject().apply {
                put("type", "mixed")
                put("tag", "mixed-in")
                put("listen", "127.0.0.1")
                put("listen_port", 2080)
                put("sniff", true)
            })
        }
        root.put("inbounds", inbounds)

        val endpoint = JSONObject().apply {
            put("type", "tailscale")
            put("tag", "ts-mesh")
            put("state_directory", "tailscale_client_$safeState")
            if (controlUrl.isNotBlank()) {
                put("control_url", controlUrl.trim())
            }
            if (authKey.isNotBlank()) {
                put("auth_key", authKey.trim())
            }
            put("hostname", clientHost)
            put("accept_routes", true)
        }
        root.put("endpoints", JSONArray().put(endpoint))

        val outbounds = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "socks")
                put("tag", "proxy")
                put("server", cleanExit)
                put("server_port", TAILSCALE_PROXY_PORT)
                put("version", "5")
                put("detour", "ts-mesh")
            })
            put(JSONObject().apply {
                put("type", "direct")
                put("tag", "direct")
            })
        }
        root.put("outbounds", outbounds)

        root.put("dns", buildTailscaleClientDns(cleanExit))

        val routeRules = JSONArray().apply {
            put(JSONObject().apply {
                put("port", JSONArray().put(53))
                put("action", "hijack-dns")
            })
            put(JSONObject().apply {
                put("protocol", JSONArray().put("dns"))
                put("action", "hijack-dns")
            })
            put(JSONObject().apply {
                put("network", "udp")
                put("port", JSONArray().put(443))
                put("action", "reject")
            })
        }
        root.put("route", JSONObject().apply {
            put("auto_detect_interface", true)
            put("rules", routeRules)
            put("default_domain_resolver", "dns-local")
            put("final", "proxy")
        })

        return root.toString(2)
    }

    private fun isLiteralIp(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.contains(':')) return true
        return Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(trimmed)
    }

    private fun hostTsIpFile(): File {
        return File(SagerNet.application.filesDir, "host_ts_ips.json")
    }

    fun saveHostTailscaleIp(hostname: String, ip: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        val key = hostname.trim().ifBlank { "nier-exit-node" }
        synchronized(this) {
            runCatching {
                val file = hostTsIpFile()
                val obj = if (file.exists()) {
                    runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
                } else {
                    JSONObject()
                }
                if (obj.optString(key) == cleanIp) return
                obj.put(key, cleanIp)
                val tmp = File(file.parentFile, "host_ts_ips.json.tmp")
                tmp.writeText(obj.toString())
                if (!tmp.renameTo(file)) {
                    file.writeText(obj.toString())
                    tmp.delete()
                }
            }
        }
    }

    fun getHostTailscaleIp(hostname: String): String? {
        val key = hostname.trim().ifBlank { "nier-exit-node" }
        return synchronized(this) {
            runCatching {
                val file = hostTsIpFile()
                if (!file.exists()) return@runCatching null
                val obj = JSONObject(file.readText())
                obj.optString(key).trim().takeIf { it.isNotBlank() }
            }.getOrNull()
        }
    }

    fun resolveTailscaleTarget(spec: HostNodeSpec): String {
        val savedIp = getHostTailscaleIp(spec.tsHostname)
        if (!savedIp.isNullOrBlank()) return savedIp
        return spec.tsHostname.trim().ifBlank { "nier-exit-node" }
    }

    private fun buildTailscaleClientDns(exitTarget: String = ""): JSONObject {
        val dnsServers = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "local")
                put("tag", "dns-local")
            })
            put(JSONObject().apply {
                put("type", "tailscale")
                put("tag", "dns-ts")
                put("endpoint", "ts-mesh")
            })
            put(JSONObject().apply {
                put("type", "fakeip")
                put("tag", "dns-fake")
                put("inet4_range", "198.18.0.0/15")
            })
        }
        val cleanTarget = exitTarget.trim()
        val dnsRules = JSONArray().apply {
            if (cleanTarget.isNotBlank() && !isLiteralIp(cleanTarget)) {
                put(JSONObject().apply {
                    put("domain", JSONArray().put(cleanTarget))
                    put("server", "dns-ts")
                })
            }
            put(JSONObject().apply {
                put("domain_suffix", JSONArray().put("ts.net"))
                put("server", "dns-ts")
            })
            put(JSONObject().apply {
                put("inbound", JSONArray().put("tun-in"))
                put("query_type", JSONArray().put("A").put("AAAA"))
                put("server", "dns-fake")
                put("disable_cache", true)
            })
        }
        return JSONObject().apply {
            put("servers", dnsServers)
            put("rules", dnsRules)
            put("final", "dns-local")
            put("strategy", "ipv4_only")
            put("independent_cache", true)
        }
    }

    fun generateWireGuardPrivateKey(): String = Curve25519.generatePrivateKey()

    fun generateRandomNodeId(): String = "nier-${generateRandomHex(6)}"

    private fun generateRandomHex(length: Int): String {
        val bytes = ByteArray((length + 1) / 2)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }.take(length)
    }

    fun getDeviceLanIp(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    fun buildClientSharePayload(
        spec: HostNodeSpec,
        hostIp: String,
        profileName: String = "Nier Node"
    ): String {
        val cleanIp = hostIp.trim().ifBlank { getDeviceLanIp() }
        val tagName = profileName.trim().ifBlank { displayType(spec) }
        return when (spec.protocol) {
            PROTO_TAILSCALE -> {
                buildTailscaleClientConfig(
                    exitNode = resolveTailscaleTarget(spec),
                    authKey = spec.tsAuthKey,
                    controlUrl = spec.tsControlUrl
                )
            }

            PROTO_RELAY -> {
                val host = spec.relayServer.trim().ifBlank { cleanIp }
                buildProxyLink("socks5", host, spec.relayClientPort, spec.username, spec.password, tagName)
            }

            PROTO_SOCKS, PROTO_MIXED -> {
                buildProxyLink("socks5", cleanIp, spec.port, spec.username, spec.password, tagName)
            }

            PROTO_HTTP -> {
                buildProxyLink("http", cleanIp, spec.port, spec.username, spec.password, tagName)
            }

            PROTO_WIREGUARD -> {
                val hostPub = Curve25519.publicKeyFromPrivateKey(spec.wgPrivateKey).orEmpty()
                    .ifBlank { "<HOST_PUBLIC_KEY>" }
                val clientPriv = spec.wgClientPrivateKey.trim().ifBlank { "<CLIENT_PRIVATE_KEY>" }
                val clientAddr = spec.wgPeerAllowedIps.split(",", "\n")
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() }
                    ?: "10.0.0.2/32"
                buildString {
                    appendLine("[Interface]")
                    appendLine("PrivateKey = $clientPriv")
                    appendLine("Address = $clientAddr")
                    if (spec.wgMtu > 0) appendLine("MTU = ${spec.wgMtu}")
                    appendLine("DNS = 1.1.1.1")
                    appendLine()
                    appendLine("[Peer]")
                    appendLine("PublicKey = $hostPub")
                    appendLine("Endpoint = $cleanIp:${spec.port}")
                    appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
                    append("PersistentKeepalive = 25")
                }
            }

            PROTO_DIRECT -> "$cleanIp:${spec.port} -> ${spec.forwardHost}:${spec.forwardPort}"
            else -> "$cleanIp:${spec.port}"
        }
    }

    fun buildClientQrPayload(
        spec: HostNodeSpec,
        hostIp: String,
        profileName: String = "Nier Node"
    ): String {
        if (spec.protocol == PROTO_TAILSCALE) {
            val hostname = spec.tsHostname.trim().ifBlank { "nier-exit-node" }
            val target = resolveTailscaleTarget(spec)
            val tagName = profileName.trim().ifBlank { "Tailscale ($hostname)" }
            return Uri.Builder()
                .scheme("nier-ts")
                .authority(target)
                .apply {
                    if (spec.tsAuthKey.isNotBlank()) appendQueryParameter("auth", spec.tsAuthKey.trim())
                    if (spec.tsControlUrl.isNotBlank()) appendQueryParameter("ctrl", spec.tsControlUrl.trim())
                    if (tagName.isNotBlank()) appendQueryParameter("name", tagName)
                }
                .build()
                .toString()
        }
        return buildClientSharePayload(spec, hostIp, profileName)
    }

    fun parseNierTailscaleUri(raw: String): ConfigBean? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("nier-ts://")) return null
        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val exitNode = parsed.host?.takeIf { it.isNotBlank() }
            ?: parsed.authority?.substringBefore(":")?.takeIf { it.isNotBlank() }
            ?: return null
        val auth = parsed.getQueryParameter("auth").orEmpty()
        val ctrl = parsed.getQueryParameter("ctrl").orEmpty()
        val profileName = parsed.getQueryParameter("name")?.takeIf { it.isNotBlank() }
            ?: parsed.fragment?.takeIf { it.isNotBlank() }
            ?: "Tailscale ($exitNode)"
        val configJson = buildTailscaleClientConfig(
            exitNode = exitNode,
            authKey = auth,
            controlUrl = ctrl
        )
        return ConfigBean().apply {
            applyDefaultValues()
            type = 0
            name = profileName
            config = configJson
        }
    }

    fun ensureTailscaleClientRuntimeFields(rawJson: String, mixedPort: Int): String {
        return runCatching {
            val root = JSONObject(rawJson)
            val endpoints = root.optJSONArray("endpoints") ?: return rawJson
            var tsEndpoint: JSONObject? = null
            for (i in 0 until endpoints.length()) {
                val ep = endpoints.optJSONObject(i)
                if (ep?.optString("type") == PROTO_TAILSCALE) {
                    tsEndpoint = ep
                    break
                }
            }
            if (tsEndpoint == null) return rawJson

            // Migrate legacy L3 exit_node peer configs to SOCKS5-over-Tailscale mesh (works without root on Android)
            val legacyExitNode = tsEndpoint.optString("exit_node", "").trim()
            if (legacyExitNode.isNotBlank() && !tsEndpoint.optBoolean("advertise_exit_node", false)) {
                tsEndpoint.put("tag", "ts-mesh")
                tsEndpoint.remove("exit_node")
                tsEndpoint.remove("exit_node_allow_lan_access")

                val existingOutbounds = root.optJSONArray("outbounds")
                var hasDetouredSocks = false
                if (existingOutbounds != null) {
                    for (i in 0 until existingOutbounds.length()) {
                        val ob = existingOutbounds.optJSONObject(i) ?: continue
                        if (ob.optString("type") == "socks" && ob.optString("detour") == "ts-mesh") {
                            hasDetouredSocks = true
                            break
                        }
                    }
                }
                if (!hasDetouredSocks) {
                    val outbounds = JSONArray().apply {
                        put(JSONObject().apply {
                            put("type", "socks")
                            put("tag", "proxy")
                            put("server", legacyExitNode)
                            put("server_port", TAILSCALE_PROXY_PORT)
                            put("version", "5")
                            put("detour", "ts-mesh")
                        })
                        put(JSONObject().apply {
                            put("type", "direct")
                            put("tag", "direct")
                        })
                    }
                    root.put("outbounds", outbounds)
                }
            }

            if (!tsEndpoint.optBoolean("advertise_exit_node", false)) {
                var socksServer = ""
                val outboundsArr = root.optJSONArray("outbounds")
                if (outboundsArr != null) {
                    for (i in 0 until outboundsArr.length()) {
                        val ob = outboundsArr.optJSONObject(i) ?: continue
                        if (ob.optString("type") == "socks" && ob.optString("detour") == "ts-mesh") {
                            socksServer = ob.optString("server", "").trim()
                            break
                        }
                    }
                }
                val dnsObj = root.optJSONObject("dns")
                val dnsServers = dnsObj?.optJSONArray("servers")
                var hasFakeIp = false
                var hasTailscaleDns = false
                if (dnsServers != null) {
                    for (i in 0 until dnsServers.length()) {
                        val srv = dnsServers.optJSONObject(i) ?: continue
                        when (srv.optString("type")) {
                            "fakeip" -> hasFakeIp = true
                            "tailscale" -> hasTailscaleDns = true
                        }
                    }
                }
                var hasTargetTsRule = socksServer.isBlank() || isLiteralIp(socksServer)
                if (!hasTargetTsRule) {
                    val dnsRules = dnsObj?.optJSONArray("rules")
                    if (dnsRules != null) {
                        for (i in 0 until dnsRules.length()) {
                            val rule = dnsRules.optJSONObject(i) ?: continue
                            if (rule.optString("server") == "dns-ts") {
                                val domains = rule.optJSONArray("domain")
                                if (domains != null) {
                                    for (j in 0 until domains.length()) {
                                        if (domains.optString(j) == socksServer) {
                                            hasTargetTsRule = true
                                            break
                                        }
                                    }
                                }
                            }
                            if (hasTargetTsRule) break
                        }
                    }
                }
                if (!hasFakeIp || !hasTailscaleDns || !hasTargetTsRule) {
                    root.put("dns", buildTailscaleClientDns(socksServer))
                }
            }

            val route = root.optJSONObject("route") ?: JSONObject().also {
                root.put("route", it)
            }
            if (!tsEndpoint.optBoolean("advertise_exit_node", false)) {
                val rules = route.optJSONArray("rules") ?: JSONArray().also {
                    route.put("rules", it)
                }
                var hasUdp443Reject = false
                for (i in 0 until rules.length()) {
                    val rule = rules.optJSONObject(i) ?: continue
                    if (rule.optString("network") == "udp" && rule.optString("action") == "reject") {
                        val ports = rule.optJSONArray("port")
                        if (ports != null) {
                            for (j in 0 until ports.length()) {
                                if (ports.optInt(j) == 443) {
                                    hasUdp443Reject = true
                                    break
                                }
                            }
                        }
                    }
                    if (hasUdp443Reject) break
                }
                if (!hasUdp443Reject) {
                    rules.put(JSONObject().apply {
                        put("network", "udp")
                        put("port", JSONArray().put(443))
                        put("action", "reject")
                    })
                }
            }
            if (!route.has("auto_detect_interface")) {
                route.put("auto_detect_interface", true)
            }
            if (!route.has("default_domain_resolver")) {
                route.put("default_domain_resolver", "dns-local")
            }

            if (mixedPort in 1..65535) {
                val inbounds = root.optJSONArray("inbounds")
                if (inbounds != null) {
                    for (i in 0 until inbounds.length()) {
                        val ib = inbounds.optJSONObject(i) ?: continue
                        if (ib.optString("tag") == "mixed-in" || ib.optString("type") == "mixed") {
                            ib.put("listen_port", mixedPort)
                        }
                    }
                }
            }

            root.toString(2)
        }.getOrDefault(rawJson)
    }

    private fun buildProxyLink(
        scheme: String,
        host: String,
        port: Int,
        username: String,
        password: String,
        name: String
    ): String {
        val builder = runCatching {
            HttpUrl.Builder()
                .scheme("http")
                .host(host)
                .port(port)
                .apply {
                    if (username.isNotBlank()) username(username)
                    if (password.isNotBlank()) password(password)
                    if (name.isNotBlank()) encodedFragment(name.urlSafe())
                }
        }.getOrNull()
        if (builder != null) {
            val httpStr = builder.build().toString()
            return "$scheme://" + httpStr.removePrefix("http://")
        }
        val auth = if (username.isNotBlank() || password.isNotBlank()) {
            "${username.urlSafe()}:${password.urlSafe()}@"
        } else {
            ""
        }
        val frag = if (name.isNotBlank()) "#${name.urlSafe()}" else ""
        return "$scheme://$auth$host:$port$frag"
    }

    fun buildShareHint(spec: HostNodeSpec, hostIp: String): String {
        return buildClientSharePayload(spec, hostIp, displayType(spec))
    }
}
