package com.wellsey.burrow.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.net.Inet4Address
import java.net.InetAddress

/** A file server that announced itself on the local network. */
data class FoundServer(val name: String, val host: String)

/**
 * Finds file servers on the Wi-Fi. Unraid (and most NAS boxes and Macs) announce their
 * SMB sharing over mDNS as "_smb._tcp", so they show up here without typing an address.
 */
class SmbDiscovery(context: Context, private val onFound: (FoundServer) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var active = false

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            main.post { queue.addLast(info); next() }
        }
        override fun onServiceLost(info: NsdServiceInfo) {}
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            active = false
        }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
    }

    fun start() {
        if (active) return
        active = runCatching {
            nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        }.isSuccess
    }

    fun stop() {
        if (!active) return
        active = false
        queue.clear()
        runCatching { nsd.stopServiceDiscovery(listener) }
    }

    /** Android can only look up one service at a time, so they queue. */
    @Suppress("DEPRECATION")
    private fun next() {
        if (resolving || !active) return
        val info = queue.removeFirstOrNull() ?: return
        resolving = true
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post { resolving = false; next() }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val addresses: List<InetAddress> =
                        if (Build.VERSION.SDK_INT >= 34) serviceInfo.hostAddresses
                        else listOfNotNull(serviceInfo.host)
                    val addr = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
                    main.post {
                        resolving = false
                        val ip = addr?.hostAddress
                        if (active && ip != null) onFound(FoundServer(serviceInfo.serviceName, ip))
                        next()
                    }
                }
            })
        }.onFailure { resolving = false }
    }
}

/** Servers found on the network while this is on screen. */
@Composable
fun rememberFoundServers(): List<FoundServer> {
    val context = LocalContext.current
    val found = remember { mutableStateListOf<FoundServer>() }
    DisposableEffect(Unit) {
        val discovery = SmbDiscovery(context) { f ->
            if (found.none { it.host == f.host }) found.add(f)
        }
        discovery.start()
        onDispose { discovery.stop() }
    }
    return found
}
