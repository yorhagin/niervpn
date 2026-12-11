package moe.matsuri.nb4a

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Build.VERSION_CODES
import androidx.annotation.RequiresApi
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.ServiceNotification
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.utils.PackageCache
import libcore.BoxPlatformInterface
import libcore.Libcore
import libcore.NB4AInterface
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface

class NativeInterface : BoxPlatformInterface, NB4AInterface {

    //  libbox interface

    override fun autoDetectInterfaceControl(fd: Int) {
        DataStore.vpnService?.protect(fd)
    }

    override fun openTun(singTunOptionsJson: String, tunPlatformOptionsJson: String): Long {
        if (DataStore.vpnService == null) {
            throw Exception("no VpnService")
        }
        return DataStore.vpnService!!.startVpn(singTunOptionsJson, tunPlatformOptionsJson).toLong()
    }

    override fun useProcFS(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun findConnectionOwner(
        ipProto: Int, srcIp: String, srcPort: Int, destIp: String, destPort: Int
    ): Int {
        return SagerNet.connectivity.getConnectionOwnerUid(
            ipProto, InetSocketAddress(srcIp, srcPort), InetSocketAddress(destIp, destPort)
        )
    }

    override fun packageNameByUid(uid: Int): String {
        PackageCache.awaitLoadSync()

        if (uid <= 1000L) {
            return "android"
        }

        val packageNames = PackageCache.uidMap[uid]
        if (!packageNames.isNullOrEmpty()) for (packageName in packageNames) {
            return packageName
        }

        error("unknown uid $uid")
    }

    override fun uidByPackageName(packageName: String): Int {
        PackageCache.awaitLoadSync()
        return PackageCache[packageName] ?: 0
    }

    // TODO: 'getter for connectionInfo: WifiInfo!' is deprecated
    override fun wifiState(): String {
        val wifiManager =
            app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val connectionInfo = wifiManager.connectionInfo
        return "${connectionInfo.ssid},${connectionInfo.bssid}"
    }

    override fun networkInterfaces(): String {
        return runCatching {
            val activeNet = SagerNet.underlyingNetwork ?: if (Build.VERSION.SDK_INT >= VERSION_CODES.M) {
                runCatching { SagerNet.connectivity.activeNetwork }.getOrNull()
            } else {
                null
            }
            val activeLp = activeNet?.let {
                runCatching { SagerNet.connectivity.getLinkProperties(it) }.getOrNull()
            }
            val activeIfaceName = activeLp?.interfaceName
            val activeDns = activeLp?.dnsServers
                ?.mapNotNull { it.hostAddress?.substringBefore('%') }
                ?: emptyList()

            val result = JSONArray()
            val seenNames = HashSet<String>()
            val ifaces = NetworkInterface.getNetworkInterfaces()
            if (ifaces != null) {
                while (ifaces.hasMoreElements()) {
                    val intf = ifaces.nextElement()
                    val isUp = runCatching { intf.isUp }.getOrDefault(false)
                    if (!isUp) continue

                    val addrsJson = JSONArray()
                    for (ifAddr in intf.interfaceAddresses) {
                        val addr = ifAddr.address ?: continue
                        val host = addr.hostAddress?.substringBefore('%') ?: continue
                        val defaultPrefix = if (addr is Inet4Address) 32 else 128
                        val prefixLen = ifAddr.networkPrefixLength.toInt().let {
                            if (it in 0..defaultPrefix) it else defaultPrefix
                        }
                        addrsJson.put("$host/$prefixLen")
                    }
                    if (addrsJson.length() == 0) continue

                    val isLoopback = runCatching { intf.isLoopback }.getOrDefault(false)
                    val isP2p = runCatching { intf.isPointToPoint }.getOrDefault(false)
                    val supportsMcast = runCatching { intf.supportsMulticast() }.getOrDefault(false)
                    var flags = 1 or 32 // Up + Running
                    if (!isLoopback && !isP2p) flags = flags or 2 // Broadcast
                    if (isLoopback) flags = flags or 4
                    if (isP2p) flags = flags or 8
                    if (supportsMcast) flags = flags or 16

                    val mtu = runCatching { intf.mtu }.getOrDefault(1500).let { if (it > 0) it else 1500 }
                    val isDefault = !activeIfaceName.isNullOrBlank() && intf.name == activeIfaceName
                    val dnsJson = JSONArray()
                    if (isDefault) {
                        activeDns.forEach { dnsJson.put(it) }
                    }

                    result.put(JSONObject().apply {
                        put("index", intf.index)
                        put("mtu", mtu)
                        put("name", intf.name)
                        put("flags", flags)
                        put("addresses", addrsJson)
                        put("dns", dnsJson)
                        put("isDefault", isDefault)
                    })
                    seenNames.add(intf.name)
                }
            }

            if (activeLp != null && !activeIfaceName.isNullOrBlank() && !seenNames.contains(activeIfaceName)) {
                val addrsJson = JSONArray()
                for (la in activeLp.linkAddresses) {
                    val addr = la.address ?: continue
                    val host = addr.hostAddress?.substringBefore('%') ?: continue
                    val defaultPrefix = if (addr is Inet4Address) 32 else 128
                    val prefixLen = la.prefixLength.let {
                        if (it in 0..defaultPrefix) it else defaultPrefix
                    }
                    addrsJson.put("$host/$prefixLen")
                }
                if (addrsJson.length() > 0) {
                    val dnsJson = JSONArray().apply { activeDns.forEach { put(it) } }
                    val mtu = if (Build.VERSION.SDK_INT >= VERSION_CODES.Q) {
                        activeLp.mtu.takeIf { it > 0 } ?: 1500
                    } else {
                        1500
                    }
                    result.put(JSONObject().apply {
                        put("index", 1)
                        put("mtu", mtu)
                        put("name", activeIfaceName)
                        put("flags", 1 or 2 or 16 or 32)
                        put("addresses", addrsJson)
                        put("dns", dnsJson)
                        put("isDefault", true)
                    })
                }
            }

            result.toString()
        }.getOrDefault("[]")
    }

    // nb4a interface

    override fun useOfficialAssets(): Boolean {
        return DataStore.rulesProvider == 0
    }

    override fun selector_OnProxySelected(selectorTag: String, tag: String) {
        if (selectorTag != "proxy") {
            Logs.d("other selector: $selectorTag")
            return
        }
        Libcore.resetAllConnections(true)
        DataStore.baseService?.apply {
            runOnDefaultDispatcher {
                val id = data.proxy!!.config.profileTagMap
                    .filterValues { it == tag }.keys.firstOrNull() ?: -1
                val ent = SagerDatabase.proxyDao.getById(id) ?: return@runOnDefaultDispatcher
                // traffic & title
                data.proxy?.apply {
                    looper?.selectMain(id)
                    displayProfileName = ServiceNotification.genTitle(ent)
                    data.notification?.postNotificationTitle(displayProfileName)
                }
                // post binder
                data.binder.broadcast { b ->
                    b.cbSelectorUpdate(id)
                }
            }
        }
    }

}
