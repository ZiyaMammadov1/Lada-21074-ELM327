package az.vazpanel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Trip yazilarken bildiris gosterir ki, basqa tetbiqe (mes. xerite) kecende Android bizi dayandirmasin. */
class TripService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val b = if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("trip", "Trip", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "trip")
        } else @Suppress("DEPRECATION") Notification.Builder(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = b.setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("VAZ Panel")
            .setContentText("Trip yazılır").setContentIntent(open).setOngoing(true).build()
        val types = i?.getIntExtra("types", 0) ?: 0
        try {
            if (Build.VERSION.SDK_INT >= 29 && types != 0) startForeground(1, n, types) else startForeground(1, n)
        } catch (_: Exception) {
            stopSelf()   // icaze yoxdur: trip yene yazilir, sadece arxa fonda dayana biler
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(c: Context, gps: Boolean, bt: Boolean) {
            var types = 0
            if (Build.VERSION.SDK_INT >= 29) {
                if (gps) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                if (bt) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                if (types == 0) return
            }
            val i = Intent(c, TripService::class.java).putExtra("types", types)
            try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) } catch (_: Exception) {}
        }

        fun stop(c: Context) { c.stopService(Intent(c, TripService::class.java)) }
    }
}
