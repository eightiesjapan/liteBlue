package org.stocklite.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps a game art download going while a game is played or the screen is off. Lives only as long as the download.
 */
class ScrapeService : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("scrape", "Game art download", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "scrape").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("frontBlue").setContentText("Downloading game art").setOngoing(true).build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (cpu == null) {
            cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiteBlue:scrape").apply { acquire(6 * 3600_000L) }
            wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "LiteBlue:scrape").apply { acquire() }
        }
        Scraper.runPending { stopSelf(startId) }
        return START_NOT_STICKY
    }

    /** Android 15+: background downloads get a few hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) { Scraper.stopRun(); stopSelf() }

    override fun onDestroy() {
        runCatching { if (cpu?.isHeld == true) cpu?.release() }
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        super.onDestroy()
    }
}
