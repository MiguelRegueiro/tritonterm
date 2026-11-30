package com.tritonterm.android.terminal

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.RouteInfo
import android.os.Build
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.file.Path
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** DNS configuration Android assigned to the app's current default network, including VPNs. */
internal object ArchGuestNetworkDns {
    private var lastRefresh: Pair<Path, String>? = null

    /** Collect on an I/O dispatcher. Network callbacks only enqueue a refresh. */
    suspend fun watch(context: Context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        callbackFlow {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    trySend(Unit)
                }
            }
            connectivity.registerDefaultNetworkCallback(callback)
            awaitClose { connectivity.unregisterNetworkCallback(callback) }
        }.conflate().collect { refresh(context) }
    }

    /** Serialize startup and callbacks, and sample Android inside the lock to avoid stale events. */
    @Synchronized
    fun refresh(context: Context, force: Boolean = false) {
        try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
            val network = connectivity.activeNetwork ?: return
            val properties = connectivity.getLinkProperties(network) ?: return
            if (network != connectivity.activeNetwork) return
            val servers = usableServers(properties)
            if (servers.isEmpty()) return
            val domains = properties.domains?.let(::validatedSearchDomains).orEmpty()
            val contents = ArchGuestResolverFile.contents(servers, domains)
            val root = ArchLinuxArmBootstrap.rootfs(context).toPath()
            val refresh = root to contents
            if (!force && refresh == lastRefresh) return
            ArchGuestResolverFile.update(root, contents)
            lastRefresh = refresh
        } catch (failure: Exception) {
            TerminalDiagnostics.record(context, "arch_dns", "refresh_failed", mapOf("error" to failure.javaClass.simpleName))
        }
    }

    internal fun usableServers(properties: LinkProperties): List<String> {
        val routes = properties.routes
        return usableServers(properties.dnsServers) { server ->
            val route = routes.asSequence().filter { it.matches(server) }.maxByOrNull { it.destination.prefixLength }
            route != null && (Build.VERSION.SDK_INT < 33 || route.type == RouteInfo.RTN_UNICAST)
        }
    }

    internal fun usableServers(
        servers: List<InetAddress>,
        hasIpv6Route: (Inet6Address) -> Boolean,
    ): List<String> = servers.asSequence()
        .filterNot { it is Inet6Address && (it.isLinkLocalAddress || !hasIpv6Route(it)) }
        .mapNotNull { it.hostAddress?.substringBefore('%') }
        .distinct()
        .take(2)
        .toList()

    /** Android exposes DNS search domains as a whitespace-separated string. */
    internal fun validatedSearchDomains(raw: String): List<String> {
        val result = mutableListOf<String>()
        var lineLength = "search ".length
        raw.split(Regex("\\s+"))
            .map { it.trim().trimEnd('.').lowercase() }
            .filter { it.isNotEmpty() }
            .forEach { domain ->
                if (domain in result || domain.length > 253) return@forEach
                val valid = domain.split('.').all { label ->
                    label.isNotEmpty() && label.length <= 63 &&
                        label.first().isAsciiAlphaNumeric() && label.last().isAsciiAlphaNumeric() &&
                        label.all { it.isAsciiAlphaNumeric() || it == '-' }
                }
                if (!valid) return@forEach
                val addedLength = domain.length + if (result.isEmpty()) 0 else 1
                if (lineLength + addedLength <= 256) {
                    result += domain
                    lineLength += addedLength
                }
            }
        return result
    }

    private fun Char.isAsciiAlphaNumeric(): Boolean =
        this in 'a'..'z' || this in '0'..'9'
}
