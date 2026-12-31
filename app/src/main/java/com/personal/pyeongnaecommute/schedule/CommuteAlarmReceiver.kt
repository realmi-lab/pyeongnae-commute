package com.personal.pyeongnaecommute.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.personal.pyeongnaecommute.data.CommuteDirection
import com.personal.pyeongnaecommute.data.CommutePrefs
import com.personal.pyeongnaecommute.data.CommuteRepository
import com.personal.pyeongnaecommute.data.ScheduleSlot
import com.personal.pyeongnaecommute.notification.CommuteNotifier
import com.personal.pyeongnaecommute.widget.CommuteWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class CommuteAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val action = intent.action ?: return

        // Always reschedule next alarms first so schedule never stops
        CommuteScheduler.scheduleAll(appContext)

        val prefs = CommutePrefs(appContext)

        when (action) {
            CommuteScheduler.ACTION_SCHEDULED_CHECK -> {
                val slot = ScheduleSlot.fromId(intent.getStringExtra(CommuteScheduler.EXTRA_SLOT_ID))
                    ?: return
                val dir = slot.direction
                if (!prefs.isAutoScheduleEnabled(dir) || !prefs.isSlotEnabled(slot)) return
                if (!prefs.includeWeekends(dir) && CommuteScheduler.isWeekend()) return

                executeFetch(
                    appContext = appContext,
                    direction = dir,
                    source = "SCHEDULE",
                    slot = slot,
                    sendNotification = true
                )
            }

            CommuteScheduler.ACTION_PERIODIC_REFRESH -> {
                val dir = CommuteDirection.fromId(intent.getStringExtra(CommuteScheduler.EXTRA_DIRECTION))
                if (!prefs.isPeriodicRefreshEnabled(dir)) return
                if (!prefs.includeWeekends(dir) && CommuteScheduler.isWeekend()) return
                if (CommuteScheduler.isCurrentlyPaused(prefs, dir)) return

                // Silent background widget update for that direction (no push spam)
                executeFetch(
                    appContext = appContext,
                    direction = dir,
                    source = "AUTO_INTERVAL",
                    slot = null,
                    sendNotification = false
                )
            }
        }
    }

    private fun executeFetch(
        appContext: Context,
        direction: CommuteDirection,
        source: String,
        slot: ScheduleSlot?,
        sendNotification: Boolean
    ) {
        val pendingResult = goAsync()
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CommuteTimeApp:AlarmFetch")?.apply {
                setReferenceCounted(false)
                acquire(20_000L)
            }
        }.getOrNull()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (sendNotification) {
                    CommuteWidgetProvider.updateDirectionWidgets(appContext, direction, isLoading = true)
                }
                val result = withTimeoutOrNull(15_000L) {
                    CommuteRepository.fetchAndSave(
                        context = appContext,
                        direction = direction,
                        source = source,
                        slot = slot
                    )
                }
                CommuteWidgetProvider.updateDirectionWidgets(appContext, direction, isLoading = false)
                if (sendNotification && slot != null && result != null) {
                    CommuteNotifier.showCommuteResult(appContext, slot, result)
                }
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }
}
