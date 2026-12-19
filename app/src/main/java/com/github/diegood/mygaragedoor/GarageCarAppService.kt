package com.github.diegood.mygaragedoor

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

class GarageCarAppService : CarAppService() {
    override fun onCreateSession(): Session {
        return GarageCarSession()
    }

    override fun createHostValidator(): HostValidator {
        // En debug se acepta cualquier host (DHU, etc.); en release solo los hosts oficiales
        return if (applicationContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }
}

private class GarageCarSession : Session() {
    init {
        lifecycle.addObserver(CarDataReporter(this))
    }

    override fun onCreateScreen(intent: Intent): Screen {
        return GarageCarScreen(carContext)
    }
}
