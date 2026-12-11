package moe.matsuri.nb4a.proxy.host

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Public IP lookup and lightweight UPnP IGD port forwarding helper for direct Host nodes.
 */
object UpnpPortMapper {

    data class MappingResult(
        val success: Boolean,
        val externalPort: Int,
        val protocol: String,
        val controlUrl: String = "",
        val serviceType: String = "",
        val message: String = ""
    )

    private data class GatewayService(
        val controlUrl: String,
        val serviceType: String
    )

    fun fetchPublicIp(): String? {
        val endpoints = listOf(
            "https://api.ipify.org",
            "https://ipv4.icanhazip.com",
            "https://v4.ident.me",
            "https://checkip.amazonaws.com"
        )
        for (endpoint in endpoints) {
            val ip = runCatching {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "NierVpn")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.bufferedReader().use { it.readText().trim() }
                    } else {
                        null
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            if (!ip.isNullOrBlank() && isValidIpv4(ip)) {
                return ip.trim()
            }
        }
        return null
    }

    fun mapPort(
        localIp: String,
        port: Int,
        protocol: String,
        description: String = "NierVpn Host",
        leaseSeconds: Int = 3600
    ): MappingResult {
        val normalizedProto = protocol.uppercase()
        if (localIp.isBlank() || localIp == "127.0.0.1") {
            return MappingResult(
                success = false,
                externalPort = port,
                protocol = normalizedProto,
                message = "No active LAN interface found"
            )
        }
        return runCatching {
            val service = discoverGatewayService()
                ?: return MappingResult(
                    success = false,
                    externalPort = port,
                    protocol = normalizedProto,
                    message = "No UPnP router discovered on this network"
                )

            val safeDesc = description.replace("<", "").replace(">", "").replace("&", "")
            val soapBody = """
                <?xml version="1.0"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:AddPortMapping xmlns:u="${service.serviceType}">
                      <NewRemoteHost></NewRemoteHost>
                      <NewExternalPort>$port</NewExternalPort>
                      <NewProtocol>$normalizedProto</NewProtocol>
                      <NewInternalPort>$port</NewInternalPort>
                      <NewInternalClient>$localIp</NewInternalClient>
                      <NewEnabled>1</NewEnabled>
                      <NewPortMappingDescription>$safeDesc</NewPortMappingDescription>
                      <NewLeaseDuration>$leaseSeconds</NewLeaseDuration>
                    </u:AddPortMapping>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()

            val code = sendSoapAction(service.controlUrl, service.serviceType, "AddPortMapping", soapBody)
            if (code in 200..299) {
                MappingResult(
                    success = true,
                    externalPort = port,
                    protocol = normalizedProto,
                    controlUrl = service.controlUrl,
                    serviceType = service.serviceType,
                    message = "UPnP mapped $normalizedProto $port -> $localIp:$port"
                )
            } else {
                MappingResult(
                    success = false,
                    externalPort = port,
                    protocol = normalizedProto,
                    controlUrl = service.controlUrl,
                    serviceType = service.serviceType,
                    message = "Router rejected UPnP request (HTTP $code)"
                )
            }
        }.getOrElse { e ->
            MappingResult(
                success = false,
                externalPort = port,
                protocol = normalizedProto,
                message = e.message ?: "UPnP mapping failed"
            )
        }
    }

    fun unmapPort(result: MappingResult) {
        if (!result.success || result.controlUrl.isBlank() || result.serviceType.isBlank()) return
        runCatching {
            val soapBody = """
                <?xml version="1.0"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:DeletePortMapping xmlns:u="${result.serviceType}">
                      <NewRemoteHost></NewRemoteHost>
                      <NewExternalPort>${result.externalPort}</NewExternalPort>
                      <NewProtocol>${result.protocol}</NewProtocol>
                    </u:DeletePortMapping>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()
            sendSoapAction(result.controlUrl, result.serviceType, "DeletePortMapping", soapBody)
        }
    }

    private fun discoverGatewayService(): GatewayService? {
        val searchTargets = listOf(
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1"
        )
        val group = InetAddress.getByName("239.255.255.250")
        val locationUrls = LinkedHashSet<String>()

        DatagramSocket().use { socket ->
            socket.soTimeout = 1500
            for (st in searchTargets) {
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: 239.255.255.250:1900\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: ").append(st).append("\r\n\r\n")
                }.toByteArray(Charsets.UTF_8)
                runCatching {
                    socket.send(DatagramPacket(query, query.size, group, 1900))
                }
            }

            val deadline = System.currentTimeMillis() + 2500L
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                val ok = runCatching { socket.receive(packet); true }.getOrDefault(false)
                if (!ok) break
                val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val location = response.lineSequence()
                    .firstOrNull { it.trim().startsWith("LOCATION:", ignoreCase = true) }
                    ?.substringAfter(":", "")
                    ?.trim()
                if (!location.isNullOrBlank()) {
                    locationUrls.add(location)
                    break
                }
            }
        }

        for (locationUrl in locationUrls) {
            val service = fetchAndParseService(locationUrl)
            if (service != null) return service
        }
        return null
    }

    private fun fetchAndParseService(locationUrl: String): GatewayService? {
        val xml = runCatching {
            val conn = (URL(locationUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

        val serviceRegex = Regex(
            "<service>(.*?)</service>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val typeRegex = Regex("<serviceType>(.*?)</serviceType>", RegexOption.IGNORE_CASE)
        val controlRegex = Regex("<controlURL>(.*?)</controlURL>", RegexOption.IGNORE_CASE)

        val base = URL(locationUrl)
        for (match in serviceRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val st = typeRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
            if (!st.contains("WANIPConnection", ignoreCase = true) &&
                !st.contains("WANPPPConnection", ignoreCase = true)
            ) {
                continue
            }
            val rawControl = controlRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
            val resolvedControl = URL(base, rawControl).toString()
            return GatewayService(controlUrl = resolvedControl, serviceType = st)
        }
        return null
    }

    private fun sendSoapAction(
        controlUrl: String,
        serviceType: String,
        action: String,
        body: String
    ): Int {
        val payload = body.toByteArray(Charsets.UTF_8)
        val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$serviceType#$action\"")
            setFixedLengthStreamingMode(payload.size)
        }
        return try {
            conn.outputStream.use { it.write(payload) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    fun isValidIpv4(value: String): Boolean {
        val s = value.trim()
        val parts = s.split('.')
        if (parts.size != 4) return false
        for (part in parts) {
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return false
            val n = part.toIntOrNull() ?: return false
            if (n !in 0..255) return false
        }
        return true
    }
}
