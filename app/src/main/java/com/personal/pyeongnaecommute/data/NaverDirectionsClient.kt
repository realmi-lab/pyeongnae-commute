package com.personal.pyeongnaecommute.data

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

object NaverDirectionsClient {

    private const val ENDPOINT = "https://maps.apigw.ntruss.com/map-direction/v1/driving"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    fun fetchDrivingDuration(
        clientId: String,
        clientSecret: String,
        direction: CommuteDirection,
        routeOption: RouteOption,
        source: String,
        slot: ScheduleSlot?
    ): FetchResult {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            return FetchResult.Error(
                message = "API 키가 설정되지 않았습니다",
                detail = "우측 상단 설정(⚙)에서 네이버 클라우드 Client ID / Secret을 입력해 주세요."
            )
        }

        val startParam = String.format(Locale.US, "%.6f,%.6f", direction.startLng, direction.startLat)
        val goalParam = String.format(Locale.US, "%.6f,%.6f", direction.goalLng, direction.goalLat)
        val query = "start=${URLEncoder.encode(startParam, "UTF-8")}" +
            "&goal=${URLEncoder.encode(goalParam, "UTF-8")}" +
            "&option=${URLEncoder.encode(routeOption.apiValue, "UTF-8")}"

        var conn: HttpURLConnection? = null
        return try {
            val url = URL("$ENDPOINT?$query")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("x-ncp-apigw-api-key-id", clientId)
                setRequestProperty("x-ncp-apigw-api-key", clientSecret)
                setRequestProperty("Accept", "application/json")
            }

            val statusCode = conn.responseCode
            val stream = if (statusCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (statusCode !in 200..299) {
                val friendly = when (statusCode) {
                    401, 403 -> "API 키 인증 실패 (Client ID / Secret 확인 필요)"
                    429 -> "호출 한도 초과 또는 NCP Maps에서 Directions 5 미선택"
                    else -> "네이버 지도 API 오류 (HTTP $statusCode)"
                }
                return FetchResult.Error(friendly, body.take(300))
            }

            val root = JSONObject(body)
            val code = root.optInt("code", -1)
            if (code != 0) {
                val apiMsg = root.optString("message", "경로를 찾을 수 없습니다")
                return FetchResult.Error("경로 조회 실패: $apiMsg", body.take(300))
            }

            val routeObj = root.optJSONObject("route")
                ?: return FetchResult.Error("경로 데이터가 비어 있습니다")

            var routeArray = routeObj.optJSONArray(routeOption.apiValue)
            if (routeArray == null || routeArray.length() == 0) {
                val keys = routeObj.keys()
                if (keys.hasNext()) {
                    routeArray = routeObj.optJSONArray(keys.next())
                }
            }
            if (routeArray == null || routeArray.length() == 0) {
                return FetchResult.Error("자동차 경로 결과가 없습니다")
            }

            val summary = routeArray.getJSONObject(0).optJSONObject("summary")
                ?: return FetchResult.Error("경로 요약 정보가 없습니다")

            val durationMillis = summary.optLong("duration", 0L)
            val distanceMeters = summary.optInt("distance", 0)
            val tollFare = summary.optInt("tollFare", 0)
            val taxiFare = summary.optInt("taxiFare", 0)
            val fuelPrice = summary.optInt("fuelPrice", 0)

            val durationMinutes = max(1, (durationMillis / 60_000.0).roundToInt())
            val now = System.currentTimeMillis()

            val record = TravelRecord(
                timestampMillis = now,
                dateKey = CommutePrefs.todayDateKey(now),
                timeLabel = CommutePrefs.timeLabel(now),
                slotId = slot?.id,
                durationMillis = durationMillis,
                durationMinutes = durationMinutes,
                distanceMeters = distanceMeters,
                tollFare = tollFare,
                taxiFare = taxiFare,
                fuelPrice = fuelPrice,
                routeOption = routeOption.apiValue,
                source = source,
                direction = direction.id
            )
            FetchResult.Success(record)
        } catch (e: UnknownHostException) {
            FetchResult.Error("인터넷 연결을 확인해 주세요", e.message)
        } catch (e: SocketTimeoutException) {
            FetchResult.Error("응답 시간 초과 (잠시 후 다시 시도)", e.message)
        } catch (e: Exception) {
            FetchResult.Error("조회 중 오류가 발생했습니다", e.message)
        } finally {
            conn?.disconnect()
        }
    }
}
