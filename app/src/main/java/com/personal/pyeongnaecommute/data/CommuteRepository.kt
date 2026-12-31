package com.personal.pyeongnaecommute.data

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object CommuteRepository {

    const val ACTION_DATA_UPDATED = "com.personal.pyeongnaecommute.ACTION_DATA_UPDATED"

    suspend fun fetchAndSave(
        context: Context,
        direction: CommuteDirection,
        source: String,
        slot: ScheduleSlot? = null
    ): FetchResult = withContext(Dispatchers.IO) {
        val prefs = CommutePrefs(context)
        val result = NaverDirectionsClient.fetchDrivingDuration(
            clientId = prefs.getEffectiveClientId(),
            clientSecret = prefs.getEffectiveClientSecret(),
            direction = direction,
            routeOption = prefs.routeOption,
            source = source,
            slot = slot
        )

        when (result) {
            is FetchResult.Success -> prefs.saveRecord(result.record)
            is FetchResult.Error -> prefs.saveError(direction, result.message)
        }

        val updateIntent = Intent(ACTION_DATA_UPDATED).setPackage(context.packageName)
        context.sendBroadcast(updateIntent)
        result
    }
}
