package com.arenavpn.android.service

import android.net.VpnService
import com.arenavpn.android.data.CarrierTweak
import com.arenavpn.android.data.VpnServer
import com.trilead.ssh2.Connection
import com.trilead.ssh2.DynamicPortForwarder
import com.trilead.ssh2.ProxyData
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Real SSH2 + SSL/TLS SNI + HTTP/WebSocket Payload Injector tunnel engine.
 * Protects every outbound TCP socket via active [VpnService.protect] so traffic never loops!
 */
class SshInjectorEngine(
    private val protectSocket: (Socket) -> Boolean,
    private val onLog: (String) -> Unit,
    private val verifyHostKey: (String, Int, String, ByteArray) -> Boolean = { _, _, _, _ -> false }
) {
    constructor(vpnService: VpnService, onLog: (String) -> Unit) : this(
        protectSocket = { sock -> vpnService.protect(sock) },
        onLog = onLog,
        verifyHostKey = { host, port, algorithm, key ->
            // Trust on first use, scoped to the real server endpoint, not the carrier SNI.
            val prefs = vpnService.getSharedPreferences("ssh_known_hosts", android.content.Context.MODE_PRIVATE)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val endpoint = android.util.Base64.encodeToString(digest.digest("$host:$port".toByteArray()), android.util.Base64.NO_WRAP)
            val fingerprint = algorithm + ":" + android.util.Base64.encodeToString(digest.digest(key), android.util.Base64.NO_WRAP)
            synchronized(SshInjectorEngine::class.java) {
                val known = prefs.getString(endpoint, null)
                if (known == null) {
                    onLog("First-use SSH key pinned; first connection identity needs independent verification")
                    prefs.edit().putString(endpoint, fingerprint).commit()
                } else {
                    if (known != fingerprint) onLog("SSH HOST KEY CHANGED: connection blocked")
                    known == fingerprint
                }
            }
        }
    )
    @Volatile
    private var sshConnection: Connection? = null
    private var portForwarder: DynamicPortForwarder? = null

    fun connectAndStartSocks(
        server: VpnServer,
        tweak: CarrierTweak,
        localSocksPort: Int = 10808
    ): Boolean {
        stop()
        val targetHost = server.host
        val targetPort = if (tweak.overridePort > 0) tweak.overridePort else server.port

        val conn = Connection(targetHost, targetPort)
        sshConnection = conn
        val proxyData = VpnProtectedInjectorProxy(
            protectSocket = protectSocket,
            server = server,
            tweak = tweak,
            onLog = onLog
        )
        conn.setProxyData(proxyData)
        conn.setTCPNoDelay(true)

        onLog("Connecting SSH transport to $targetHost:$targetPort...")
        conn.connect(
            { host, port, algorithm, key -> verifyHostKey(host, port, algorithm, key) },
            12_000,
            15_000
        )

        val user = server.username.ifBlank { "vpn" }
        val pass = server.password
        onLog("Authenticating SSH user '$user'...")
        val authenticated = conn.authenticateWithPassword(user, pass)
        if (!authenticated) {
            conn.close()
            throw IOException("SSH authentication rejected for user '$user'")
        }

        onLog("Opening local SOCKS5 dynamic port forwarder on 127.0.0.1:$localSocksPort")
        val dpf = conn.createDynamicPortForwarder(InetSocketAddress("127.0.0.1", localSocksPort))
        sshConnection = conn
        portForwarder = dpf
        return true
    }

    fun stop() {
        try {
            portForwarder?.close()
        } catch (_: Exception) {
        }
        portForwarder = null

        try {
            sshConnection?.close()
        } catch (_: Exception) {
        }
        sshConnection = null
    }

    private class VpnProtectedInjectorProxy(
        private val protectSocket: (Socket) -> Boolean,
        private val server: VpnServer,
        private val tweak: CarrierTweak,
        private val onLog: (String) -> Unit
    ) : ProxyData {
        private var rawSocket: Socket? = null
        private var wrappedSocket: Socket? = null

        override fun openConnection(
            hostname: String,
            port: Int,
            connectTimeout: Int,
            readTimeout: Int
        ): Socket {
            val connectHost = if (!tweak.isDirectNoTweak && tweak.proxyHost.isNotBlank()) {
                tweak.proxyHost
            } else {
                hostname
            }
            val connectPort = if (!tweak.isDirectNoTweak && tweak.proxyHost.isNotBlank() && tweak.proxyPort > 0) {
                tweak.proxyPort
            } else {
                port
            }

            val tcpSocket = Socket()
            if (!protectSocket(tcpSocket)) {
                tcpSocket.close()
                throw IOException("VPN socket protection failed; stop instead of routing the tunnel into itself")
            }
            val resolved = InetAddress.getByName(connectHost)
            tcpSocket.connect(InetSocketAddress(resolved, connectPort), connectTimeout)
            tcpSocket.soTimeout = readTimeout
            rawSocket = tcpSocket

            val useTlsSni = server.protocol == com.arenavpn.android.data.TunnelProtocol.SSH_SSL ||
                port == 443 ||
                (!tweak.isDirectNoTweak && tweak.protocol == com.arenavpn.android.data.TunnelProtocol.SSH_SSL)

            val activeSocket: Socket = if (useTlsSni) {
                val sniHost = if (!tweak.isDirectNoTweak && tweak.bugHostSni.isNotBlank()) {
                    tweak.bugHostSni
                } else {
                    server.sni.ifBlank { hostname }
                }
                onLog("Performing TLS/SSL handshake with SNI: $sniHost")
                upgradeToTlsWithSni(tcpSocket, sniHost)
            } else {
                tcpSocket
            }

            // Send HTTP / WebSocket Payload Injection if configured
            if (!tweak.isDirectNoTweak && tweak.customPayload.isNotBlank() && !useTlsSni) {
                val formattedPayload = formatInjectorPayload(
                    template = tweak.customPayload,
                    targetHost = hostname,
                    targetPort = port,
                    bugHost = tweak.wsHostHeader.ifBlank { tweak.bugHostSni.ifBlank { hostname } }
                )
                onLog("Injecting carrier HTTP/WS payload (${formattedPayload.length} bytes)")
                val out: OutputStream = activeSocket.getOutputStream()
                out.write(formattedPayload.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                // Read HTTP 101 / 200 response header before SSH banner if server acts as HTTP/WS proxy
                consumeHttpUpgradeIfPresent(activeSocket.getInputStream())
            }

            wrappedSocket = activeSocket
            return activeSocket
        }

        private fun upgradeToTlsWithSni(plainSocket: Socket, sniHost: String): SSLSocket {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, null, SecureRandom())
            val sslSocket = sslContext.socketFactory.createSocket(
                plainSocket,
                sniHost,
                plainSocket.port,
                true
            ) as SSLSocket

            val params: SSLParameters = sslSocket.sslParameters
            if (sniHost.isNotBlank()) {
                params.serverNames = listOf(SNIHostName(sniHost))
            }
            params.endpointIdentificationAlgorithm = "HTTPS"
            sslSocket.sslParameters = params
            sslSocket.enabledProtocols = sslSocket.supportedProtocols.filter {
                it.equals("TLSv1.2", true) || it.equals("TLSv1.3", true)
            }.toTypedArray()
            sslSocket.startHandshake()
            return sslSocket
        }

        private fun formatInjectorPayload(
            template: String,
            targetHost: String,
            targetPort: Int,
            bugHost: String
        ): String {
            return template
                .replace("[host_port]", "$targetHost:$targetPort", ignoreCase = true)
                .replace("[host]", targetHost, ignoreCase = true)
                .replace("[port]", targetPort.toString(), ignoreCase = true)
                .replace("[sni]", bugHost, ignoreCase = true)
                .replace("[bughost]", bugHost, ignoreCase = true)
                .replace("[protocol]", "HTTP/1.1", ignoreCase = true)
                .replace("[ua]", "Mozilla/5.0 (Android 14; Mobile)", ignoreCase = true)
                .replace("[crlf]", "\r\n", ignoreCase = true)
                .replace("[lf]", "\n", ignoreCase = true)
                .replace("\\r\\n", "\r\n")
        }

        private fun consumeHttpUpgradeIfPresent(input: InputStream) {
            // Consume only validated HTTP headers. A direct SSH banner must remain intact.
            // This routine is called only when an HTTP payload was sent; direct SSH is
            // rejected here rather than silently losing SSH identification bytes.
            val header = StringBuilder()
            while (header.length < 16_384) {
                val value = input.read()
                if (value < 0) throw IOException("EOF before injector HTTP response")
                header.append(value.toChar())
                if (header.length == 5 && header.toString() != "HTTP/") {
                    throw IOException("Injector expected HTTP response; select direct SSH for a plain SSH endpoint")
                }
                if (header.endsWith("\r\n\r\n")) {
                    val status = header.lineSequence().first()
                    val code = status.split(' ').getOrNull(1)?.toIntOrNull()
                    if (code != 101 && code != 200) throw IOException("Injector rejected: $status")
                    onLog("Payload response: $status")
                    return
                }
            }
            throw IOException("Injector HTTP response header too large")
        }

        override fun close() {
            try {
                wrappedSocket?.close()
            } catch (_: Exception) {
            }
            try {
                rawSocket?.close()
            } catch (_: Exception) {
            }
        }
    }
}
