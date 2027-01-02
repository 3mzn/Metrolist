package com.metrolist.music.beattransfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Keeps the receiver process eligible while beat transfer is enabled (plan §5.1).
 * Declared `connectedDevice`; `CHANGE_WIFI_MULTICAST_STATE` (already declared) is the
 * qualifying permission on API 34+. Start only from a visible/foreground context.
 */
@dagger.hilt.android.AndroidEntryPoint
class BeatReceiveService : Service() {
    @javax.inject.Inject
    lateinit var manager: BeatTransferManager

    // Keeps MusicService (the player, and BeatHost) alive while this phone can receive.
    private val player = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: android.content.ComponentName?, binder: IBinder?) = Unit
        override fun onServiceDisconnected(name: android.content.ComponentName?) = Unit
    }
    private var bound = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        manager.stopReceiving()
        if (bound) runCatching { unbindService(player) }
        super.onDestroy()
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Beat transfer", NotificationManager.IMPORTANCE_LOW)
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Ready to receive")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Throwable) {
            android.util.Log.w("BeatTransfer", "startForeground failed", e)
        }
        manager.startReceiving()
        bound = bindService(
            Intent(this, com.metrolist.music.playback.MusicService::class.java),
            player,
            Context.BIND_AUTO_CREATE,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    companion object {
        private const val CHANNEL = "beat_transfer"
        private const val NOTIF_ID = 7914

        fun start(context: Context) {
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, BeatReceiveService::class.java),
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, BeatReceiveService::class.java)) }
        }
    }
}
