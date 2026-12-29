package com.driveos

import android.app.Application
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo

class DriveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        TripsRepo.init(this)
        com.driveos.data.DriveJournal.init(this)
        com.driveos.service.OfflineAreas.init(this)
    }
}
