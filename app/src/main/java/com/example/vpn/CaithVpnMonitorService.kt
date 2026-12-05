package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.CaithVpnApplication
import com.example.MainActivity
import com.example.R
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class CaithVpnMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        val initialNotification = buildNotification(
            title = "CAITHVPN",
            content = "Initializing WireGuard tunnel..."
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }
        observeVpnState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            val app = application as? CaithVpnApplication
            app?.vpnController?.disconnect("Disconnected from notification")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun observeVpnState() {
        val app = application as? CaithVpnApplication ?: return
        val manager = getSystemService(NotificationManager::class.java)
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            app.vpnController.connectionState.collectLatest { state ->
                when (state) {
                    is VpnConnectionState.Connecting -> {
                        manager.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                "CAITHVPN — Connecting",
                                "${state.serverName}: ${state.stage}"
                            )
                        )
                    }
                    is VpnConnectionState.Connected -> {
                        val rxStr = formatBytesCompact(state.rxBytes)
                        val txStr = formatBytesCompact(state.txBytes)
                        manager.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                "CAITHVPN Connected • ${state.assignedIp}",
                                "${state.serverName} (${state.networkLabel}) • ↓ $rxStr  ↑ $txStr"
                            )
                        )
                    }
                    is VpnConnectionState.Reconnecting -> {
                        manager.notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                "CAITHVPN — Reconnecting",
                                state.reason
                            )
                        )
                    }
                    is VpnConnectionState.ConnectionFailed,
                    is VpnConnectionState.Disconnected -> {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "CAITHVPN Tunnel Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent notification while WireGuard VPN tunnel is active"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(this, CaithVpnMonitorService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val disconnectPending = PendingIntent.getService(
            this,
            1,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, "Disconnect", disconnectPending)
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "caithvpn_tunnel_channel"
        const val NOTIFICATION_ID = 2041
        const val ACTION_DISCONNECT = "com.example.vpn.ACTION_DISCONNECT"

        fun formatBytesCompact(bytes: Long): String {
            return when {
                bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
                bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
                bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }
    }
}
