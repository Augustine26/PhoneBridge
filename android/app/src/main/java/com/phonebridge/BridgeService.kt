package com.phonebridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder

/** Foreground service that keeps the WebSocket server alive in the background. */
class BridgeService : Service() {
    companion object {
        const val ACTION_STOP = "com.phonebridge.STOP"
        const val ACTION_SCREEN = "com.phonebridge.SCREEN"
        const val PORT = 8765
        private const val CHANNEL = "bridge"

        fun pairCode(ctx: Context): String {
            val p = ctx.getSharedPreferences("pb", MODE_PRIVATE)
            return p.getString("code", null) ?: (100000 + java.security.SecureRandom().nextInt(900000)).toString()
                .also { p.edit().putString("code", it).apply() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Screen.release()
                Bridge.server?.stop(); Bridge.server = null
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SCREEN -> {
                startFg(true)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>("data")
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                if (data != null) Screen.attach(this, mpm.getMediaProjection(intent.getIntExtra("code", 0), data))
            }
            else -> startFg(false)
        }
        if (Bridge.server == null) {
            Bridge.server = BridgeServer(applicationContext, PORT, pairCode(this)).also { it.start() }
        }
        return START_STICKY
    }

    private fun startFg(media: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "PhoneBridge", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("PhoneBridge is running")
            .setContentText("Ready to connect to your PC")
            .setSmallIcon(android.R.drawable.stat_notify_sync).build()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (media) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            startForeground(1, n, type)
        } else startForeground(1, n)
    }

    override fun onDestroy() { super.onDestroy() }
}
