package com.fetchly.browser

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

// Keeps downloads running when the app is in the background
class DownloadService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("dl", "Downloads", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, build("Starting download…", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (wake == null) wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetchly:dl").apply { acquire(3 * 60 * 60 * 1000L) }
        h.removeCallbacksAndMessages(null)
        h.post(object : Runnable {
            override fun run() {
                val act = MainActivity.dlInstance?.items?.filter { it.state == "Downloading" || it.state == "Saving" } ?: emptyList()
                if (act.isEmpty()) { stopSelf(); return }
                val d = act[0]
                nm.notify(1, build("${act.size} downloading · ${d.name}", d.percent()))
                h.postDelayed(this, 1000)
            }
        })
        return START_NOT_STICKY
    }

    private fun build(text: String, pct: Int): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "dl").setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Fetchly")
            .setContentText(text).setProgress(100, pct, false).setOngoing(true).setContentIntent(pi).build()
    }

    override fun onDestroy() { h.removeCallbacksAndMessages(null); wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
