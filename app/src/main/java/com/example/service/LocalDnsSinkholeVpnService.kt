package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.core.protection.DomainProfileStore
import com.example.core.protection.DomainRules
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress

class LocalDnsSinkholeVpnService : VpnService() {
    private val domainProfiles by lazy { DomainProfileStore(this) }

    private val lifecycleLock = Any()
    private var tunnel: DnsTunnel? = null
    private var vpnJob: Job? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "LocalDnsSinkholeVpn"
        const val ACTION_START = "com.example.service.START_VPN"
        const val ACTION_STOP = "com.example.service.STOP_VPN"
        private const val CHANNEL_ID = "VpnServiceChannel"
        private const val NOTIFICATION_ID = 1002
        private const val VPN_ADDRESS = "10.0.0.2"
        private const val LOCAL_DNS_ADDRESS = "10.0.0.1"
        private val localDnsAddress = byteArrayOf(10, 0, 0, 1)
        private val mutableStatus = MutableStateFlow(VpnStatus(VpnState.STOPPED, "DNS filtering stopped. $DNS_ONLY_LIMITS"))
        val status: StateFlow<VpnStatus> = mutableStatus.asStateFlow()

        internal fun startDenied() {
            if (mutableStatus.value.state !in setOf(VpnState.ACTIVE, VpnState.REVOKED)) {
                mutableStatus.value = VpnStatus(VpnState.FAILED, "DNS filtering did not start. Check VPN access and try again.")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startVpn()
            ACTION_STOP -> finish(VpnState.STOPPED, "DNS filtering stopped.")
            else -> synchronized(lifecycleLock) { if (tunnel == null) stopSelf() }
        }
        // Never resurrect a previously requested VPN without fresh runtime policy/consent.
        return START_NOT_STICKY
    }

    private fun startVpn() = synchronized(lifecycleLock) {
        if (tunnel != null) return@synchronized
        publish(VpnState.STARTING, "Starting DNS filtering.")
        try {
            // Promote before establishing the interface, not after potentially slow setup.
            startVpnForeground()
            val builder = Builder()
                .setSession("DNS-only domain filtering")
                .addAddress(VPN_ADDRESS, 32)
                .addDnsServer(LOCAL_DNS_ADDRESS)
                .addRoute(LOCAL_DNS_ADDRESS, 32)
                .allowFamily(OsConstants.AF_INET6)
                .setMtu(65535)
                .setBlocking(false)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            val descriptor = builder.establish()
                ?: throw IOException("VPN consent is missing or was revoked; no interface was established.")
            val connection = openTunnel(descriptor)
            tunnel = connection
            vpnJob = serviceScope.launch { runPacketLoop(connection) }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to establish VPN interface", e)
            finish(VpnState.FAILED, e.message ?: "DNS filtering could not start.")
        }
    }

