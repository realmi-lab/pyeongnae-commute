package com.personal.pyeongnaecommute.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.personal.pyeongnaecommute.widget.CommuteWidgetProvider

class BootAndRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        CommuteScheduler.scheduleAll(appContext)
        CommuteWidgetProvider.updateAllWidgets(appContext, isLoading = false)
    }
}
