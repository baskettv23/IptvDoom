package com.iptvdoom.app.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.iptvdoom.app.IptvDoomApp
import com.iptvdoom.app.R
import com.iptvdoom.app.data.db.AppDatabase
import com.iptvdoom.app.data.db.entity.ReminderEntity
import com.iptvdoom.app.ui.MainActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recordatorios de la EPG con AlarmManager. Se usan alarmas inexactas
 * (setAndAllowWhileIdle) para no pedir el permiso de alarmas exactas;
 * el aviso llega 2 minutos antes del inicio.
 */
@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
) {
    private val dao = db.reminderDao()
    fun observeAll() = dao.observeAll()

    /** Devuelve true si se creó, false si ya existía (y se eliminó: alterna). */
    suspend fun toggle(channelKey: String, channelName: String, title: String, start: Long): Boolean {
        val existing = dao.find(channelKey, start)
        if (existing != null) {
            cancel(existing); return false
        }
        val r = ReminderEntity(channelKey = channelKey, channelName = channelName, programTitle = title, startTime = start)
        val id = dao.insert(r)
        schedule(r.copy(id = id))
        return true
    }

    suspend fun cancel(r: ReminderEntity) {
        alarmManager().cancel(pendingIntent(r))
        dao.delete(r.id)
    }

    suspend fun rescheduleAll() {
        dao.upcoming(System.currentTimeMillis()).forEach { schedule(it) }
    }

    private fun schedule(r: ReminderEntity) {
        val at = (r.startTime - 2 * 60_000L).coerceAtLeast(System.currentTimeMillis() + 1000)
        alarmManager().setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent(r))
    }

    private fun alarmManager() = context.getSystemService(AlarmManager::class.java)

    private fun pendingIntent(r: ReminderEntity): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_ID, r.id)
            putExtra(ReminderReceiver.EXTRA_KEY, r.channelKey)
            putExtra(ReminderReceiver.EXTRA_CHANNEL, r.channelName)
            putExtra(ReminderReceiver.EXTRA_TITLE, r.programTitle)
        }
        return PendingIntent.getBroadcast(
            context, r.id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/** Muestra la notificación del recordatorio; al tocarla abre el canal. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val channel = intent.getStringExtra(EXTRA_CHANNEL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val id = intent.getLongExtra(EXTRA_ID, 0).toInt()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_PLAY_KEY, key)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, IptvDoomApp.CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Empieza pronto: $title")
            .setContentText("En $channel")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(10_000 + id, n)
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_KEY = "key"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_TITLE = "title"
    }
}

/** Acceso a Hilt desde receptores sin @AndroidEntryPoint. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReceiverEntryPoint {
    fun reminderScheduler(): ReminderScheduler
}

/** Tras reiniciar el equipo, las alarmas se pierden: se vuelven a programar. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val scheduler = EntryPointAccessors
            .fromApplication(context.applicationContext, ReceiverEntryPoint::class.java)
            .reminderScheduler()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { scheduler.rescheduleAll() } finally { pending.finish() }
        }
    }
}