    private fun openTunnel(descriptor: ParcelFileDescriptor): DnsTunnel {
        var input: ParcelFileDescriptor.AutoCloseInputStream? = null
        var output: ParcelFileDescriptor.AutoCloseOutputStream? = null
        try {
            // Independent descriptor ownership prevents double-closing a shared/reused FD.
            input = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(descriptor.fileDescriptor))
            output = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(descriptor.fileDescriptor))
            val forwarder = UdpDnsForwarder(
                InetSocketAddress(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)), 53),
                protectSocket = { protect(it) }
            )
            return DnsTunnel(descriptor, input, output, forwarder)
        } catch (error: Exception) {
            input.closeQuietly()
            output.closeQuietly()
            descriptor.closeQuietly()
            throw error
        }
    }

    private suspend fun runPacketLoop(connection: DnsTunnel) {
        try {
            synchronized(lifecycleLock) {
                if (tunnel !== connection) return
                if (publish(VpnState.ACTIVE, "DNS filtering active.")) updateNotification()
            }
            val buffer = ByteArray(65535)
            val pollFd = StructPollfd().apply {
                fd = connection.input.fd
                events = OsConstants.POLLIN.toShort()
            }
            while (currentCoroutineContext().isActive) {
                // Poll a nonblocking TUN so cancellation cannot strand an old blocking read.
                val ready = try {
                    Os.poll(arrayOf(pollFd), 250)
                } catch (error: ErrnoException) {
                    if (error.errno == OsConstants.EINTR) continue
                    throw error
                }
                currentCoroutineContext().ensureActive()
                if (ready == 0) continue
                val events = pollFd.revents.toInt()
                if (events and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL) != 0) {
                    throw IOException("The DNS interface is no longer available.")
                }
                if (events and OsConstants.POLLIN == 0) continue
                val length = try {
                    Os.read(connection.input.fd, buffer, 0, buffer.size)
                } catch (error: ErrnoException) {
                    if (error.errno == OsConstants.EAGAIN || error.errno == OsConstants.EINTR) continue
                    throw error
                }
                if (length < 0) throw IOException("The DNS interface closed unexpectedly.")
                if (length == 0) {
                    delay(10)
                    continue
                }
                val response = handleDnsPacket(buffer.copyOf(length), connection) ?: continue
                currentCoroutineContext().ensureActive()
                connection.output.write(response)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            synchronized(lifecycleLock) {
                if (tunnel === connection) {
                    Log.e(TAG, "DNS packet worker failed", error)
                    finish(VpnState.FAILED, error.message ?: "The DNS packet worker stopped.")
                }
            }
        }
    }

    private fun publish(state: VpnState, message: String): Boolean {
        val next = VpnStatus(state, "$message $DNS_ONLY_LIMITS")
        if (mutableStatus.value == next) return false
        mutableStatus.value = next
        return true
    }

    private fun finish(state: VpnState, message: String) = synchronized(lifecycleLock) {
        publish(state, message)
        closeTunnel()
        stopSelf()
    }

    private fun closeTunnel() {
        vpnJob?.cancel()
        vpnJob = null
        val connection = tunnel
        tunnel = null
        connection?.close()
        @Suppress("DEPRECATION")
        stopForeground(true)
    }

    private fun startVpnForeground() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun handleDnsPacket(packet: ByteArray, connection: DnsTunnel): ByteArray? {
        val parsed = Ipv4UdpDnsPacket.parse(packet, localDnsAddress) ?: return null
        val question = DnsMessage.parseQuery(parsed.payload) ?: return null
        val shouldBlock = !domainProfiles.isTemporarilyUnblocked() &&
            DomainRules.matches(question.domain, domainProfiles.activeDomains())

        val dnsResponse = if (shouldBlock) {
            DnsMessage.errorResponse(parsed.payload, 3)
        } else {
            val upstreamResponse = connection.forwarder.forward(parsed.payload)
            synchronized(lifecycleLock) {
                if (tunnel === connection) {
                    val message = if (upstreamResponse == null) "DNS interface active; the last upstream query failed." else "DNS filtering active."
                    if (publish(VpnState.ACTIVE, message)) updateNotification()
                }
            }
            upstreamResponse ?: DnsMessage.errorResponse(parsed.payload, 2)
        } ?: return null

        return parsed.buildUdpResponse(dnsResponse)
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, createNotification())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DNS Sinkhole VPN Status",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Local DNS filter")
            .setContentText(status.value.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(status.value.message))
            .setSmallIcon(android.R.drawable.ic_secure)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onRevoke() {
        finish(VpnState.REVOKED, "VPN permission revoked; DNS filtering is off.")
        super.onRevoke()
    }

    override fun onDestroy() {
        synchronized(lifecycleLock) {
            if (status.value.state != VpnState.FAILED && status.value.state != VpnState.REVOKED) {
                publish(VpnState.STOPPED, "DNS filtering stopped.")
            }
            closeTunnel()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private class DnsTunnel(
        val descriptor: ParcelFileDescriptor,
        val input: ParcelFileDescriptor.AutoCloseInputStream,
        val output: ParcelFileDescriptor.AutoCloseOutputStream,
        val forwarder: UdpDnsForwarder
    ) : Closeable {
        override fun close() {
            forwarder.close()
            input.closeQuietly()
            output.closeQuietly()
            descriptor.closeQuietly()
        }
    }
}

private fun Closeable?.closeQuietly() {
    try {
        this?.close()
    } catch (_: IOException) {
        // Closing another independently owned descriptor still proceeds.
    }
}
