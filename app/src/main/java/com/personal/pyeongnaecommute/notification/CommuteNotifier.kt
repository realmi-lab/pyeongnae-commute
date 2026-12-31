package com.personal.pyeongnaecommute.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.personal.pyeongnaecommute.MainActivity
import com.personal.pyeongnaecommute.R
import com.personal.pyeongnaecommute.data.CommuteDirection
import com.personal.pyeongnaecommute.data.CommutePrefs
import com.personal.pyeongnaecommute.data.FetchResult
import com.personal.pyeongnaecommute.data.ScheduleSlot

object CommuteNotifier {

    const val CHANNEL_ID = "commute_alert_channel"
    private const val CHANNEL_NAME = "출퇴근 소요시간 알림"
    private const val CHANNEL_DESC = "출근·퇴근 예약 시간 네이버지도 실시간 소요시간 알림"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = CHANNEL_DESC
                enableVibration(true)
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showCommuteResult(context: Context, slot: ScheduleSlot, result: FetchResult) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val dir = slot.direction
        val prefs = CommutePrefs(context)
        val slotLabel = prefs.getSlotTimeLabel(slot)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_DIRECTION, dir.id)
        }
        val openAppPi = PendingIntent.getActivity(
            context,
            slot.requestCode + 1000,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openMapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_NAVER_MAP, true)
            putExtra(MainActivity.EXTRA_DIRECTION, dir.id)
        }
        val openMapPi = PendingIntent.getActivity(
            context,
            slot.requestCode + 2000,
            openMapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_car)
            .setContentIntent(openAppPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)

        when (result) {
            is FetchResult.Success -> {
                val record = result.record
                val todaySummary = ScheduleSlot.slotsFor(dir).joinToString(" · ") { s ->
                    val r = prefs.getTodaySlotRecord(s)
                    val sTime = prefs.getSlotTimeLabel(s)
                    if (r != null) "$sTime ${r.formattedShortDuration()}" else "$sTime --"
                }

                val title = "$slotLabel ${dir.label} 약 ${record.formattedDuration()}"
                val shortText = "${record.estimatedArrivalLabel()} · ${record.formattedDistanceKm()} · ${record.formattedShortToll()}"
                val bigText = buildString {
                    append("${dir.startName} → ${dir.goalName}\n")
                    append("예상 소요: ${record.formattedDuration()} (${record.estimatedArrivalLabel()})\n")
                    append("거리 ${record.formattedDistanceKm()} · ${record.formattedToll()} · ${record.routeOptionLabel()}\n")
                    append("오늘 ${dir.label}: $todaySummary")
                }

                builder
                    .setContentTitle(title)
                    .setContentText(shortText)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                    .addAction(R.drawable.ic_map, "네이버지도 길안내", openMapPi)
            }

            is FetchResult.Error -> {
                builder
                    .setContentTitle("$slotLabel ${dir.label} 조회 실패")
                    .setContentText(result.message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText("${result.message}\n탭하여 앱에서 확인하세요."))
            }
        }

        try {
            NotificationManagerCompat.from(context).notify(slot.requestCode, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked concurrently
        }
    }

    fun showTestNotification(context: Context, direction: CommuteDirection = CommuteDirection.MORNING) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val prefs = CommutePrefs(context)
        val latest = prefs.getLatestRecord(direction)

        val openAppPi = PendingIntent.getActivity(
            context,
            9901,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_DIRECTION, direction.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openMapPi = PendingIntent.getActivity(
            context,
            9902,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_NAVER_MAP, true)
                putExtra(MainActivity.EXTRA_DIRECTION, direction.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (latest != null) {
            "[테스트] ${direction.label} 최근 조회 약 ${latest.formattedDuration()}"
        } else {
            "[테스트] 평내 출퇴근 알림 정상 동작"
        }

        val text = if (latest != null) {
            "${latest.timeLabel} 기준 · ${latest.formattedDistanceKm()} · ${latest.formattedShortToll()}"
        } else {
            "${direction.startName} → ${direction.goalName}"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(R.drawable.ic_map, "네이버지도 열기", openMapPi)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(9900, notification)
        } catch (_: SecurityException) {
            // Ignore
        }
    }
}
