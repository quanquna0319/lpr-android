package com.lpr.fieldconfig

import android.content.Context
import com.lpr.fieldconfig.data.AppDatabase
import com.lpr.fieldconfig.data.SecureCredentialStore
import com.lpr.fieldconfig.data.SettingsRepository
import com.lpr.fieldconfig.data.repository.ConfigRepository
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.data.repository.RuleRepository
import com.lpr.fieldconfig.data.repository.WhitelistRepository
import com.lpr.fieldconfig.data.repository.WhitelistSyncService

/** Small manual service locator; keeps the app dependency-free and easy to audit. */
class AppContainer(context: Context) {
    private val applicationContext = context.applicationContext
    val database: AppDatabase by lazy { AppDatabase.build(applicationContext) }
    val credentialStore: SecureCredentialStore by lazy { SecureCredentialStore() }
    val deviceRepository: DeviceRepository by lazy { DeviceRepository.from(database, credentialStore) }
    val plateRepository: PlateRepository by lazy { PlateRepository.from(database) }
    val whitelistRepository: WhitelistRepository by lazy { WhitelistRepository.from(database) }
    val whitelistSyncService: WhitelistSyncService by lazy { WhitelistSyncService(database, deviceRepository) }
    val ruleRepository: RuleRepository by lazy { RuleRepository.from(database) }
    val configRepository: ConfigRepository by lazy { ConfigRepository.from(database) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(applicationContext) }
}

class LprApplication : android.app.Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
