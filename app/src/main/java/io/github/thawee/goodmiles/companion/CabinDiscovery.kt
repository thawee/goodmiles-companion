package io.github.thawee.goodmiles.companion

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

private const val CABIN_SERVICE_TYPE = "_goodmiles-cabin._tcp."

data class DiscoveredCabin(
    val name: String,
    val url: String,
)

/** Auto-discovers Goodmiles Cabin's Phone Remote server on the van's Wi-Fi/hotspot via mDNS/NSD. */
fun discoverCabinFlow(context: Context): Flow<List<DiscoveredCabin>> =
    callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        if (nsd == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }
        val found = linkedMapOf<String, DiscoveredCabin>()

        fun emitAll() {
            trySend(found.values.toList())
        }

        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                            override fun onServiceResolved(info: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val host = info.host?.hostAddress ?: return
                                val token = info.attributes["token"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
                                if (token.isEmpty() || info.port <= 0) return
                                val url = "http://$host:${info.port}/$token/"
                                synchronized(found) {
                                    found[info.serviceName] = DiscoveredCabin(info.serviceName, url)
                                    emitAll()
                                }
                            }
                        },
                    )
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    synchronized(found) {
                        found.remove(serviceInfo.serviceName)
                        emitAll()
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { nsd.stopServiceDiscovery(this) }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { nsd.stopServiceDiscovery(this) }
                }
            }

        runCatching { nsd.discoverServices(CABIN_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
