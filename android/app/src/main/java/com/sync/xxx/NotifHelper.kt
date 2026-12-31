package com.sync.xxx

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Helper notifikasi native: channel, notif chat, notif panggilan masuk (full-screen), dan simpan token FCM.
 */
object NotifHelper {
    const val CH_CHAT = "chat_messages"
    const val CH_CALL = "incoming_calls"
    const val NOTIF_CALL_ID = 1001
    const val EXTRA_CALL = "open_call"
    const val EXTRA_ANSWER = "call_answer"

    private const val PREFS = "notif_prefs"
    private const val KEY_TOKEN = "fcm_token"
    private const val KEY_FS_ASKED = "fullscreen_asked"

    // true saat MainActivity sedang di depan. Saat itu popup dalam app (JS) yang dipakai, bukan notif sistem.
    @Volatile
    var inForeground = false

    // Chat yang sedang dibuka di layar. Notif dari chat ini tidak perlu muncul lagi.
    @Volatile
    var activeChat = ""

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return

        val chat = NotificationChannel(CH_CHAT, "Pesan baru", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "Notifikasi pesan chat baru" }

        val ringAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val call = NotificationChannel(CH_CALL, "Panggilan masuk", NotificationManager.IMPORTANCE_HIGH)
            .apply {
                description = "Notifikasi panggilan masuk"
                setSound(Settings.System.DEFAULT_RINGTONE_URI, ringAttrs)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

        nm.createNotificationChannels(listOf(chat, call))
    }

    fun canPost(ctx: Context): Boolean {
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun showChat(ctx: Context, title: String, body: String, tag: String) {
        if (inForeground && tag == activeChat) return
        if (!canPost(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_CHAT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(ctx, null))
            .build()
        notifySafe(ctx, tag.hashCode(), n)
    }

    fun showCall(ctx: Context, callId: String, name: String, video: Boolean) {
        // panggilan selalu ditampilkan (termasuk saat app di depan) supaya tidak pernah terlewat
        if (!canPost(ctx)) return
        val pi = launchIntent(ctx, callId)
        val n = NotificationCompat.Builder(ctx, CH_CALL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (video) "Panggilan video masuk" else "Panggilan masuk")
            .setContentText(name)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
        notifySafe(ctx, NOTIF_CALL_ID, n)
    }

    // Undangan main: saat app terbuka, popup undangan dari web yang tampil (tidak perlu notif sistem)
    fun showInvite(ctx: Context, title: String, body: String) {
        if (inForeground || !canPost(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_CHAT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(ctx, null))
            .build()
        notifySafe(ctx, 2001, n)
    }

    fun cancelCall(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancel(NOTIF_CALL_ID)
    }

    private fun notifySafe(ctx: Context, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
            // izin POST_NOTIFICATIONS belum ada
        }
    }

    private fun launchIntent(ctx: Context, callId: String?, answer: Boolean = false): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (callId != null) putExtra(EXTRA_CALL, callId)
            if (answer) putExtra(EXTRA_ANSWER, true)
        }
        return PendingIntent.getActivity(
            ctx,
            (callId?.hashCode() ?: 0) + (if (answer) 1 else 0),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun saveToken(ctx: Context, token: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TOKEN, token).apply()
    }

    fun savedToken(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    // Android 14+: izin full-screen intent harus diberi user. Dibuka sekali saja.
    fun requestFullScreenIfNeeded(act: Activity) {
        if (Build.VERSION.SDK_INT < 34) return
        val nm = act.getSystemService(NotificationManager::class.java) ?: return
        if (nm.canUseFullScreenIntent()) return
        val prefs = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_FS_ASKED, false)) return
        prefs.edit().putBoolean(KEY_FS_ASKED, true).apply()
        try {
            act.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${act.packageName}"))
            )
        } catch (_: Exception) {
        }
    }
}
