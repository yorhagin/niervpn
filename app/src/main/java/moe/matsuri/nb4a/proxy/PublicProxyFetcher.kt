package moe.matsuri.nb4a.proxy

import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.http.HttpBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.v2ray.setTLS
import io.nekohasekai.sagernet.group.RawUpdater
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches public proxies from Proxifly's free-proxy-list feeds and parses manual proxy lists.
 */
object PublicProxyFetcher {

    private const val CDN_BASE =
        "https://cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/proxies"
    private const val RAW_BASE =
        "https://raw.githubusercontent.com/proxifly/free-proxy-list/main/proxies"

    suspend fun fetchFromProxifly(
        protocol: String = "socks5",
        countryCode: String = "",
        limit: Int = 30
    ): List<AbstractBean> = withContext(Dispatchers.IO) {
        val cleanProto = protocol.trim().lowercase().ifBlank { "socks5" }
        val cleanCountry = countryCode.trim().uppercase().takeIf { it.length == 2 }
        val maxItems = limit.coerceIn(1, 200)

        val relPath = when {
            cleanCountry != null -> "countries/$cleanCountry/data.json"
            cleanProto == "all" -> "all/data.json"
            else -> "protocols/$cleanProto/data.json"
        }

        val jsonText = runCatching { downloadText("$CDN_BASE/$relPath") }.getOrNull()
            ?: downloadText("$RAW_BASE/$relPath")

        parseProxiflyJson(
            jsonText = jsonText,
            filterProto = if (cleanCountry != null && cleanProto != "all") cleanProto else null,
            limit = maxItems
        )
    }

    suspend fun parseManualList(
        raw: String,
        defaultProtocol: String = "socks5",
        limit: Int = 200
    ): List<AbstractBean> = withContext(Dispatchers.IO) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        // Allow pasting a single HTTP(S) URL pointing to a public proxy list
        val content = if (!trimmed.contains('\n') &&
            !trimmed.contains(' ') &&
            (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)) &&
            trimmed.substringAfter("://").contains("/")
        ) {
            downloadText(trimmed)
        } else {
            trimmed
        }

        val maxItems = limit.coerceIn(1, 200)
        val cleanContent = content.trim()
        if (cleanContent.startsWith("[")) {
            val fromJson = runCatching { parseProxiflyJson(cleanContent, null, maxItems) }.getOrNull()
            if (!fromJson.isNullOrEmpty()) return@withContext fromJson
        }

        val results = mutableListOf<AbstractBean>()
        val unparsedPlain = mutableListOf<String>()
        for (rawLine in cleanContent.lines()) {
            if (results.size >= maxItems) break
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parsedLine = if (line.contains("://")) {
                runCatching { RawUpdater.parseRaw(line) }.getOrNull()
            } else {
                null
            }
            if (!parsedLine.isNullOrEmpty()) {
                results.addAll(parsedLine)
            } else {
                unparsedPlain.add(line)
            }
        }

        if (results.isEmpty() && cleanContent.contains("proxies:")) {
            runCatching { RawUpdater.parseRaw(cleanContent) }.getOrNull()?.let {
                return@withContext it.take(maxItems)
            }
        }

        for (line in unparsedPlain) {
            if (results.size >= maxItems) break
            parseSimpleProxyLine(line, defaultProtocol)?.let { results.add(it) }
        }

        results.take(maxItems)
    }

    private fun parseProxiflyJson(
        jsonText: String,
        filterProto: String?,
        limit: Int
    ): List<AbstractBean> {
        val arr = JSONArray(jsonText)
        data class Entry(
            val score: Double,
            val proto: String,
            val ip: String,
            val port: Int,
            val https: Boolean,
            val country: String,
            val city: String
        )

        val entries = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val proto = obj.optString("protocol").lowercase().trim()
            if (filterProto != null && proto != filterProto) continue
            val ip = obj.optString("ip").trim()
            val port = obj.optInt("port", 0)
            if (ip.isBlank() || port !in 1..65535) continue
            val geo = obj.optJSONObject("geolocation")
            entries.add(
                Entry(
                    score = obj.optDouble("score", 0.0),
                    proto = proto,
                    ip = ip,
                    port = port,
                    https = obj.optBoolean("https", false),
                    country = geo?.optString("country").orEmpty().trim(),
                    city = geo?.optString("city").orEmpty().trim()
                )
            )
        }

        entries.sortByDescending { it.score }

        val beans = mutableListOf<AbstractBean>()
        val seen = HashSet<String>()
        for (e in entries) {
            if (beans.size >= limit) break
            val dedupKey = "${e.proto}:${e.ip}:${e.port}"
            if (!seen.add(dedupKey)) continue
            val place = listOf(e.country, e.city).filter { it.isNotBlank() && it != "-" }
                .joinToString(" • ")
            val label = if (place.isNotBlank()) "$place (${e.ip})" else "${e.ip}:${e.port}"
            val bean = toBean(e.proto, e.ip, e.port, e.https, label) ?: continue
            beans.add(bean)
        }
        return beans
    }

    private fun parseSimpleProxyLine(line: String, defaultProtocol: String): AbstractBean? {
        var working = line.trim()
        var proto = defaultProtocol.lowercase()
        if (working.contains("://")) {
            proto = working.substringBefore("://").lowercase().trim()
            working = working.substringAfter("://")
        }
        // Handle ip:port or [ipv6]:port (strip optional trailing comments/whitespace)
        working = working.substringBefore(" ").substringBefore("\t").substringBefore("#").trim()
        val host: String
        val portStr: String
        if (working.startsWith("[")) {
            val closeIdx = working.indexOf(']')
            if (closeIdx <= 1) return null
            host = working.substring(1, closeIdx)
            val rest = working.substring(closeIdx + 1)
            if (!rest.startsWith(":")) return null
            portStr = rest.substring(1)
        } else {
            val lastColon = working.lastIndexOf(':')
            if (lastColon <= 0 || lastColon == working.lastIndex) return null
            host = working.substring(0, lastColon).trim()
            portStr = working.substring(lastColon + 1).trim()
        }
        val port = portStr.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (host.isBlank()) return null
        return toBean(proto, host, port, proto == "https", "$host:$port")
    }

    private fun toBean(
        proto: String,
        host: String,
        port: Int,
        useTls: Boolean,
        label: String
    ): AbstractBean? {
        return when (proto) {
            "socks5", "socks", "all" -> SOCKSBean().apply {
                applyDefaultValues()
                protocol = SOCKSBean.PROTOCOL_SOCKS5
                serverAddress = host
                serverPort = port
                name = label
            }

            "socks4" -> SOCKSBean().apply {
                applyDefaultValues()
                protocol = SOCKSBean.PROTOCOL_SOCKS4
                serverAddress = host
                serverPort = port
                name = label
            }

            "http" -> HttpBean().apply {
                applyDefaultValues()
                serverAddress = host
                serverPort = port
                setTLS(false)
                name = label
            }

            "https" -> HttpBean().apply {
                applyDefaultValues()
                serverAddress = host
                serverPort = port
                setTLS(true)
                name = label
            }

            else -> null
        }
    }

    private fun downloadText(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "NierVpn/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code from $urlString")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
