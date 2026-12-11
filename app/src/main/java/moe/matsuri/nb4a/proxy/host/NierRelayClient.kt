package moe.matsuri.nb4a.proxy.host

import io.nekohasekai.sagernet.ktx.Logs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

/**
 * Outbound reverse-tunnel client connecting a Host node behind NAT/CGNAT to the user's VPS relay.
 */
class NierRelayClient(private val spec: HostNodeConfig.HostNodeSpec) {

    private var scope: CoroutineScope? = null
    @Volatile
    private var controlSocket: Socket? = null

    fun start() {
        stop()
        if (spec.relayServer.isBlank()) {
            Logs.w("NierRelayClient: relayServer is blank, cannot start")
            return
        }
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        newScope.launch {
            var backoffMs = 2000L
            while (isActive) {
                try {
                    runControlSession(newScope)
                    backoffMs = 2000L
                } catch (_: CancellationException) {
                    break
                } catch (e: Exception) {
                    Logs.w("NierRelayClient control disconnected: ${e.message}")
                } finally {
                    runCatching { controlSocket?.close() }
                    controlSocket = null
                }
                if (!isActive) break
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(15000L)
            }
        }
    }

    fun stop() {
        runCatching { controlSocket?.close() }
        controlSocket = null
        scope?.cancel()
        scope = null
    }

    private fun runControlSession(parentScope: CoroutineScope) {
        val sock = openRelaySocket(soTimeoutMs = 45_000)
        controlSocket = sock

        val nodeId = spec.relayNodeId.ifBlank { "nier-node" }
        val out = sock.getOutputStream()
        val input = sock.getInputStream()

        val hello = "HOST $nodeId ${spec.relayToken} ${spec.relayClientPort}\n"
        out.write(hello.toByteArray(Charsets.UTF_8))
        out.flush()

        val resp = readLineRaw(input)
            ?: throw IllegalStateException("Relay server closed control connection during handshake")
        if (!resp.startsWith("OK")) {
            throw IllegalStateException("Relay handshake rejected: $resp")
        }
        Logs.d("NierRelayClient registered node '$nodeId' on ${spec.relayServer}:${spec.relayClientPort}")

        while (parentScope.isActive && !sock.isClosed) {
            val line = readLineRaw(input) ?: break
            when {
                line == "PING" -> {
                    synchronized(out) {
                        out.write("PONG\n".toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                }

                line.startsWith("OPEN ") -> {
                    val connId = line.removePrefix("OPEN ").trim()
                    if (connId.isNotEmpty()) {
                        parentScope.launch {
                            handleOpenStream(connId)
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleOpenStream(connId: String) {
        var relayDataSocket: Socket? = null
        var localProxySocket: Socket? = null
        try {
            val remote = openRelaySocket(soTimeoutMs = 0)
            relayDataSocket = remote
            val remoteOut = remote.getOutputStream()
            val remoteIn = remote.getInputStream()

            val claim = "DATA $connId ${spec.relayToken}\n"
            remoteOut.write(claim.toByteArray(Charsets.UTF_8))
            remoteOut.flush()

            val resp = readLineRaw(remoteIn)
            if (resp == null || !resp.startsWith("OK")) {
                Logs.w("NierRelayClient failed to claim stream $connId: $resp")
                return
            }

            val local = Socket()
            local.connect(InetSocketAddress("127.0.0.1", spec.port), 5000)
            localProxySocket = local

            val localIn = local.getInputStream()
            val localOut = local.getOutputStream()

            coroutineScope {
                val upstreamJob = launch(Dispatchers.IO) {
                    pump(remoteIn, localOut)
                    runCatching { local.shutdownOutput() }
                }
                pump(localIn, remoteOut)
                runCatching { remote.shutdownOutput() }
                upstreamJob.join()
            }
        } catch (e: Exception) {
            Logs.d("NierRelayClient stream $connId closed: ${e.message}")
        } finally {
            runCatching { relayDataSocket?.close() }
            runCatching { localProxySocket?.close() }
        }
    }

    private fun openRelaySocket(soTimeoutMs: Int): Socket {
        val raw = Socket()
        raw.connect(InetSocketAddress(spec.relayServer, spec.relayControlPort), 10_000)
        val sock = if (spec.relayUseTls) {
            (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(
                raw,
                spec.relayServer,
                spec.relayControlPort,
                true
            )
        } else {
            raw
        }
        if (soTimeoutMs > 0) {
            sock.soTimeout = soTimeoutMs
        }
        return sock
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                output.write(buf, 0, read)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Reads one LF-terminated UTF-8 line byte-by-byte so buffered readers never consume
     * subsequent proxied protocol payload bytes.
     */
    private fun readLineRaw(input: InputStream): String? {
        val bytes = ArrayList<Byte>(64)
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (bytes.isEmpty()) null else String(bytes.toByteArray(), Charsets.UTF_8)
            }
            if (b == '\n'.code) {
                val size = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes.subList(0, size).toByteArray(), Charsets.UTF_8)
            }
            if (bytes.size > 4096) {
                throw IllegalStateException("Relay line too long")
            }
            bytes.add(b.toByte())
        }
    }
}
