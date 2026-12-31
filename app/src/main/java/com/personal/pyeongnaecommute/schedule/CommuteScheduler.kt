package com.personal.pyeongnaecommute.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.personal.pyeongnaecommute.data.CommuteDirection
import com.personal.pyeongnaecommute.data.CommutePrefs
import com.personal.pyeongnaecommute.data.IntervalTimelinePoint
import com.personal.pyeongnaecommute.data.ScheduleSlot
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object CommuteScheduler {

    const val ACTION_SCHEDULED_CHECK = "com.personal.pyeongnaecommute.ACTION_SCHEDULED_CHECK"
    const val ACTION_PERIODIC_REFRESH = "com.personal.pyeongnaecommute.ACTION_PERIODIC_REFRESH"
    const val EXTRA_SLOT_ID = "extra_slot_id"
    const val EXTRA_DIRECTION = "extra_direction"

    fun canScheduleExactAlarms(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun isWeekend(calendar: Calendar = Calendar.getInstance()): Boolean {
        val dow = calendar.get(Calendar.DAY_OF_WEEK)
        return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    }

    fun isInPauseWindow(
        hour: Int,
        minute: Int,
        pauseStartHour: Int,
        pauseStartMinute: Int,
        pauseEndHour: Int,
        pauseEndMinute: Int
    ): Boolean {
        val current = hour * 60 + minute
        val start = pauseStartHour * 60 + pauseStartMinute
        val end = pauseEndHour * 60 + pauseEndMinute
        if (start == end) return false
        return if (start < end) {
            current in start until end
        } else {
            current >= start || current < end
        }
    }

    fun isCurrentlyPaused(
        prefs: CommutePrefs,
        direction: CommuteDirection,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!prefs.isPauseWindowEnabled(direction)) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return isInPauseWindow(
            hour = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
            pauseStartHour = prefs.getPauseStartHour(direction),
            pauseStartMinute = prefs.getPauseStartMinute(direction),
            pauseEndHour = prefs.getPauseEndHour(direction),
            pauseEndMinute = prefs.getPauseEndMinute(direction)
        )
    }

    fun scheduleAll(context: Context) {
        val prefs = CommutePrefs(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // 1) Schedule all 6 slots (3 morning + 3 evening)
        ScheduleSlot.entries.forEach { slot ->
            val pi = buildSlotPendingIntent(context, slot)
            am.cancel(pi)

            val dir = slot.direction
            if (!prefs.isAutoScheduleEnabled(dir) || !prefs.isSlotEnabled(slot)) {
                return@forEach
            }

            val triggerAt = computeNextSlotTriggerMillis(prefs, slot)
            setExactOrFallback(context, am, triggerAt, pi)
        }

        // 2) Schedule periodic 10/20/30-min silent widget auto-refresh for both MORNING and EVENING
        CommuteDirection.entries.forEach { dir ->
            val periodicPi = buildPeriodicPendingIntent(context, dir)
            am.cancel(periodicPi)
            if (prefs.isPeriodicRefreshEnabled(dir)) {
                val nextPeriodic = computeNextPeriodicTriggerMillis(prefs, dir)
                if (nextPeriodic != null) {
                    setExactOrFallback(context, am, nextPeriodic, periodicPi)
                }
            }
        }
    }

    private fun setExactOrFallback(
        context: Context,
        am: AlarmManager,
        triggerAt: Long,
        pi: PendingIntent
    ) {
        try {
            if (canScheduleExactAlarms(context)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun computeNextSlotTriggerMillis(
        prefs: CommutePrefs,
        slot: ScheduleSlot,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val hour = prefs.getSlotHour(slot)
        val minute = prefs.getSlotMinute(slot)
        val includeWeekends = prefs.includeWeekends(slot.direction)

        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (cal.timeInMillis <= nowMillis + 5_000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        if (!includeWeekends) {
            while (isWeekend(cal)) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }

    fun computeNextPeriodicTriggerMillis(
        prefs: CommutePrefs,
        direction: CommuteDirection,
        nowMillis: Long = System.currentTimeMillis()
    ): Long? {
        val intervalMin = prefs.getPeriodicIntervalMinutes(direction)
        val intervalMs = intervalMin * 60_000L
        val anchorMs = prefs.getPeriodicAnchorMillis(direction)

        val cal = Calendar.getInstance()
        val hasRecentAnchor = anchorMs > 0L &&
            anchorMs <= nowMillis + 5_000L &&
            (nowMillis - anchorMs) < 12 * 60 * 60_000L &&
            !isCurrentlyPaused(prefs, direction, anchorMs)

        if (hasRecentAnchor) {
            // Step forward from the user's clicked anchor time in exact interval steps (e.g., 19:21 -> 19:41 -> 20:01)
            val elapsed = (nowMillis + 15_000L) - anchorMs
            val steps = (elapsed / intervalMs) + 1L
            cal.timeInMillis = anchorMs + steps * intervalMs
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
        } else {
            // Clean wall-clock alignment to intervalMin boundary
            cal.timeInMillis = nowMillis + 15_000L
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val minute = cal.get(Calendar.MINUTE)
            val remainder = minute % intervalMin
            val addMinutes = if (remainder == 0) intervalMin else (intervalMin - remainder)
            cal.add(Calendar.MINUTE, addMinutes)
        }

        val pauseEnabled = prefs.isPauseWindowEnabled(direction)
        val pStartH = prefs.getPauseStartHour(direction)
        val pStartM = prefs.getPauseStartMinute(direction)
        val pEndH = prefs.getPauseEndHour(direction)
        val pEndM = prefs.getPauseEndMinute(direction)
        val startMin = pStartH * 60 + pStartM
        val endMin = pEndH * 60 + pEndM
        val includeWeekends = prefs.includeWeekends(direction)

        repeat(32) {
            if (!includeWeekends && isWeekend(cal)) {
                while (isWeekend(cal)) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                if (pauseEnabled && startMin > endMin) {
                    cal.set(Calendar.HOUR_OF_DAY, pEndH)
                    cal.set(Calendar.MINUTE, pEndM)
                } else {
                    cal.set(Calendar.HOUR_OF_DAY, 0)
                    cal.set(Calendar.MINUTE, 0)
                }
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                return@repeat
            }

            val h = cal.get(Calendar.HOUR_OF_DAY)
            val m = cal.get(Calendar.MINUTE)
            if (pauseEnabled && isInPauseWindow(h, m, pStartH, pStartM, pEndH, pEndM)) {
                val curMin = h * 60 + m
                if (startMin > endMin && curMin >= startMin) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.set(Calendar.HOUR_OF_DAY, pEndH)
                cal.set(Calendar.MINUTE, pEndM)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                return@repeat
            }

            // Avoid double API call at exact same minute as an enabled dedicated notification slot
            val collides = prefs.isAutoScheduleEnabled(direction) &&
                ScheduleSlot.slotsFor(direction).any { slot ->
                    prefs.isSlotEnabled(slot) &&
                        prefs.getSlotHour(slot) == h &&
                        prefs.getSlotMinute(slot) == m
                }
            if (collides) {
                cal.add(Calendar.MINUTE, intervalMin)
                return@repeat
            }

            return cal.timeInMillis
        }

        return cal.timeInMillis
    }

    /**
     * Builds the clickable 10 / 20 / 30-min interval timestamp timeline anchored at the selected moment.
     */
    fun computeIntervalTimeline(
        prefs: CommutePrefs,
        direction: CommuteDirection,
        nowMillis: Long = System.currentTimeMillis(),
        count: Int = 6
    ): List<IntervalTimelinePoint> {
        val intervalMin = prefs.getPeriodicIntervalMinutes(direction)
        val intervalMs = intervalMin * 60_000L
        val snapshots = prefs.getSnapshots(direction)
        val timeFmt = SimpleDateFormat("HH:mm", Locale.KOREA)

        val anchorMs = prefs.getPeriodicAnchorMillis(direction)
        val pausedNow = isCurrentlyPaused(prefs, direction, nowMillis)
        val nextScheduledMs = computeNextPeriodicTriggerMillis(prefs, direction, nowMillis)

        // Choose timeline start point:
        // - If user clicked an interval recently (within 6h) and not currently paused -> start at anchor!
        // - If currently paused -> start at the next scheduled active resume time (e.g., 05:00 or 16:00)
        // - Otherwise -> start from current minute
        val baseMillis = when {
            !pausedNow && anchorMs > 0L && (nowMillis - anchorMs) in 0L..(6 * 60 * 60_000L) -> anchorMs
            pausedNow && nextScheduledMs != null -> nextScheduledMs
            else -> Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        val pauseEnabled = prefs.isPauseWindowEnabled(direction)
        val pStartH = prefs.getPauseStartHour(direction)
        val pStartM = prefs.getPauseStartMinute(direction)
        val pEndH = prefs.getPauseEndHour(direction)
        val pEndM = prefs.getPauseEndMinute(direction)

        val result = mutableListOf<IntervalTimelinePoint>()
        var cursor = baseMillis
        var safety = 0
        while (result.size < count && safety < 24) {
            safety++
            val cal = Calendar.getInstance().apply { timeInMillis = cursor }
            val h = cal.get(Calendar.HOUR_OF_DAY)
            val m = cal.get(Calendar.MINUTE)

            // Stop advancing past pause start if we already started in an active window
            if (result.isNotEmpty() && pauseEnabled && isInPauseWindow(h, m, pStartH, pStartM, pEndH, pEndM)) {
                break
            }

            // Match recorded snapshot within +/- 3 minutes of this interval point
            val matched = snapshots.minByOrNull { abs(it.timestampMillis - cursor) }
                ?.takeIf { abs(it.timestampMillis - cursor) <= 3 * 60_000L }

            val isNext = nextScheduledMs != null && abs(nextScheduledMs - cursor) <= 60_000L
            val isNowAnchor = result.isEmpty() && !pausedNow && abs(nowMillis - cursor) <= intervalMs

            result.add(
                IntervalTimelinePoint(
                    timestampMillis = cursor,
                    timeLabel = timeFmt.format(Date(cursor)),
                    durationLabel = matched?.formattedShortDuration(),
                    isNowAnchor = isNowAnchor,
                    isNextScheduled = isNext
                )
            )
            cursor += intervalMs
        }
        return result
    }

    fun getNextScheduledSummary(context: Context, direction: CommuteDirection): String {
        val prefs = CommutePrefs(context)
        if (!prefs.isAutoScheduleEnabled(direction)) {
            return "${direction.label} 자동 알림 꺼짐"
        }

        val enabledSlots = ScheduleSlot.slotsFor(direction).filter { prefs.isSlotEnabled(it) }
        if (enabledSlots.isEmpty()) {
            return "선택된 알림 시간 없음"
        }

        val now = System.currentTimeMillis()
        val nextPair = enabledSlots
            .map { slot -> slot to computeNextSlotTriggerMillis(prefs, slot, now) }
            .minByOrNull { it.second } ?: return "예약 없음"

        val dayLabel = formatRelativeDay(nextPair.second, now)
        val slotLabel = prefs.getSlotTimeLabel(nextPair.first)
        val modeSuffix = if (prefs.includeWeekends(direction)) "매일" else "평일만"
        return "다음 ${direction.label} 알림: $dayLabel $slotLabel ($modeSuffix)"
    }

    fun getPeriodicRefreshSummary(context: Context, direction: CommuteDirection): String {
        val prefs = CommutePrefs(context)
        val interval = prefs.getPeriodicIntervalMinutes(direction)
        if (!prefs.isPeriodicRefreshEnabled(direction)) {
            return "${interval}분 자동갱신 꺼짐 (위젯 터치 시에만 갱신)"
        }
        val now = System.currentTimeMillis()
        val nextMillis = computeNextPeriodicTriggerMillis(prefs, direction, now) ?: return "예약 없음"
        val dayLabel = formatRelativeDay(nextMillis, now)
        val timeText = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(nextMillis))
        val pausedPrefix = if (isCurrentlyPaused(prefs, direction, now)) "자동 종료 중 · " else ""
        return "${pausedPrefix}다음 ${interval}분 갱신: $dayLabel $timeText"
    }

    fun formatKoreanTime(hour: Int, minute: Int): String {
        val period = if (hour < 12) "오전" else "오후"
        val displayHour = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        return String.format(Locale.KOREA, "%s %d:%02d", period, displayHour, minute)
    }

    private fun formatRelativeDay(targetMillis: Long, nowMillis: Long): String {
        val targetCal = Calendar.getInstance().apply { timeInMillis = targetMillis }
        val todayCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val tomorrowCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
        }
        return when {
            isSameDay(targetCal, todayCal) -> "오늘"
            isSameDay(targetCal, tomorrowCal) -> {
                val dow = SimpleDateFormat("E", Locale.KOREA).format(Date(targetMillis))
                "내일($dow)"
            }
            else -> SimpleDateFormat("M/d(E)", Locale.KOREA).format(Date(targetMillis))
        }
    }

    private fun isSameDay(a: Calendar, b: Calendar): Boolean {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    private fun buildSlotPendingIntent(context: Context, slot: ScheduleSlot): PendingIntent {
        val intent = Intent(context, CommuteAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_CHECK
            putExtra(EXTRA_SLOT_ID, slot.id)
        }
        return PendingIntent.getBroadcast(
            context,
            slot.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildPeriodicPendingIntent(context: Context, direction: CommuteDirection): PendingIntent {
        val intent = Intent(context, CommuteAlarmReceiver::class.java).apply {
            action = ACTION_PERIODIC_REFRESH
            putExtra(EXTRA_DIRECTION, direction.id)
        }
        return PendingIntent.getBroadcast(
            context,
            direction.periodicRequestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
