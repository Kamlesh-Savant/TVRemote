package com.tvremote.app.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.tvremote.app.Bg

data class TvDevice(val name: String, val host: String) {
    override fun toString() = name
}

/**
 * Finds Android TVs on the WiFi through mDNS. Older Android versions can only
 * resolve one service at a time, so found services are resolved in a queue.
 * Callbacks arrive on the main thread.
 */
class TvDiscovery(context: Context, private val onFound: (TvDevice) -> Unit) {

    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) = Bg.ui {
                if (listener === this) {
                    queue.addLast(info)
                    resolveNext()
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Bg.ui {
                if (listener === this) listener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        listener = l
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            listener = null
        }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        queue.clear()
        try {
            nsd.stopServiceDiscovery(l)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val info = queue.removeFirstOrNull() ?: return
        resolving = true
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(resolved: NsdServiceInfo) = Bg.ui {
                    resolving = false
                    val host = resolved.host?.hostAddress
                    if (listener != null && host != null) onFound(TvDevice(resolved.serviceName, host))
                    resolveNext()
                }

                override fun onResolveFailed(failed: NsdServiceInfo, errorCode: Int) = Bg.ui {
                    resolving = false
                    resolveNext()
                }
            })
        } catch (e: Exception) {
            resolving = false
        }
    }

    companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }
}
