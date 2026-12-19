package com.cooking.app.utils

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cooking.app.MainActivity
import com.cooking.app.R
import com.cooking.app.repositories.FridgeStore
import java.util.Calendar

internal class FridgeReminder(private val context: Context) {
    private val state = context.getSharedPreferences("fridge_reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val alarm = PendingIntent.getBroadcast(context, 96, Intent(context, FridgeReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun activate(userId: Long) {
        if (userId != state.getLong("user", 0)) notifications.cancel(96)
        state.edit().putLong("user", userId).apply()
        schedule()
    }

    fun clear() {
        state.edit().remove("user").apply()
        alarms.cancel(alarm)
        notifications.cancel(96)
    }

    fun schedule(deliver: Boolean = false) {
        alarms.cancel(alarm)
        val user = state.getLong("user", 0).takeIf { it > 0 } ?: return
        if (!notifications.areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return
        val today = FridgeStore.today()
        val now = System.currentTimeMillis()
        val key = "sent_$user"
        val dated = FridgeStore(context, user).load().filter { (it.expiresOn ?: 0) >= today }
        val tokens = dated.associateWith { "${it.id}:${it.expiresOn}" }
        val sent = state.getStringSet(key, emptySet()).orEmpty().intersect(tokens.values.toSet()).toMutableSet()
        val pending = dated.filter { tokens.getValue(it) !in sent }
        val due = pending.filter { remindAt(it.expiresOn!!) <= now }
        if (deliver && due.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(NotificationChannel("fridge_expiry", "Hạn dùng trong tủ lạnh",
                    NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(context, 97, Intent(context, MainActivity::class.java)
                .setAction(MainActivity.OPEN_FRIDGE).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val detail = due.joinToString("\n") { "${it.name} • ${FridgeStore.dateLabel(it.expiresOn!!)}" }
            notifications.notify(96, NotificationCompat.Builder(context, "fridge_expiry")
                .setSmallIcon(R.drawable.ic_fridge).setContentTitle("Nguyên liệu sắp đến hạn")
                .setContentText("Bạn có ${due.size} nguyên liệu cần kiểm tra.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open).setAutoCancel(true).build())
            sent.addAll(due.map { tokens.getValue(it) })
        }
        state.edit().putStringSet(key, sent).apply()
        pending.filter { tokens.getValue(it) !in sent }.minOfOrNull { remindAt(it.expiresOn!!) }?.let {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(now + 1000, it), alarm)
        }
    }

    private fun remindAt(date: Int) = Calendar.getInstance().apply {
        clear()
        set(date / 10000, date / 100 % 100 - 1, date % 100, 9, 0)
        add(Calendar.DAY_OF_MONTH, -1)
    }.timeInMillis
}

class FridgeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FridgeReminder(context).schedule(deliver = intent.action == null)
    }
}
