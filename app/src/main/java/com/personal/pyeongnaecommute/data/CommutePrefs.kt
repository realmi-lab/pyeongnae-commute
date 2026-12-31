package com.personal.pyeongnaecommute.data

import android.content.Context
import com.personal.pyeongnaecommute.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class CommutePrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // API Keys (override in app settings or use embedded BuildConfig defaults)
    var overrideClientId: String
        get() = prefs.getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_CLIENT_ID, value.trim()).commit()
        }

    var overrideClientSecret: String
        get() = prefs.getString(KEY_CLIENT_SECRET, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_CLIENT_SECRET, value.trim()).commit()
        }

    fun getEffectiveClientId(): String =
        overrideClientId.ifBlank { BuildConfig.DEFAULT_NCP_CLIENT_ID.trim() }

    fun getEffectiveClientSecret(): String =
        overrideClientSecret.ifBlank { BuildConfig.DEFAULT_NCP_CLIENT_SECRET.trim() }

    fun hasApiKey(): Boolean =
        getEffectiveClientId().isNotBlank() && getEffectiveClientSecret().isNotBlank()

    fun isUsingEmbeddedKey(): Boolean =
        overrideClientId.isBlank() &&
            overrideClientSecret.isBlank() &&
            BuildConfig.DEFAULT_NCP_CLIENT_ID.isNotBlank() &&
            BuildConfig.DEFAULT_NCP_CLIENT_SECRET.isNotBlank()

    fun hasEmbeddedKey(): Boolean =
        BuildConfig.DEFAULT_NCP_CLIENT_ID.isNotBlank() &&
            BuildConfig.DEFAULT_NCP_CLIENT_SECRET.isNotBlank()

    fun clearKeyOverrides() {
        prefs.edit()
            .remove(KEY_CLIENT_ID)
            .remove(KEY_CLIENT_SECRET)
            .commit()
    }

    // Route & Widget direction mode
    var routeOption: RouteOption
        get() = RouteOption.fromApiValue(prefs.getString(KEY_ROUTE_OPTION, RouteOption.TRAOPTIMAL.apiValue))
        set(value) {
            prefs.edit().putString(KEY_ROUTE_OPTION, value.apiValue).apply()
        }

    var widgetDirectionMode: WidgetDirectionMode
        get() = WidgetDirectionMode.fromId(prefs.getString(KEY_WIDGET_DIR_MODE, WidgetDirectionMode.AUTO.id))
        set(value) {
            prefs.edit().putString(KEY_WIDGET_DIR_MODE, value.id).apply()
        }

    fun getActiveWidgetDirection(nowMillis: Long = System.currentTimeMillis()): CommuteDirection {
        return when (widgetDirectionMode) {
            WidgetDirectionMode.MORNING_ONLY -> CommuteDirection.MORNING
            WidgetDirectionMode.EVENING_ONLY -> CommuteDirection.EVENING
            WidgetDirectionMode.AUTO -> {
                val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                if (cal.get(Calendar.HOUR_OF_DAY) < 12) {
                    CommuteDirection.MORNING
                } else {
                    CommuteDirection.EVENING
                }
            }
        }
    }

    // Per-direction schedule preferences (출근 / 퇴근 independent)
    fun isAutoScheduleEnabled(direction: CommuteDirection): Boolean {
        val key = KEY_AUTO_ENABLED_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getBoolean(key, true)
        return if (direction == CommuteDirection.MORNING) {
            prefs.getBoolean(KEY_LEGACY_AUTO_ENABLED, true)
        } else {
            true
        }
    }

    fun setAutoScheduleEnabled(direction: CommuteDirection, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ENABLED_PREFIX + direction.id, enabled).apply()
    }

    fun includeWeekends(direction: CommuteDirection): Boolean {
        val key = KEY_INCLUDE_WEEKENDS_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getBoolean(key, true)
        return prefs.getBoolean(KEY_LEGACY_INCLUDE_WEEKENDS, true)
    }

    fun setIncludeWeekends(direction: CommuteDirection, include: Boolean) {
        prefs.edit().putBoolean(KEY_INCLUDE_WEEKENDS_PREFIX + direction.id, include).apply()
    }

    fun isSlotEnabled(slot: ScheduleSlot): Boolean {
        val key = KEY_SLOT_PREFIX + slot.id
        if (prefs.contains(key)) return prefs.getBoolean(key, true)
        // Migrate legacy v1.0 keys
        val legacyKey = when (slot) {
            ScheduleSlot.MORNING_1 -> "slot_enabled_07:00"
            ScheduleSlot.MORNING_2 -> "slot_enabled_07:30"
            ScheduleSlot.MORNING_3 -> "slot_enabled_07:40"
            else -> null
        }
        return if (legacyKey != null && prefs.contains(legacyKey)) {
            prefs.getBoolean(legacyKey, true)
        } else {
            true
        }
    }

    fun setSlotEnabled(slot: ScheduleSlot, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SLOT_PREFIX + slot.id, enabled).apply()
    }

    fun getSlotHour(slot: ScheduleSlot): Int =
        prefs.getInt(KEY_SLOT_HOUR_PREFIX + slot.id, slot.defaultHour)

    fun getSlotMinute(slot: ScheduleSlot): Int =
        prefs.getInt(KEY_SLOT_MIN_PREFIX + slot.id, slot.defaultMinute)

    fun setSlotTime(slot: ScheduleSlot, hour: Int, minute: Int) {
        prefs.edit()
            .putInt(KEY_SLOT_HOUR_PREFIX + slot.id, hour.coerceIn(0, 23))
            .putInt(KEY_SLOT_MIN_PREFIX + slot.id, minute.coerceIn(0, 59))
            .apply()
    }

    fun getSlotTimeLabel(slot: ScheduleSlot): String =
        String.format(Locale.US, "%02d:%02d", getSlotHour(slot), getSlotMinute(slot))

    fun getSlotShortLabel(slot: ScheduleSlot): String =
        String.format(Locale.US, "%d:%02d", getSlotHour(slot), getSlotMinute(slot))

    // Per-direction 10 / 20 / 30 min interval auto-refresh & pause window
    fun isPeriodicRefreshEnabled(direction: CommuteDirection): Boolean {
        val key = KEY_PERIODIC_ENABLED_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getBoolean(key, true)
        return if (direction == CommuteDirection.MORNING) {
            prefs.getBoolean(KEY_LEGACY_PERIODIC_ENABLED, true)
        } else {
            true
        }
    }

    fun setPeriodicRefreshEnabled(direction: CommuteDirection, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PERIODIC_ENABLED_PREFIX + direction.id, enabled).apply()
    }

    fun getPeriodicIntervalMinutes(direction: CommuteDirection): Int {
        val value = prefs.getInt(KEY_PERIODIC_INTERVAL_PREFIX + direction.id, 10)
        return if (value in listOf(10, 20, 30)) value else 10
    }

    fun setPeriodicIntervalMinutes(direction: CommuteDirection, minutes: Int) {
        val safe = if (minutes in listOf(10, 20, 30)) minutes else 10
        prefs.edit().putInt(KEY_PERIODIC_INTERVAL_PREFIX + direction.id, safe).apply()
    }

    fun getPeriodicAnchorMillis(direction: CommuteDirection): Long =
        prefs.getLong(KEY_PERIODIC_ANCHOR_PREFIX + direction.id, 0L)

    fun setPeriodicAnchorMillis(direction: CommuteDirection, millis: Long) {
        prefs.edit().putLong(KEY_PERIODIC_ANCHOR_PREFIX + direction.id, millis).apply()
    }

    fun isPauseWindowEnabled(direction: CommuteDirection): Boolean {
        val key = KEY_PAUSE_ENABLED_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getBoolean(key, true)
        return if (direction == CommuteDirection.MORNING) {
            prefs.getBoolean(KEY_LEGACY_PAUSE_ENABLED, true)
        } else {
            true
        }
    }

    fun setPauseWindowEnabled(direction: CommuteDirection, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PAUSE_ENABLED_PREFIX + direction.id, enabled).apply()
    }

    fun getPauseStartHour(direction: CommuteDirection): Int {
        val key = KEY_PAUSE_START_H_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getInt(key, direction.defaultPauseStartHour)
        return if (direction == CommuteDirection.MORNING && prefs.contains(KEY_LEGACY_PAUSE_START_H)) {
            prefs.getInt(KEY_LEGACY_PAUSE_START_H, direction.defaultPauseStartHour)
        } else {
            direction.defaultPauseStartHour
        }
    }

    fun getPauseStartMinute(direction: CommuteDirection): Int {
        val key = KEY_PAUSE_START_M_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getInt(key, direction.defaultPauseStartMinute)
        return if (direction == CommuteDirection.MORNING && prefs.contains(KEY_LEGACY_PAUSE_START_M)) {
            prefs.getInt(KEY_LEGACY_PAUSE_START_M, direction.defaultPauseStartMinute)
        } else {
            direction.defaultPauseStartMinute
        }
    }

    fun setPauseStart(direction: CommuteDirection, hour: Int, minute: Int) {
        prefs.edit()
            .putInt(KEY_PAUSE_START_H_PREFIX + direction.id, hour.coerceIn(0, 23))
            .putInt(KEY_PAUSE_START_M_PREFIX + direction.id, minute.coerceIn(0, 59))
            .apply()
    }

    fun getPauseEndHour(direction: CommuteDirection): Int {
        val key = KEY_PAUSE_END_H_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getInt(key, direction.defaultPauseEndHour)
        return if (direction == CommuteDirection.MORNING && prefs.contains(KEY_LEGACY_PAUSE_END_H)) {
            prefs.getInt(KEY_LEGACY_PAUSE_END_H, direction.defaultPauseEndHour)
        } else {
            direction.defaultPauseEndHour
        }
    }

    fun getPauseEndMinute(direction: CommuteDirection): Int {
        val key = KEY_PAUSE_END_M_PREFIX + direction.id
        if (prefs.contains(key)) return prefs.getInt(key, direction.defaultPauseEndMinute)
        return if (direction == CommuteDirection.MORNING && prefs.contains(KEY_LEGACY_PAUSE_END_M)) {
            prefs.getInt(KEY_LEGACY_PAUSE_END_M, direction.defaultPauseEndMinute)
        } else {
            direction.defaultPauseEndMinute
        }
    }

    fun setPauseEnd(direction: CommuteDirection, hour: Int, minute: Int) {
        prefs.edit()
            .putInt(KEY_PAUSE_END_H_PREFIX + direction.id, hour.coerceIn(0, 23))
            .putInt(KEY_PAUSE_END_M_PREFIX + direction.id, minute.coerceIn(0, 59))
            .apply()
    }

    // Per-direction latest result, error, and interval snapshots
    fun getLatestRecord(direction: CommuteDirection): TravelRecord? {
        val raw = prefs.getString(KEY_LATEST_PREFIX + direction.id, null)
            ?: if (direction == CommuteDirection.MORNING) prefs.getString(KEY_LEGACY_LATEST_RECORD, null) else null
        return raw?.let { runCatching { TravelRecord.fromJson(JSONObject(it)) }.getOrNull() }
    }

    fun getLastError(direction: CommuteDirection): String? =
        prefs.getString(KEY_ERROR_PREFIX + direction.id, null)

    fun saveRecord(record: TravelRecord) {
        val dir = record.commuteDirection()
        val editor = prefs.edit()
            .putString(KEY_LATEST_PREFIX + dir.id, record.toJson().toString())
            .remove(KEY_ERROR_PREFIX + dir.id)
            .remove(KEY_ERROR_TIME_PREFIX + dir.id)

        // Always keep recent snapshots for interval timeline display (last 80 per direction)
        val snapshots = getSnapshots(dir).toMutableList()
        snapshots.add(0, record)
        val snapArr = JSONArray()
        snapshots.take(MAX_SNAPSHOT_ITEMS).forEach { snapArr.put(it.toJson()) }
        editor.putString(KEY_SNAPSHOTS_PREFIX + dir.id, snapArr.toString())

        // Keep daily history clean (exclude silent periodic auto-refresh from daily history bloat)
        if (record.source != "AUTO_INTERVAL") {
            val currentHistory = getHistory().toMutableList()
            if (record.slotId != null) {
                currentHistory.removeAll {
                    it.dateKey == record.dateKey &&
                        it.slotId == record.slotId &&
                        it.direction == record.direction
                }
            }
            currentHistory.add(0, record)
            val trimmed = currentHistory.take(MAX_HISTORY_ITEMS)
            val array = JSONArray()
            trimmed.forEach { array.put(it.toJson()) }
            editor.putString(KEY_HISTORY_JSON, array.toString())
        }

        editor.commit()
    }

    fun saveError(direction: CommuteDirection, message: String) {
        prefs.edit()
            .putString(KEY_ERROR_PREFIX + direction.id, message)
            .putLong(KEY_ERROR_TIME_PREFIX + direction.id, System.currentTimeMillis())
            .commit()
    }

    fun getSnapshots(direction: CommuteDirection): List<TravelRecord> {
        val raw = prefs.getString(KEY_SNAPSHOTS_PREFIX + direction.id, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    add(TravelRecord.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrElse { emptyList() }
    }

    fun getHistory(): List<TravelRecord> {
        val raw = prefs.getString(KEY_HISTORY_JSON, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    add(TravelRecord.fromJson(array.getJSONObject(i)))
                }
            }
        }.getOrElse { emptyList() }
    }

    fun clearHistory() {
        val editor = prefs.edit().remove(KEY_HISTORY_JSON)
        CommuteDirection.entries.forEach { dir ->
            editor.remove(KEY_SNAPSHOTS_PREFIX + dir.id)
        }
        editor.commit()
    }

    fun getTodaySlotRecord(slot: ScheduleSlot): TravelRecord? {
        val todayKey = todayDateKey()
        return getHistory().firstOrNull {
            it.dateKey == todayKey &&
                it.slotId == slot.id &&
                it.direction == slot.direction.id
        }
    }

    fun getDailyHistory(direction: CommuteDirection, limitDays: Int = 30): List<DailyHistoryRow> {
        val slots = ScheduleSlot.slotsFor(direction)
        val filtered = getHistory().filter { it.direction == direction.id }
        val grouped = filtered.groupBy { it.dateKey }
        val inputFmt = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA)
        val displayFmt = SimpleDateFormat("M월 d일 (E)", Locale.KOREA)

        return grouped.entries
            .sortedByDescending { it.key }
            .take(limitDays)
            .map { (dateKey, items) ->
                val displayDate = runCatching {
                    val date = inputFmt.parse(dateKey)
                    if (date != null) displayFmt.format(date) else dateKey
                }.getOrDefault(dateKey)

                DailyHistoryRow(
                    dateKey = dateKey,
                    displayDate = displayDate,
                    slot1 = slots.getOrNull(0)?.let { s -> items.firstOrNull { it.slotId == s.id } },
                    slot2 = slots.getOrNull(1)?.let { s -> items.firstOrNull { it.slotId == s.id } },
                    slot3 = slots.getOrNull(2)?.let { s -> items.firstOrNull { it.slotId == s.id } },
                    latestManual = items.firstOrNull { it.slotId == null }
                )
            }
    }

    companion object {
        private const val PREFS_NAME = "commute_prefs"
        private const val MAX_HISTORY_ITEMS = 400
        private const val MAX_SNAPSHOT_ITEMS = 80

        private const val KEY_CLIENT_ID = "ncp_client_id"
        private const val KEY_CLIENT_SECRET = "ncp_client_secret"
        private const val KEY_ROUTE_OPTION = "route_option"
        private const val KEY_WIDGET_DIR_MODE = "widget_direction_mode"

        private const val KEY_AUTO_ENABLED_PREFIX = "auto_schedule_enabled_"
        private const val KEY_INCLUDE_WEEKENDS_PREFIX = "include_weekends_"
        private const val KEY_SLOT_PREFIX = "slot_enabled_"
        private const val KEY_SLOT_HOUR_PREFIX = "slot_hour_"
        private const val KEY_SLOT_MIN_PREFIX = "slot_min_"

        private const val KEY_PERIODIC_ENABLED_PREFIX = "periodic_enabled_"
        private const val KEY_PERIODIC_INTERVAL_PREFIX = "periodic_interval_"
        private const val KEY_PERIODIC_ANCHOR_PREFIX = "periodic_anchor_"
        private const val KEY_PAUSE_ENABLED_PREFIX = "pause_enabled_"
        private const val KEY_PAUSE_START_H_PREFIX = "pause_start_h_"
        private const val KEY_PAUSE_START_M_PREFIX = "pause_start_m_"
        private const val KEY_PAUSE_END_H_PREFIX = "pause_end_h_"
        private const val KEY_PAUSE_END_M_PREFIX = "pause_end_m_"

        private const val KEY_LATEST_PREFIX = "latest_record_"
        private const val KEY_ERROR_PREFIX = "last_error_"
        private const val KEY_ERROR_TIME_PREFIX = "last_error_time_"
        private const val KEY_SNAPSHOTS_PREFIX = "snapshots_"
        private const val KEY_HISTORY_JSON = "history_json"

        // Legacy v1.0 keys for seamless upgrade
        private const val KEY_LEGACY_AUTO_ENABLED = "auto_schedule_enabled"
        private const val KEY_LEGACY_INCLUDE_WEEKENDS = "include_weekends"
        private const val KEY_LEGACY_PERIODIC_ENABLED = "periodic_refresh_enabled"
        private const val KEY_LEGACY_PAUSE_ENABLED = "pause_window_enabled"
        private const val KEY_LEGACY_PAUSE_START_H = "pause_start_hour"
        private const val KEY_LEGACY_PAUSE_START_M = "pause_start_minute"
        private const val KEY_LEGACY_PAUSE_END_H = "pause_end_hour"
        private const val KEY_LEGACY_PAUSE_END_M = "pause_end_minute"
        private const val KEY_LEGACY_LATEST_RECORD = "latest_record"

        fun todayDateKey(nowMillis: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(Date(nowMillis))

        fun timeLabel(nowMillis: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(nowMillis))
    }
}
