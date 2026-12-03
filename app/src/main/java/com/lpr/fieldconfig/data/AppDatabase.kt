package com.lpr.fieldconfig.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.withTransaction

@Database(
    entities = [
        Device::class,
        PlateRecord::class,
        WhitelistEntry::class,
        RuleDraft::class,
        ConfigDraft::class,
    ],
    version = 2,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun plateRecordDao(): PlateRecordDao
    abstract fun whitelistDao(): WhitelistDao
    abstract fun ruleDao(): RuleDao
    abstract fun configDao(): ConfigDao

    companion object {
        const val DATABASE_NAME = "lpr-fieldconfig.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DATABASE_NAME)
                .addMigrations(MIGRATION_1_2)
                .build()

        /** Adds private-BUS port and per-row camera synchronization metadata without data loss. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE devices ADD COLUMN busPort INTEGER NOT NULL DEFAULT 8131")
                db.execSQL("ALTER TABLE whitelist_entries ADD COLUMN devicePayloadJson TEXT")
                db.execSQL("ALTER TABLE whitelist_entries ADD COLUMN syncState TEXT NOT NULL DEFAULT 'LOCAL'")
                db.execSQL("ALTER TABLE whitelist_entries ADD COLUMN lastSyncedAt INTEGER")
            }
        }

        suspend fun clearAllData(database: AppDatabase) = database.withTransaction {
            database.plateRecordDao().deleteAll()
            database.whitelistDao().deleteAll()
            database.ruleDao().deleteAll()
            database.configDao().deleteAll()
            database.deviceDao().deleteAll()
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }
    }
}
