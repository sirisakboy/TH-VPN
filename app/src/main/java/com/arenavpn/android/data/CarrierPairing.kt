package com.arenavpn.android.data

/** A finite set of exact Host/SNI × imported server/port/account combinations, not a port scanner. */
object CarrierPairing {
    const val MAX_ATTEMPTS = 64
    const val MAX_SERVERS = 8
    data class Attempt(val server: VpnServer, val tweak: CarrierTweak) {
        val key get() = TunnelRoutes.identity(server) + "\u0000" + tweak.bugHostSni + "\u0000" + tweak.wsHostHeader + "\u0000" + tweak.customPayload
        // Report only a salted hash of the effective pairing, never raw hosts or credentials.
        val reportServer get() = server.copy(sni = tweak.bugHostSni, wsHost = tweak.wsHostHeader)
    }

    fun supports(server: VpnServer): Boolean = when (server.protocol) {
        TunnelProtocol.SSH_DIRECT, TunnelProtocol.SSH_SSL -> true
        TunnelProtocol.V2RAY_VLESS, TunnelProtocol.V2RAY_VMESS, TunnelProtocol.V2RAY_TROJAN, TunnelProtocol.WEBSOCKET ->
            server.tlsMode != "reality" && (server.networkType == "ws" || (server.tlsMode == "tls" && server.networkType == "tcp"))
        else -> false
    }

    fun withExactHost(base: CarrierTweak, host: String): CarrierTweak {
        require(host.matches(Regex("[a-zA-Z0-9.-]+")) && host.contains('.'))
        val oldHosts = listOf(base.bugHostSni, base.wsHostHeader).filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }
        val payload = if (oldHosts.isEmpty()) base.customPayload else
            Regex(oldHosts.joinToString("|") { Regex.escape(it) }).replace(base.customPayload) { host }
        return base.copy(bugHostSni = host, wsHostHeader = host, customPayload = payload)
    }

    fun plan(selected: VpnServer, servers: List<VpnServer>, base: CarrierTweak,
             rememberedServerId: String? = null, rememberedHost: String? = null, rememberedWsHost: String? = rememberedHost): List<Attempt> {
        val hosts = CarrierHostCatalog.hosts(base.id)
        if (hosts.isEmpty()) return emptyList()
        val nodes = (listOf(selected) + servers).filter(::supports).filterNot {
            it.protocol == TunnelProtocol.SSH_DIRECT && it.port != 443 &&
                base.protocol != TunnelProtocol.SSH_SSL && base.customPayload.isBlank()
        }.distinctBy(TunnelRoutes::identity).take(MAX_SERVERS)
        if (nodes.isEmpty()) return emptyList()
        val result = mutableListOf<Attempt>()
        // Retain old-file Host/SNI combinations as baseline attempts before trying exact screenshot hosts.
        nodes.forEach { result += Attempt(it, base) }
        if (base.id == "true-id") {
            val legacy = base.copy(bugHostSni = "trueid.net", wsHostHeader = "cms.dmpcdn.com",
                customPayload = "GET / HTTP/1.1[crlf]Host: cms.dmpcdn.com[crlf]X-Online-Host: trueid.net[crlf]Upgrade: websocket[crlf]Connection: Upgrade[crlf][crlf]")
            nodes.forEach { result += Attempt(it, legacy) }
        }
        // Cover every exact hostname and every node before filling the remaining finite budget.
        hosts.forEachIndexed { index, host -> result += Attempt(nodes[index % nodes.size], withExactHost(base, host)) }
        hosts.forEach { host -> nodes.forEach { result += Attempt(it, withExactHost(base, host)) } }
        val planned = result.distinctBy { it.key }
        // Restore an exact reviewed pair, including mixed SNI/Host from legacy files.
        val remembered = planned.firstOrNull {
            it.server.id == rememberedServerId && it.tweak.bugHostSni == rememberedHost &&
                it.tweak.wsHostHeader == rememberedWsHost
        }
        return (listOfNotNull(remembered) + planned).distinctBy { it.key }.take(MAX_ATTEMPTS)
    }
}
