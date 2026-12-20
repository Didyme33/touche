package com.didyme.touche.moteurs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.didyme.touche.R
import com.didyme.touche.ui.SettingsActivity

/**
 * Garde la file de téléchargement en vie, clavier fermé ou écran éteint, avec une notification
 * qui montre la progression. S'arrête seule quand la file est vide.
 */
class DownloadService : Service() {
    private val downloads by lazy { ModelDownloads.get(this) }
    private val catalog by lazy { Catalog.get(this) }
    private var last = 0L
    private val listener: () -> Unit = { update() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Téléchargement des modèles", NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(ID, build("Préparation…", 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        downloads.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        update()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        downloads.removeListener(listener)
        super.onDestroy()
    }

    private fun update() {
        val active = downloads.snapshot().filterValues { it.error == null }
        if (active.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val now = System.currentTimeMillis()
        if (now - last < 1000) return
        last = now
        val (id, d) = active.entries.firstOrNull { it.value.running }?.toPair() ?: active.entries.first().toPair()
        val m = catalog[id] ?: return
        val text = when {
            d.waitingNetwork -> "En attente du réseau"
            d.running -> "${mo(d.done)} sur ${mo(m.sizeBytes)}"
            else -> "En attente"
        }
        val title = m.name + if (active.size > 1) " (+${active.size - 1})" else ""
        getSystemService(NotificationManager::class.java).notify(ID, build("$title · $text", d.done, m.sizeBytes))
    }

    private fun build(text: String, done: Long, total: Long): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Touche télécharge un modèle")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .apply { if (total > 0) setProgress(1000, (done * 1000 / total).toInt(), false) }
            .build()
    }

    private fun mo(b: Long) = if (b >= 1_000_000_000) "%.1f Go".format(java.util.Locale.FRANCE, b / 1e9) else "${b / 1_000_000} Mo"

    private companion object {
        const val CHANNEL = "downloads"
        const val ID = 3
    }
}
