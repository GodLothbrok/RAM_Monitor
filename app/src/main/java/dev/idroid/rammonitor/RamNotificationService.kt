package dev.idroid.rammonitor

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.Locale

class RamNotificationService : Service() {

    companion object {
        const val CHANNEL_ID = "ram_monitor_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "dev.idroid.rammonitor.ACTION_STOP"
        const val ACTION_CLEAN_RAM = "dev.idroid.rammonitor.ACTION_CLEAN_RAM"
    }

    private lateinit var activityManager: ActivityManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var powerManager: PowerManager
    private val handler = Handler(Looper.getMainLooper())

    private val updateRunnable = object : Runnable {
        override fun run() {
            val notification = buildRamNotification()
            notificationManager.notify(NOTIFICATION_ID, notification)
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CLEAN_RAM -> {
                cleanRamSafely()
            }
        }

        startForeground(NOTIFICATION_ID, buildRamNotification())
        handler.removeCallbacks(updateRunnable)
        handler.post(updateRunnable)
        return START_STICKY
    }

    private fun cleanRamSafely() {
        val beforeMem = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(beforeMem)

        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(0)
        }

        var cleanedCount = 0
        for (appInfo in packages) {
            val pkg = appInfo.packageName

            // 1. Lewati aplikasi sendiri & aplikasi sistem/bawaan Samsung
            if (pkg == packageName) continue
            val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (isSystemApp) continue

            // 2. Lewati aplikasi yang berstatus "Unrestricted" (diabaikan dari optimasi baterai)
            if (powerManager.isIgnoringBatteryOptimizations(pkg)) continue

            // 3. Bersihkan proses background/cached secara aman
            activityManager.killBackgroundProcesses(pkg)
            cleanedCount++
        }

        // Perbarui tampilan notifikasi segera setelah pembersihan
        handler.postDelayed({
            val afterMem = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(afterMem)
            val freedMb = ((afterMem.availMem - beforeMem.availMem) / (1024.0 * 1024.0)).coerceAtLeast(0.0)

            notificationManager.notify(NOTIFICATION_ID, buildRamNotification())
            Toast.makeText(
                applicationContext,
                String.format(Locale.US, "Cebong RAM: %.0f MB dibebaskan (%d app diproses)", freedMb, cleanedCount),
                Toast.LENGTH_SHORT
            ).show()
        }, 400L)
    }

    private fun buildRamNotification(): Notification {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val totalGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val availGb = memInfo.availMem / (1024.0 * 1024.0 * 1024.0)
        val usedGb = totalGb - availGb
        val usedPercent = ((usedGb / totalGb) * 100).toInt()

        val title = String.format(
            Locale.US,
            "Sisa RAM: %.2f GB / %.2f GB",
            availGb,
            totalGb
        )
        val content = String.format(
            Locale.US,
            "Terpakai: %.2f GB (%d%%)",
            usedGb,
            usedPercent
        )

        // Tombol 1: Bersihkan RAM
        val cleanIntent = Intent(this, RamNotificationService::class.java).apply {
            action = ACTION_CLEAN_RAM
        }
        val cleanPendingIntent = PendingIntent.getService(
            this,
            1,
            cleanIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Tombol 2: Matikan Layanan
        val stopIntent = Intent(this, RamNotificationService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ram_tadpole)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(android.R.drawable.ic_menu_delete, "Bersihkan RAM", cleanPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Matikan", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cebong RAM",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan sisa dan total RAM di bilah notifikasi"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(updateRunnable)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
