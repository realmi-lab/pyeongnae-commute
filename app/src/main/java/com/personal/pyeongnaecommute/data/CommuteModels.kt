package com.personal.pyeongnaecommute.data

import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CommuteDirection(
    val id: String,
    val label: String,
    val startName: String,
    val startShort: String,
    val startLat: Double,
    val startLng: Double,
    val goalName: String,
    val goalShort: String,
    val goalLat: Double,
    val goalLng: Double,
    val periodicRequestCode: Int,
    val defaultPauseStartHour: Int,
    val defaultPauseStartMinute: Int,
    val defaultPauseEndHour: Int,
    val defaultPauseEndMinute: Int
) {
    MORNING(
        id = "MORNING",
        label = "출근",
        startName = "평내1차 대주파크빌",
        startShort = "평내",
        startLat = 37.645920,
        startLng = 127.238259,
        goalName = "강변역 테크노마트",
        goalShort = "강변",
        goalLat = 37.535725,
        goalLng = 127.095692,
        periodicRequestCode = 1010,
        defaultPauseStartHour = 12,
        defaultPauseStartMinute = 0,
        defaultPauseEndHour = 5,
        defaultPauseEndMinute = 0
    ),
    EVENING(
        id = "EVENING",
        label = "퇴근",
        startName = "강변역 테크노마트",
        startShort = "강변",
        startLat = 37.535725,
        startLng = 127.095692,
        goalName = "평내1차 대주파크빌",
        goalShort = "평내",
        goalLat = 37.645920,
        goalLng = 127.238259,
        periodicRequestCode = 1020,
        defaultPauseStartHour = 22,
        defaultPauseStartMinute = 0,
        defaultPauseEndHour = 16,
        defaultPauseEndMinute = 0
    );

    fun routeFullLabel(): String = "$startName  →  $goalName"

    fun routeWidgetLong(): String = when (this) {
        MORNING -> "평내1차 → 강변 테크노마트"
        EVENING -> "강변 테크노마트 → 평내1차"
    }

    fun routeWidgetShort(): String = "$startShort → $goalShort"

    companion object {
        fun fromId(id: String?): CommuteDirection =
            entries.firstOrNull { it.id == id } ?: MORNING
    }
}

enum class WidgetDirectionMode(val id: String, val label: String) {
    AUTO("AUTO", "자동 (오전 출근 · 오후 퇴근)"),
    MORNING_ONLY("MORNING", "출근 고정"),
    EVENING_ONLY("EVENING", "퇴근 고정");

