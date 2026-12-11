package moe.matsuri.nb4a.proxy.host

import android.util.Base64
import moe.matsuri.nb4a.proxy.config.ConfigBean
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object HostNodeConfig {

    const val PROTO_WIREGUARD = "wireguard"
    const val PROTO_MIXED = "mixed"
    const val PROTO_SOCKS = "socks"
    const val PROTO_HTTP = "http"
    const val PROTO_DIRECT = "direct"

    data class HostNodeSpec(
        val protocol: String = PROTO_WIREGUARD,
        val listen: String = "0.0.0.0",
        val port: Int = 51820,
        val username: String = "",
        val password: String = "",
        val wgPrivateKey: String = "",
        val wgLocalAddress: String = "10.0.0.1/24",
        val wgMtu: Int = 1408,
        val wgPeerPublicKey: String = "",
        val wgPeerAllowedIps: String = "10.0.0.2/32",
        val forwardHost: String = "",
        val forwardPort: Int = 80
    )

    val protocols = listOf(
        PROTO_WIREGUARD to "WireGuard Node",
        PROTO_MIXED to "Mixed (SOCKS5 + HTTP)",
        PROTO_SOCKS to "SOCKS5 Node",
        PROTO_HTTP to "HTTP Proxy Node",
        PROTO_DIRECT to "Direct Port Relay"
    )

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
                port = obj.optInt("port", 51820),
                username = obj.optString("username", ""),
                password = obj.optString("password", ""),
                wgPrivateKey = obj.optString("wgPrivateKey", ""),
                wgLocalAddress = obj.optString("wgLocalAddress", "10.0.0.1/24"),
                wgMtu = obj.optInt("wgMtu", 1408),
                wgPeerPublicKey = obj.optString("wgPeerPublicKey", ""),
                wgPeerAllowedIps = obj.optString("wgPeerAllowedIps", "10.0.0.2/32"),
                forwardHost = obj.optString("forwardHost", ""),
                forwardPort = obj.optInt("forwardPort", 80)
            )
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
            put("forwardHost", spec.forwardHost)
            put("forwardPort", spec.forwardPort)
        }.toString()
    }

    fun displayType(spec: HostNodeSpec): String {
        return when (spec.protocol) {
            PROTO_WIREGUARD -> "WireGuard Node"
            PROTO_MIXED -> "Mixed Node"
            PROTO_SOCKS -> "SOCKS5 Node"
            PROTO_HTTP -> "HTTP Node"
            PROTO_DIRECT -> "Direct Relay"
            else -> "Host Node"
        }
    }

    fun displayAddress(spec: HostNodeSpec): String {
        return "${spec.listen}:${spec.port}"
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

        val route = JSONObject().apply {
            put("final", "direct")
        }
        root.put("route", route)

        return root.toString(2)
    }

    fun generateWireGuardPrivateKey(): String {
        val key = ByteArray(32)
        SecureRandom().nextBytes(key)
        // Clamp Curve25519 scalar bits per WireGuard/NaCl spec
        key[0] = (key[0].toInt() and 248).toByte()
        key[31] = ((key[31].toInt() and 127) or 64).toByte()
        return Base64.encodeToString(key, Base64.NO_WRAP)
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

    fun buildShareHint(spec: HostNodeSpec, lanIp: String): String {
        val auth = if (spec.username.isNotBlank() || spec.password.isNotBlank()) {
            "${spec.username}:${spec.password}@"
        } else {
            ""
        }
        return when (spec.protocol) {
            PROTO_SOCKS -> "socks5://$auth$lanIp:${spec.port}"
            PROTO_HTTP -> "http://$auth$lanIp:${spec.port}"
            PROTO_MIXED -> "socks5://$auth$lanIp:${spec.port} | http://$auth$lanIp:${spec.port}"
            PROTO_WIREGUARD -> "WireGuard Endpoint: $lanIp:${spec.port}\nTunnel CIDR: ${spec.wgLocalAddress}"
            PROTO_DIRECT -> "Relay: $lanIp:${spec.port} -> ${spec.forwardHost}:${spec.forwardPort}"
            else -> "$lanIp:${spec.port}"
        }
    }
}
