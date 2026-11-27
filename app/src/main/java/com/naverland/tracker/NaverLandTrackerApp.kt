package com.naverland.tracker

import android.app.Application
import com.naverland.tracker.data.backup.DatabaseBackupManager
import com.naverland.tracker.data.local.AppDatabase
import com.naverland.tracker.data.local.SyncPreferences
import com.naverland.tracker.data.remote.NaverLandRemoteDataSource
import com.naverland.tracker.data.remote.NaverLandSessionBridge
import com.naverland.tracker.data.repository.ComplexRepository
import com.naverland.tracker.sync.SyncNotificationHelper
import com.naverland.tracker.sync.SyncScheduleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NaverLandTrackerApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: AppDatabase
        private set

    lateinit var syncPreferences: SyncPreferences
        private set

    lateinit var sessionBridge: NaverLandSessionBridge
        private set

    lateinit var remoteDataSource: NaverLandRemoteDataSource
        private set

    lateinit var repository: ComplexRepository
        private set

    lateinit var syncScheduleManager: SyncScheduleManager
        private set

    override fun onCreate() {
        super.onCreate()

        database = AppDatabase.getInstance(this)
        syncPreferences = SyncPreferences(this)
        sessionBridge = NaverLandSessionBridge(this, syncPreferences)
        remoteDataSource = NaverLandRemoteDataSource(syncPreferences, sessionBridge)
        repository = ComplexRepository(
            complexDao = database.complexDao(),
            remoteDataSource = remoteDataSource,
            syncPreferences = syncPreferences,
            backupManager = DatabaseBackupManager(this, database)
        )
        syncScheduleManager = SyncScheduleManager(this, syncPreferences)

        SyncNotificationHelper.ensureChannels(this)

        syncScheduleManager.applyCurrentSchedule()

        appScope.launch {
            repository.ensureDefaultComplex()
        }
    }
}
