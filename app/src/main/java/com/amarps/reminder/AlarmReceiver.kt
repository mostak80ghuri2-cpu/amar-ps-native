package com.amarps.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

object AlarmScheduler {
    private const val PREF_NAME = "amar_ps_alarms"
    private const val KEY_ALARMS = "alarms_json"

    fun schedule(context: Context, id: Int, title: String, message: String, triggerAtMillis: Long) {
        if (triggerAtMillis <= System.currentTimeMillis() - 5_000L) {
            return
        }
        saveAlarm(context, id, title, message, triggerAtMillis)
        scheduleInternal(context, id, title, message, triggerAtMillis)
    }

    fun cancel(context: Context, id: Int) {
        removeStoredAlarm(context, id)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    fun rescheduleAll(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val kept = JSONArray()
        val now = System.currentTimeMillis()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optInt("id", -1)
            val triggerAt = obj.optLong("triggerAtMillis", 0L)
            val title = obj.optString("title", "⏰ পিএস রিমাইন্ডার!")
            val message = obj.optString("message", "")
            if (id != -1 && triggerAt > now - 5_000L) {
                kept.put(obj)
                scheduleInternal(context, id, title, message, triggerAt)
            }
        }
        prefs.edit().putString(KEY_ALARMS, kept.toString()).apply()
    }

    fun removeStoredAlarm(context: Context, id: Int) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", -1) != id) {
                kept.put(obj)
            }
        }
        prefs.edit().putString(KEY_ALARMS, kept.toString()).apply()
    }

    private fun saveAlarm(context: Context, id: Int, title: String, message: String, triggerAtMillis: Long) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val updated = JSONArray()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optInt("id", -1) != id) {
                updated.put(obj)
            }
        }

        updated.put(JSONObject().apply {
            put("id", id)
            put("title", title)
            put("message", message)
            put("triggerAtMillis", triggerAtMillis)
        })
        prefs.edit().putString(KEY_ALARMS, updated.toString()).apply()
    }

    private fun scheduleInternal(context: Context, id: Int, title: String, message: String, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("id", id)
            putExtra("title", title)
            putExtra("message", message)
        }
        val alarmPendingIntent = PendingIntent.getBroadcast(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent)
                return
            }
            val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent)
            alarmManager.setAlarmClock(clockInfo, alarmPendingIntent)
        } catch (_: Exception) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent)
            } catch (_: Exception) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent)
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            AlarmScheduler.rescheduleAll(context)
            return
        }

        val id = intent.getIntExtra("id", 1001)
        val title = intent.getStringExtra("title") ?: "⏰ পিএস রিমাইন্ডার!"
        val message = intent.getStringExtra("message") ?: "আপনার একটি নির্ধারিত রিমাইন্ডার রয়েছে।"

        AlarmScheduler.removeStoredAlarm(context, id)

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "AmarPS:ReceiverWakeLock"
        )
        wakeLock.acquire(5_000L)

        val serviceIntent = Intent(context, AlarmService::class.java).apply {
            this.action = AlarmService.ACTION_START
            putExtra("id", id)
            putExtra("title", title)
            putExtra("message", message)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
