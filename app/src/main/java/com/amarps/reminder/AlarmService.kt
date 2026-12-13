package com.amarps.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class AlarmService : Service() {

    companion object {
        const val ACTION_START = "com.amarps.reminder.ACTION_START_ALARM"
        const val ACTION_DISMISS = "com.amarps.reminder.ACTION_DISMISS_ALARM"
        private const val CHANNEL_ID = "amar_ps_alarm_channel_v2"
        private const val FOREGROUND_NOTIFICATION_ID = 9001
        private const val MAX_RING_DURATION_MS = 60_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentSpokenText: String = ""
    private var isStopped = false

    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (isStopped) return
            if (tts?.isSpeaking == true) {
                handler.postDelayed(this, 2000L)
                return
            }
            playRingtoneBurst()
            handler.postDelayed({
                if (!isStopped) speakText(currentSpokenText)
            }, 1800L)
            handler.postDelayed(this, 7500L)
        }
    }

    private val autoStopRunnable = Runnable {
        stopAlarmAndSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS) {
            stopAlarmAndSelf()
            return START_NOT_STICKY
        }

        val id = intent?.getIntExtra("id", 1001) ?: 1001
        val title = intent?.getStringExtra("title") ?: "⏰ পিএস রিমাইন্ডার!"
        val message = intent?.getStringExtra("message") ?: "আপনার একটি নির্ধারিত রিমাইন্ডার রয়েছে।"

        isStopped = false
        val cleanSpeech = message
            .replace("স্যার, আপনার নির্ধারিত কাজ রয়েছে:", "")
            .replace(Regex("\\(কল:[^)]*\\)"), "")
            .replace(Regex("[⏰📞📅✔️🗑️↩️]"), "")
            .trim()
        currentSpokenText = cleanSpeech.ifBlank { "রিমাইন্ডার।" }

        createAlarmChannel()
        val notification = buildAlarmNotification(id, title, message)
        startForeground(FOREGROUND_NOTIFICATION_ID, notification)

        acquireWakeLock()
        initTtsIfNeeded()

        handler.removeCallbacks(repeatRunnable)
        handler.removeCallbacks(autoStopRunnable)
        handler.post(repeatRunnable)
        handler.postDelayed(autoStopRunnable, MAX_RING_DURATION_MS)

        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "AmarPS:AlarmServiceWakeLock"
            ).apply {
                acquire(MAX_RING_DURATION_MS + 5_000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun createAlarmChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Amar PS Alarms",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Background alarm ringtone and voice reminders"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 300, 500)
                    setSound(null, null)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildAlarmNotification(id: Int, title: String, message: String) =
        run {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("from_alarm", true)
            }
            val openPendingIntent = PendingIntent.getActivity(
                this,
                id,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val dismissIntent = Intent(this, AlarmService::class.java).apply {
                action = ACTION_DISMISS
            }
            val dismissPendingIntent = PendingIntent.getService(
                this,
                9999,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setOngoing(true)
                .setAutoCancel(false)
                .setVibrate(longArrayOf(0, 500, 300, 500))
                .setContentIntent(openPendingIntent)
                .setFullScreenIntent(openPendingIntent, true)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "বন্ধ করুন",
                    dismissPendingIntent
                )
                .build()
        }

    private fun initTtsIfNeeded() {
        if (tts != null) return
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val bnLocale = Locale("bn", "BD")
                val res = tts?.setLanguage(bnLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale.US
                }
                tts?.setSpeechRate(0.95f)
                tts?.setPitch(1.1f)
                ttsReady = true
            }
        }
    }

    private fun playRingtoneBurst() {
        try {
            mediaPlayer?.release()
            mediaPlayer = null

            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(applicationContext, alarmUri)
                isLooping = false
                prepare()
                start()
            }

            handler.postDelayed({
                try {
                    if (mediaPlayer?.isPlaying == true) {
                        mediaPlayer?.stop()
                    }
                    mediaPlayer?.release()
                    mediaPlayer = null
                } catch (_: Exception) {
                }
            }, 1600L)
        } catch (_: Exception) {
        }
    }

    private fun speakText(text: String) {
        if (!ttsReady || text.isBlank()) return
        try {
            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_ALARM)
            }
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "alarm_tts_${System.currentTimeMillis()}")
        } catch (_: Exception) {
        }
    }

    private fun stopAlarmAndSelf() {
        isStopped = true
        handler.removeCallbacksAndMessages(null)
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null

        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ttsReady = false

        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isStopped = true
        handler.removeCallbacksAndMessages(null)
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
