package com.example

import android.app.Application
import com.example.call.CallNotificationManager
import com.example.call.CallSessionCoordinator
import com.example.data.PulseCallRepository
import com.example.data.local.PulseCallDatabase
import com.example.data.local.SettingsDataStore
import com.example.p2p.LocalNetworkSignaling

class PulseCallApp : Application() {

    lateinit var repository: PulseCallRepository
        private set

    lateinit var localSignaling: LocalNetworkSignaling
        private set

    lateinit var callCoordinator: CallSessionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        CallNotificationManager.ensureChannels(this)
        val db = PulseCallDatabase.getInstance(this)
        val settings = SettingsDataStore(this)
        repository = PulseCallRepository(this, db.pulseCallDao(), settings)
        localSignaling = LocalNetworkSignaling(this, repository)
        callCoordinator = CallSessionCoordinator(this, repository, localSignaling)
    }
}
