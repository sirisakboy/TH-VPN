package com.arenavpn.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.NetworkCapabilities
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.app.NotificationCompat
import com.arenavpn.android.MainActivity
import com.arenavpn.android.data.ConnectionReports
import com.arenavpn.android.data.CarrierPairing
import com.arenavpn.android.data.CarrierHostCatalog
import com.arenavpn.android.data.CarrierTweak
import com.arenavpn.android.data.ConnectionState
import com.arenavpn.android.data.LogLevel
import com.arenavpn.android.core.ConnectionCoordinator
import com.arenavpn.android.data.TunnelRoutes
import com.arenavpn.android.data.TunnelProtocol
import com.arenavpn.android.data.VpnConfigParser
import com.arenavpn.android.data.VpnRepository
import com.arenavpn.android.data.VpnServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import libv2ray.Libv2ray
import libv2ray.V2RayPoint
import libv2ray.V2RayVPNServiceSupportsSet

class ArenaVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.arenavpn.android.CONNECT"
        const val ACTION_DISCONNECT = "com.arenavpn.android.DISCONNECT"
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "h25_vpn_channel"
        const val LOCAL_SOCKS_PORT = 10808
        const val LOCAL_HTTP_PORT = 10809

        private var xrayInitialized = false
        private var ovpnLoaded = false

        @Synchronized
        fun ensureNativeEnginesLoaded(context: android.content.Context, onLog: (String) -> Unit) {
            if (!ovpnLoaded) {
                try {
                    System.loadLibrary("ovpncli")
                    ovpnLoaded = true
                    onLog("OpenVPN3 native core (libovpncli.so) ready.")
                } catch (t: Throwable) {
                    onLog("OpenVPN3 load warning: ${t.message}")
                }
            }
            if (!xrayInitialized) {
                try {
                    go.Seq.setContext(context.applicationContext)
                    Libv2ray.initV2Env(context.filesDir.absolutePath)
                    xrayInitialized = true
                    val ver = try {
                        Libv2ray.checkVersionX()
                    } catch (_: Throwable) {
                        "Xray-core"
                    }
                    onLog("Xray engine initialized: $ver")
                } catch (t: Throwable) {
                    onLog("Xray init warning: ${t.message}")
                }
            }
        }
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var v2rayPoint: V2RayPoint? = null
    private var tun2SocksBridge: Tun2SocksBridge? = null
    private var sshEngine: SshInjectorEngine? = null
    private var openVpnEngine: OpenVpnEngine? = null

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var connectJob: Job? = null
    private val speedProbe = TunnelSpeedProbe()
    @Volatile private var engineGeneration = 0
    @Volatile private var generation = 0
    @Volatile private var verifyingRoute = false
    private var telemetryJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                createNotificationChannel()
                val notification = buildNotification("Connecting to TH-VPN...")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                startRealTunnel()
            }
            ACTION_DISCONNECT -> {
                stopRealTunnel()
            }
        }
        return START_STICKY
    }

    private fun startRealTunnel() {
        val run = ++generation
        val previous = connectJob
        previous?.cancel()
        speedProbe.cancel()
        val repo = VpnRepository
        val selected = repo.selectedServer.value
        val requestedTweak = repo.selectedTweak.value
        val pairing = repo.carrierPairingEnabled.value && CarrierHostCatalog.hosts(requestedTweak.id).isNotEmpty()
        val pairingSim = repo.pairingSim.value
        val scan = repo.autoRouteScan.value || pairing
        val candidates = if (pairing) repo.pairingPlan(selected, requestedTweak) else
            (if (scan) TunnelRoutes.candidates(selected, repo.servers.value) else listOf(selected))
                .map { CarrierPairing.Attempt(it, requestedTweak) }
        connectJob = serviceScope.launch {
            previous?.join()
            if (run != generation) return@launch
            try {
                Tun2SocksBridge.ensureXrayAssetsExtracted(applicationContext)
                ensureNativeEnginesLoaded(applicationContext) { repo.addLog(LogLevel.INFO, "CORE", it) }
                if (pairing) {
                    check(candidates.isNotEmpty()) { "No compatible WS/TLS/SSH config; import a working account first" }
                    teardownEnginesOnly()
                    val connectivity = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
                    check(withTimeoutOrNull(3000) {
                        while (true) {
                            val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) break
                            delay(200)
                        }
                        true
                    } == true) { "Pairing requires mobile data. Turn Wi-Fi off and choose the intended data SIM in Android settings" }
                    repo.addLog(LogLevel.WARN, "PAIRING", "Manual SIM label $pairingSim; ${candidates.size} attempts max, up to ${candidates.size} MiB + overhead. No SIM entitlement/zero-rating is inferred.")
                }
                val winner = ConnectionCoordinator().connect(candidates, start = { candidate, index ->
                    val server = candidate.server
                    val tweak = candidate.tweak
                    currentCoroutineContext().ensureActive()
                    teardownEnginesOnly()
                    verifyingRoute = scan
                    repo.setEngineState(ConnectionState.CONNECTING)
                    repo.selectAttemptServer(server)
                    ConnectionReports.record("route_attempt_started", if (pairing) candidate.reportServer else server)
                    val label = "${index + 1}/${candidates.size} ${server.name} (${server.host}:${server.port})"
                    repo.addLog(LogLevel.INFO, "AUTO-ROUTE", "Trying $label")
                    if (pairing) repo.addLog(LogLevel.INFO, "PAIRING", "Exact SNI=${tweak.bugHostSni} Host=${tweak.wsHostHeader}; configured port=${server.port}")
                    updateNotification("Trying route ${index + 1}/${candidates.size}")
                    var assignedIp = "26.26.26.1"
                    when (server.protocol) {
                        TunnelProtocol.OPENVPN_TCP, TunnelProtocol.OPENVPN_UDP -> {
                            val ready = CompletableDeferred<String>()
                            startOpenVpnMode(server, tweak, if (scan) ready else null)
                            if (scan) assignedIp = withTimeoutOrNull(35_000) { ready.await() }
                                ?: error("OpenVPN connection timed out")
                        }
                        TunnelProtocol.SSH_DIRECT, TunnelProtocol.SSH_SSL -> startSshInjectorMode(server, tweak)
                        else -> startXrayV2RayMode(server, tweak)
                    }
                    assignedIp
                }, verify = { candidate, _, index ->
                    val server = candidate.server
                    currentCoroutineContext().ensureActive()
                    if (scan) {
                        updateNotification("Testing route ${index + 1}/${candidates.size} • >1 Mbps")
                        val result = speedProbe.measure(server.protocol,
                            getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                        repo.addLog(LogLevel.INFO, "AUTO-ROUTE",
                            "Route ${index + 1}/${candidates.size}: %.2f Mbps (1 MiB HTTPS through tunnel)".format(result.mbps))
                        if (pairing) {
                            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
                            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                            check(caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                                !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) { "Mobile-data context changed or cannot be verified; not saving a SIM pairing" }
                        }
                        ConnectionReports.record(if (result.passed) "route_probe_passed" else "route_probe_slow", if (pairing) candidate.reportServer else server, result.mbps)
                        check(result.passed) { "Download did not exceed 1 Mbps" }
                        currentCoroutineContext().ensureActive()

                    }
                }, failed = { candidate, index, e ->
                    ConnectionReports.record("route_attempt_failed", if (pairing) candidate.reportServer else candidate.server)
                    repo.addLog(LogLevel.WARN, "AUTO-ROUTE", "Route ${index + 1}/${candidates.size} failed: ${e.message}")
                    teardownEnginesOnly()
                    if (!scan) throw e
                }, progress = { phase, index, total ->
                    repo.addLog(LogLevel.INFO, "COORDINATOR", "${phase.name} ${index + 1}/$total")
                })
                if (winner != null) {
                    if (scan) {
                        val candidate = winner.route
                        val server = candidate.server
                        verifyingRoute = false
                        repo.onTunnelEstablished(winner.session)
                        repo.rememberVerifiedRoute()
                        if (pairing) repo.rememberPairing(pairingSim, candidate)
                        updateNotification("Verified >1 Mbps: ${server.name}")
                        startRealTrafficTelemetry(useXrayStats = v2rayPoint != null)
                        repo.addLog(LogLevel.SUCCESS, "CORE", "Verified traffic through selected tunnel; keeping session")
                    }
                    return@launch
                }
                ConnectionReports.record("scan_exhausted")
                error("Tried ${candidates.size} distinct routes; none passed >1 Mbps within this bounded plan. Refresh/import accounts or change the selected server and retry.")
            } catch (e: CancellationException) {
                // Stop/new connect owns teardown. Never let a cancelled attempt publish success/error.
                throw e
            } catch (e: Throwable) {
                if (run == generation) {
                    repo.addLog(LogLevel.ERROR, "TUNNEL", e.message ?: "Connection failed")
                    teardownEnginesOnly()
                    repo.setEngineState(ConnectionState.ERROR)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun startXrayV2RayMode(server: VpnServer, tweak: CarrierTweak) {
        val repo = VpnRepository
        teardownEnginesOnly()

        repo.setEngineState(ConnectionState.AUTHENTICATING)
        val xrayJson = VpnConfigParser.buildXrayJsonConfig(
            server = server,
            tweak = tweak,
            socksPort = LOCAL_SOCKS_PORT,
            httpPort = LOCAL_HTTP_PORT,
            dnsMode = repo.dnsMode.value
        )

        val callbackSupport = object : V2RayVPNServiceSupportsSet {
            override fun shutdown(): Long {
                repo.addLog(LogLevel.WARN, "XRAY", "Core requested shutdown")
                return 0L
            }

            override fun prepare(): Long = 0L

            override fun protect(fd: Long): Boolean {
                val protected = this@ArenaVpnService.protect(fd.toInt())
                if (!protected) repo.addLog(LogLevel.ERROR, "SOCKET", "Socket protection failed; check VPN permission/revocation")
                return protected
            }

            override fun onEmitStatus(code: Long, status: String?): Long {
                if (!status.isNullOrBlank()) {
                    repo.addLog(LogLevel.INFO, "XRAY", status.take(120))
                }
                return 0L
            }

            override fun setup(conf: String?): Long = 0L
        }

        val point = Libv2ray.newV2RayPoint(callbackSupport, Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1)
        point.configureFileContent = xrayJson
        point.domainName = "${server.host}:${server.port}"
        point.runLoop(false)

        if (!point.isRunning) {
            throw IllegalStateException("Xray-core failed to start for ${server.host}:${server.port}")
        }
        v2rayPoint = point

        // Establish Android TUN interface and attach native badvpn-tun2socks -> 127.0.0.1:10808
        val pfd = buildAndroidTunInterface(sessionLabel = "TH-VPN (${server.country})")
            ?: throw IllegalStateException("Android VpnService.Builder.establish() returned null")
        vpnInterface = pfd

        val bridge = Tun2SocksBridge(applicationContext) { msg ->
            repo.addLog(LogLevel.INFO, "TUN2SOCKS", msg)
        }
        val ok = bridge.start(
            tunInterface = pfd,
            socksPort = LOCAL_SOCKS_PORT,
            dnsPrimary = repo.dnsMode.value.primary,
            dnsSecondary = repo.dnsMode.value.secondary,
            enableUdpGw = repo.udpForwarding.value
        )
        if (!ok) {
            throw IllegalStateException("Failed to attach TUN interface to tun2socks")
        }
        tun2SocksBridge = bridge

        // Measure real tunnel round-trip delay via Xray-core
        currentCoroutineContext().ensureActive()
        if (verifyingRoute) return
        repo.onTunnelEstablished(vpnIp = "26.26.26.1")
        updateNotification("Connected: ${server.name} (${tweak.carrier})")
        startRealTrafficTelemetry(useXrayStats = true)

        serviceScope.launch {
            try {
                val delayMs = point.measureDelay()
                if (delayMs > 0) {
                    repo.updateLivePing(delayMs.toInt())
                    repo.addLog(LogLevel.SUCCESS, "XRAY", "Tunnel verified! Real HTTP RTT: ${delayMs}ms")
                }
            } catch (_: Throwable) {
            }
            repo.refreshPublicIpThroughTunnel(httpProxyPort = LOCAL_HTTP_PORT)
        }
    }

    private suspend fun startSshInjectorMode(server: VpnServer, tweak: CarrierTweak) {
        val repo = VpnRepository
        teardownEnginesOnly()
        repo.setEngineState(ConnectionState.AUTHENTICATING)

        val engine = SshInjectorEngine(this) { msg ->
            repo.addLog(LogLevel.INFO, "SSH-INJ", msg)
        }
        sshEngine = engine
        engine.connectAndStartSocks(
            server = server,
            tweak = tweak,
            localSocksPort = LOCAL_SOCKS_PORT
        )
        sshEngine = engine

        val pfd = buildAndroidTunInterface(sessionLabel = "TH-VPN SSH (${server.country})")
            ?: throw IllegalStateException("Android VpnService.Builder.establish() returned null")
        vpnInterface = pfd

        val bridge = Tun2SocksBridge(applicationContext) { msg ->
            repo.addLog(LogLevel.INFO, "TUN2SOCKS", msg)
        }
        if (!bridge.start(
                tunInterface = pfd,
                socksPort = LOCAL_SOCKS_PORT,
                dnsPrimary = repo.dnsMode.value.primary,
                dnsSecondary = repo.dnsMode.value.secondary,
                enableUdpGw = false
            )
        ) {
            throw IllegalStateException("Failed to attach TUN to SSH SOCKS5 forwarder")
        }
        tun2SocksBridge = bridge

        currentCoroutineContext().ensureActive()
        if (verifyingRoute) return
        repo.onTunnelEstablished(vpnIp = "26.26.26.1")
        updateNotification("Connected SSH: ${server.name}")
        startRealTrafficTelemetry(useXrayStats = false)
        serviceScope.launch {
            repo.refreshPublicIpDirect()
        }
    }

    private fun startOpenVpnMode(server: VpnServer, tweak: CarrierTweak, ready: CompletableDeferred<String>? = null) {
        val repo = VpnRepository
        teardownEnginesOnly()
        repo.setEngineState(ConnectionState.AUTHENTICATING)

        val epoch = engineGeneration
        val ovpn = OpenVpnEngine(
            vpnService = this,
            splitTunnelEnabled = repo.splitTunnelEnabled.value,
            bypassedPackages = repo.bypassedPackages.value,
            dnsMode = repo.dnsMode.value,
            onConnected = { assignedIp ->
                if (epoch == engineGeneration) {
                    if (ready != null) {
                        ready.complete(assignedIp)
                    } else {
                        repo.onTunnelEstablished(vpnIp = assignedIp)
                        updateNotification("Connected OpenVPN: ${server.name}")
                        startRealTrafficTelemetry(useXrayStats = false)
                        serviceScope.launch { repo.refreshPublicIpDirect() }
                    }
                }
            },
            onError = { errMsg ->
                if (epoch == engineGeneration) {
                    repo.addLog(LogLevel.ERROR, "OVPN", errMsg)
                    if (ready != null && !ready.isCompleted) {
                        ready.completeExceptionally(IllegalStateException(errMsg))
                    } else if (!verifyingRoute) {
                        stopRealTunnel(markError = true)
                    }
                }
            },
            onLog = { msg ->
                repo.addLog(LogLevel.INFO, "OVPN", msg)
            }
        )
        openVpnEngine = ovpn
        ovpn.startOpenVpn(server, tweak)
    }

    private fun buildAndroidTunInterface(sessionLabel: String): ParcelFileDescriptor? {
        val repo = VpnRepository
        val builder = Builder()
            .setSession(sessionLabel)
            .setMtu(repo.mtuSetting.value.coerceIn(1280, 1500))
            .addAddress("26.26.26.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(repo.dnsMode.value.primary)
            .addDnsServer(repo.dnsMode.value.secondary)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        // Apply Split Tunneling per-app bypass!
        if (repo.splitTunnelEnabled.value) {
            val bypassed = repo.bypassedPackages.value
            for (pkg in bypassed) {
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Exception) {
                }
            }
            if (bypassed.isNotEmpty()) {
                repo.addLog(LogLevel.INFO, "SPLIT", "Bypassing ${bypassed.size} selected apps from VPN")
            }
        }

        return builder.establish()
    }

    /**
     * Reads genuine byte counters from Xray-core (`queryStats`) or Android OS `TrafficStats.getUidRxBytes`
     * — zero simulated or random numbers!
     */
    private fun startRealTrafficTelemetry(useXrayStats: Boolean) {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            val uid = Process.myUid()
            var lastUidRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var lastUidTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)

            while (isActive && VpnRepository.connectionState.value == ConnectionState.CONNECTED) {
                delay(1000L)
                var deltaDown = 0L
                var deltaUp = 0L

                val point = v2rayPoint
                if (useXrayStats && point != null && point.isRunning) {
                    try {
                        // Xray queryStats("proxy", "downlink") returns delta bytes when reset=true
                        deltaDown = point.queryStats("proxy", "downlink").coerceAtLeast(0L)
                        deltaUp = point.queryStats("proxy", "uplink").coerceAtLeast(0L)
                    } catch (_: Throwable) {
                    }
                }

                if (deltaDown == 0L && deltaUp == 0L) {
                    val nowRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                    val nowTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                    deltaDown = (nowRx - lastUidRx).coerceAtLeast(0L)
                    deltaUp = (nowTx - lastUidTx).coerceAtLeast(0L)
                    lastUidRx = nowRx
                    lastUidTx = nowTx
                } else {
                    lastUidRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                    lastUidTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                }

                VpnRepository.recordRealTrafficDelta(deltaDown, deltaUp)
            }
        }
    }

    private fun teardownEnginesOnly() {
        engineGeneration++
        telemetryJob?.cancel()
        telemetryJob = null

        try {
            tun2SocksBridge?.stop()
        } catch (_: Throwable) {
        }
        tun2SocksBridge = null

        try {
            v2rayPoint?.let {
                if (it.isRunning) it.stopLoop()
            }
        } catch (_: Throwable) {
        }
        v2rayPoint = null

        try {
            sshEngine?.stop()
        } catch (_: Throwable) {
        }
        sshEngine = null

        try {
            openVpnEngine?.stopOpenVpn()
        } catch (_: Throwable) {
        }
        openVpnEngine = null

        try {
            vpnInterface?.close()
        } catch (_: Throwable) {
        }
        vpnInterface = null
    }

    private fun stopRealTunnel(markError: Boolean = false) {
        val run = ++generation
        val previous = connectJob
        previous?.cancel()
        speedProbe.cancel()
        sshEngine?.stop()
        serviceScope.launch {
            previous?.join()
            if (run != generation) return@launch
            teardownEnginesOnly()
            if (markError) {
                VpnRepository.setEngineState(ConnectionState.ERROR)
            } else {
                VpnRepository.onTunnelDisconnected()
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onRevoke() {
        VpnRepository.addLog(LogLevel.WARN, "TUNNEL", "VPN permission revoked by system")
        stopRealTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        generation++
        speedProbe.cancel()
        connectJob?.cancel()
        teardownEnginesOnly()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TH-VPN Active Tunnel",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Displays real-time TH-VPN tunnel connection status"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(statusText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val disconnectIntent = Intent(this, ArenaVpnService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val pendingDisconnect = PendingIntent.getService(
            this,
            1,
            disconnectIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Arena VPN • Free-Net & Promo Tunnel")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", pendingDisconnect)
            .build()
    }
}
