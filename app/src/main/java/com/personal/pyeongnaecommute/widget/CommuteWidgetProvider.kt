package com.personal.pyeongnaecommute.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.widget.RemoteViews
import com.personal.pyeongnaecommute.R
import com.personal.pyeongnaecommute.data.CommuteDirection
import com.personal.pyeongnaecommute.data.CommutePrefs
import com.personal.pyeongnaecommute.data.CommuteRepository
import com.personal.pyeongnaecommute.data.ScheduleSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 4x2 Morning Card Purple Widget + Shared Updater & Refresh Handler for all 8 widgets
 * (4 Morning 출근 widgets + 4 Evening 퇴근 widgets).
 */
open class CommuteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAllWidgets(context.applicationContext, isLoading = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val appContext = context.applicationContext

        if (intent.action == ACTION_WIDGET_REFRESH) {
            val dir = CommuteDirection.fromId(intent.getStringExtra(EXTRA_WIDGET_DIRECTION))
            val guard = if (dir == CommuteDirection.MORNING) isRefreshingMorning else isRefreshingEvening
            if (!guard.compareAndSet(false, true)) return

            updateDirectionWidgets(appContext, dir, isLoading = true)

            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(15_000L) {
                        CommuteRepository.fetchAndSave(
                            context = appContext,
                            direction = dir,
                            source = "WIDGET",
                            slot = null
                        )
                    }
                } finally {
                    guard.set(false)
                    updateDirectionWidgets(appContext, dir, isLoading = false)
                    pendingResult.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.personal.pyeongnaecommute.ACTION_WIDGET_REFRESH"
        const val EXTRA_WIDGET_DIRECTION = "extra_widget_direction"

        private val isRefreshingMorning = AtomicBoolean(false)
        private val isRefreshingEvening = AtomicBoolean(false)

        fun updateAllWidgets(context: Context, isLoading: Boolean = false) {
            updateDirectionWidgets(context, CommuteDirection.MORNING, isLoading)
            updateDirectionWidgets(context, CommuteDirection.EVENING, isLoading)
        }

        fun updateDirectionWidgets(
            context: Context,
            direction: CommuteDirection,
            isLoading: Boolean = false
        ) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val prefs = CommutePrefs(appContext)
            val latest = prefs.getLatestRecord(direction)
            val lastError = prefs.getLastError(direction)

            val slots = ScheduleSlot.slotsFor(direction)
            val s1Label = "${prefs.getSlotShortLabel(slots[0])} "
            val s2Label = "${prefs.getSlotShortLabel(slots[1])} "
            val s3Label = "${prefs.getSlotShortLabel(slots[2])} "

            val s1Val = prefs.getTodaySlotRecord(slots[0])?.formattedShortDuration() ?: "--"
            val s2Val = prefs.getTodaySlotRecord(slots[1])?.formattedShortDuration() ?: "--"
            val s3Val = prefs.getTodaySlotRecord(slots[2])?.formattedShortDuration() ?: "--"

            val requestCode = if (direction == CommuteDirection.MORNING) 3001 else 3002
            val refreshPendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCode,
                Intent(appContext, CommuteWidgetProvider::class.java).apply {
                    action = ACTION_WIDGET_REFRESH
                    putExtra(EXTRA_WIDGET_DIRECTION, direction.id)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cardClass = if (direction == CommuteDirection.MORNING) {
                CommuteWidgetProvider::class.java
            } else {
                EveningCardWidgetProvider::class.java
            }
            val barClass = if (direction == CommuteDirection.MORNING) {
                CommuteBarWidgetProvider::class.java
            } else {
                EveningBarWidgetProvider::class.java
            }
            val squareClass = if (direction == CommuteDirection.MORNING) {
                CommuteSquareWidgetProvider::class.java
            } else {
                EveningSquareWidgetProvider::class.java
            }
            val miniClass = if (direction == CommuteDirection.MORNING) {
                CommuteMiniWidgetProvider::class.java
            } else {
                EveningMiniWidgetProvider::class.java
            }

            // 1) Card (4x2)
            updateProvider(appContext, manager, cardClass) {
                RemoteViews(appContext.packageName, R.layout.widget_commute).apply {
                    setOnClickPendingIntent(R.id.widget_refresh_area, refreshPendingIntent)
                    setTextViewText(R.id.widget_route, direction.routeWidgetLong())
                    setTextViewText(R.id.widget_slot_label_1, s1Label)
                    setTextViewText(R.id.widget_slot_label_2, s2Label)
                    setTextViewText(R.id.widget_slot_label_3, s3Label)
                    setTextViewText(R.id.widget_slot_0700, s1Val)
                    setTextViewText(R.id.widget_slot_0730, s2Val)
                    setTextViewText(R.id.widget_slot_0740, s3Val)

                    when {
                        isLoading -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 24f)
                            setTextViewText(R.id.widget_duration, "조회 중...")
                            setTextViewText(R.id.widget_eta, "실시간 확인 중")
                            setTextViewText(R.id.widget_meta, "")
                            setTextViewText(R.id.widget_updated, "갱신 중")
                        }
                        latest != null -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 36f)
                            setTextViewText(R.id.widget_duration, latest.formattedDuration())
                            setTextViewText(R.id.widget_eta, latest.estimatedArrivalLabel())
                            setTextViewText(
                                R.id.widget_meta,
                                "${latest.formattedDistanceKm()} · ${latest.formattedShortToll()}"
                            )
                            setTextViewText(R.id.widget_updated, latest.timeLabel)
                        }
                        !lastError.isNullOrBlank() -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 22f)
                            setTextViewText(R.id.widget_duration, "오류")
                            setTextViewText(R.id.widget_eta, lastError)
                            setTextViewText(R.id.widget_meta, "")
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                        else -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 36f)
                            setTextViewText(R.id.widget_duration, "--분")
                            setTextViewText(R.id.widget_eta, "--:-- 도착")
                            setTextViewText(R.id.widget_meta, "--km")
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                    }
                }
            }

            // 2) Compact Bar (4x1)
            updateProvider(appContext, manager, barClass) {
                RemoteViews(appContext.packageName, R.layout.widget_commute_bar).apply {
                    setOnClickPendingIntent(R.id.widget_refresh_area, refreshPendingIntent)
                    setTextViewText(R.id.widget_route, direction.routeWidgetLong())

                    when {
                        isLoading -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 19f)
                            setTextViewText(R.id.widget_duration, "조회 중...")
                            setTextViewText(R.id.widget_eta, "실시간 확인 중")
                            setTextViewText(R.id.widget_updated, "")
                        }
                        latest != null -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 28f)
                            setTextViewText(R.id.widget_duration, latest.formattedDuration())
                            setTextViewText(
                                R.id.widget_eta,
                                "${latest.estimatedArrivalLabel()} · ${latest.formattedDistanceKm()}"
                            )
                            setTextViewText(R.id.widget_updated, latest.timeLabel)
                        }
                        !lastError.isNullOrBlank() -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 19f)
                            setTextViewText(R.id.widget_duration, "오류")
                            setTextViewText(R.id.widget_eta, lastError)
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                        else -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 28f)
                            setTextViewText(R.id.widget_duration, "--분")
                            setTextViewText(R.id.widget_eta, "--:-- 도착 · --km")
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                    }
                }
            }

            // 3) Big Number Square (2x2)
            updateProvider(appContext, manager, squareClass) {
                RemoteViews(appContext.packageName, R.layout.widget_commute_square).apply {
                    setOnClickPendingIntent(R.id.widget_refresh_area, refreshPendingIntent)
                    setTextViewText(R.id.widget_route, direction.routeWidgetShort())

                    when {
                        isLoading -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 22f)
                            setTextViewText(R.id.widget_duration, "조회 중...")
                            setTextViewText(R.id.widget_eta, "실시간 확인")
                            setTextViewText(R.id.widget_updated, "")
                        }
                        latest != null -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 40f)
                            setTextViewText(R.id.widget_duration, latest.formattedDuration())
                            setTextViewText(R.id.widget_eta, latest.estimatedArrivalLabel())
                            setTextViewText(
                                R.id.widget_updated,
                                "${latest.formattedDistanceKm()} · ${latest.timeLabel}"
                            )
                        }
                        !lastError.isNullOrBlank() -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 22f)
                            setTextViewText(R.id.widget_duration, "오류")
                            setTextViewText(R.id.widget_eta, lastError)
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                        else -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 40f)
                            setTextViewText(R.id.widget_duration, "--분")
                            setTextViewText(R.id.widget_eta, "--:-- 도착")
                            setTextViewText(R.id.widget_updated, "--km · --:--")
                        }
                    }
                }
            }

            // 4) Mini (2x1)
            updateProvider(appContext, manager, miniClass) {
                RemoteViews(appContext.packageName, R.layout.widget_commute_mini).apply {
                    setOnClickPendingIntent(R.id.widget_refresh_area, refreshPendingIntent)
                    setTextViewText(R.id.widget_route, direction.routeWidgetShort())

                    when {
                        isLoading -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 18f)
                            setTextViewText(R.id.widget_duration, "조회 중...")
                            setTextViewText(R.id.widget_eta, "확인 중")
                            setTextViewText(R.id.widget_updated, "")
                        }
                        latest != null -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 28f)
                            setTextViewText(R.id.widget_duration, latest.formattedDuration())
                            setTextViewText(R.id.widget_eta, latest.estimatedArrivalLabel())
                            setTextViewText(R.id.widget_updated, latest.timeLabel)
                        }
                        !lastError.isNullOrBlank() -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 18f)
                            setTextViewText(R.id.widget_duration, "오류")
                            setTextViewText(R.id.widget_eta, lastError)
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                        else -> {
                            setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP, 28f)
                            setTextViewText(R.id.widget_duration, "--분")
                            setTextViewText(R.id.widget_eta, "--:-- 도착")
                            setTextViewText(R.id.widget_updated, "--:--")
                        }
                    }
                }
            }
        }

        private fun updateProvider(
            context: Context,
            manager: AppWidgetManager,
            providerClass: Class<out AppWidgetProvider>,
            buildViews: () -> RemoteViews
        ) {
            val ids = manager.getAppWidgetIds(ComponentName(context, providerClass))
            if (ids.isEmpty()) return
            ids.forEach { widgetId ->
                manager.updateAppWidget(widgetId, buildViews())
            }
        }
    }
}
