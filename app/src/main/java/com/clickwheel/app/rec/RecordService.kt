package com.clickwheel.app.rec

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.clickwheel.app.MainActivity
import com.clickwheel.app.R

/** Keeps a recording going with the screen off or another app in front, with a notification saying so. */
class RecordService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm?.createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).putExtra("openRecorder", true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val what = intent?.getStringExtra("what") ?: "Recording"
        val n = NotificationCompat.Builder(this, "rec")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("● $what")
            .setContentText("NotesPlayer is recording – open it to stop")
            .setOngoing(true).setContentIntent(open).build()
        val ok = runCatching {
            ServiceCompat.startForeground(this, 11, n,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        }.isSuccess
        // Android refuses a microphone service without permission (or from the background): stop cleanly rather
        // than be killed for not going to the foreground
        if (!ok) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        fun start(c: Context, what: String) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.RECORD_AUDIO) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val i = Intent(c, RecordService::class.java).putExtra("what", what)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, RecordService::class.java)) } }
    }
}