    companion object {
        fun fromId(id: String?): WidgetDirectionMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ScheduleSlot(
    val id: String,
    val direction: CommuteDirection,
    val defaultHour: Int,
    val defaultMinute: Int,
    val requestCode: Int
) {
    MORNING_1("M1", CommuteDirection.MORNING, 7, 0, 700),
    MORNING_2("M2", CommuteDirection.MORNING, 7, 30, 730),
    MORNING_3("M3", CommuteDirection.MORNING, 7, 40, 740),
    EVENING_1("E1", CommuteDirection.EVENING, 18, 0, 1800),
    EVENING_2("E2", CommuteDirection.EVENING, 18, 30, 1830),
    EVENING_3("E3", CommuteDirection.EVENING, 19, 0, 1900);

    val defaultLabel: String
        get() = String.format(Locale.US, "%02d:%02d", defaultHour, defaultMinute)

    companion object {
        fun slotsFor(direction: CommuteDirection): List<ScheduleSlot> =
            entries.filter { it.direction == direction }

        fun fromId(id: String?): ScheduleSlot? = when (id) {
            "07:00", "M1" -> MORNING_1
            "07:30", "M2" -> MORNING_2
            "07:40", "M3" -> MORNING_3
            "18:00", "E1" -> EVENING_1
            "18:30", "E2" -> EVENING_2
            "19:00", "E3" -> EVENING_3
            else -> entries.firstOrNull { it.id == id }
        }
    }
}

enum class RouteOption(val apiValue: String, val label: String) {
    TRAOPTIMAL("traoptimal", "실시간 최적"),
    TRAFAST("trafast", "빠른길"),
    TRACOMFORT("tracomfort", "편한길"),
    TRAAVOIDTOLL("traavoidtoll", "무료 우선");

    companion object {
        fun fromApiValue(value: String?): RouteOption =
            entries.firstOrNull { it.apiValue == value } ?: TRAOPTIMAL
    }
}

data class TravelRecord(
    val timestampMillis: Long,
    val dateKey: String,
    val timeLabel: String,
    val slotId: String?,
    val durationMillis: Long,
    val durationMinutes: Int,
    val distanceMeters: Int,
    val tollFare: Int,
    val taxiFare: Int,
    val fuelPrice: Int,
    val routeOption: String,
    val source: String,
    val direction: String = CommuteDirection.MORNING.id
) {
    fun commuteDirection(): CommuteDirection = CommuteDirection.fromId(direction)

    fun formattedDuration(): String {
        return if (durationMinutes >= 60) {
            val h = durationMinutes / 60
            val m = durationMinutes % 60
            if (m == 0) "${h}시간" else "${h}시간 ${m}분"
        } else {
            "${durationMinutes}분"
        }
    }

    fun formattedShortDuration(): String = "${durationMinutes}분"

    fun formattedDistanceKm(): String {
        val km = distanceMeters / 1000.0
        return String.format(Locale.KOREA, "%.1fkm", km)
    }

    fun formattedToll(): String {
        return if (tollFare <= 0) {
            "통행료 무료"
        } else {
            val nf = NumberFormat.getNumberInstance(Locale.KOREA)
            "통행료 ${nf.format(tollFare)}원"
        }
    }

    fun formattedShortToll(): String {
        return if (tollFare <= 0) {
            "무료"
        } else {
            val nf = NumberFormat.getNumberInstance(Locale.KOREA)
            "${nf.format(tollFare)}원"
        }
    }

    fun estimatedArrivalLabel(): String {
        val etaMillis = timestampMillis + durationMillis
        val fmt = SimpleDateFormat("HH:mm", Locale.KOREA)
        return "${fmt.format(Date(etaMillis))} 도착"
    }

    fun routeOptionLabel(): String = RouteOption.fromApiValue(routeOption).label

    fun toJson(): JSONObject = JSONObject().apply {
        put("timestampMillis", timestampMillis)
        put("dateKey", dateKey)
        put("timeLabel", timeLabel)
        if (slotId != null) put("slotId", slotId) else put("slotId", JSONObject.NULL)
        put("durationMillis", durationMillis)
        put("durationMinutes", durationMinutes)
        put("distanceMeters", distanceMeters)
        put("tollFare", tollFare)
        put("taxiFare", taxiFare)
        put("fuelPrice", fuelPrice)
        put("routeOption", routeOption)
        put("source", source)
        put("direction", direction)
    }

    companion object {
        fun fromJson(obj: JSONObject): TravelRecord {
            val slotRaw = obj.optString("slotId", "")
            val normalizedSlot = if (slotRaw.isBlank() || slotRaw == "null") {
                null
            } else {
                ScheduleSlot.fromId(slotRaw)?.id ?: slotRaw
            }
            return TravelRecord(
                timestampMillis = obj.optLong("timestampMillis", 0L),
                dateKey = obj.optString("dateKey", ""),
                timeLabel = obj.optString("timeLabel", ""),
                slotId = normalizedSlot,
                durationMillis = obj.optLong("durationMillis", 0L),
                durationMinutes = obj.optInt("durationMinutes", 0),
                distanceMeters = obj.optInt("distanceMeters", 0),
                tollFare = obj.optInt("tollFare", 0),
                taxiFare = obj.optInt("taxiFare", 0),
                fuelPrice = obj.optInt("fuelPrice", 0),
                routeOption = obj.optString("routeOption", RouteOption.TRAOPTIMAL.apiValue),
                source = obj.optString("source", "APP"),
                direction = obj.optString("direction", CommuteDirection.MORNING.id)
            )
        }
    }
}

data class DailyHistoryRow(
    val dateKey: String,
    val displayDate: String,
    val slot1: TravelRecord?,
    val slot2: TravelRecord?,
    val slot3: TravelRecord?,
    val latestManual: TravelRecord?
)

data class IntervalTimelinePoint(
    val timestampMillis: Long,
    val timeLabel: String,
    val durationLabel: String?,
    val isNowAnchor: Boolean,
    val isNextScheduled: Boolean
)

sealed class FetchResult {
    data class Success(val record: TravelRecord) : FetchResult()
    data class Error(val message: String, val detail: String? = null) : FetchResult()
}
