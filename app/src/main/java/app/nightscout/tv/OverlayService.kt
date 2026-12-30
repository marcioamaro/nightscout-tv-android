package app.nightscout.tv

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast

class OverlayService : Service() {
    private val monitor by lazy { TvMonitor.get(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "close" || !Settings.canDrawOverlays(this)) {
            monitor.removeFloatingWindow()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val channel = NotificationChannel("overlay", "Floating window", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)!!.createNotificationChannel(channel)
            val open = PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE)
            val close = PendingIntent.getService(this, 1,
                Intent(this, OverlayService::class.java).setAction("close"), PendingIntent.FLAG_IMMUTABLE)
            startForeground(1, Notification.Builder(this, channel.id)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("Nightscout TV")
                .setContentText("Floating window active")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Close window", close).build())
                .build())
            // A null intent restores the window after Android restarted this service.
            if (intent == null) monitor.attachWindow()
            if (monitor.overlayView != null) {
                monitor.startPolling()
                return START_STICKY
            }
        } catch (_: RuntimeException) {
            Toast.makeText(this, "Could not keep the floating window active", Toast.LENGTH_LONG).show()
            monitor.removeFloatingWindow()
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        monitor.removeFloatingWindow()
        super.onDestroy()
    }
}
