package com.personal.pyeongnaecommute

import android.app.Application
import com.personal.pyeongnaecommute.notification.CommuteNotifier
import com.personal.pyeongnaecommute.schedule.CommuteScheduler

class CommuteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CommuteNotifier.ensureChannel(this)
        CommuteScheduler.scheduleAll(this)
    }
}
