package com.example.data.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_devices")
data class CachedDevice(
    @PrimaryKey val id: Long,
    val name: String,
    val uniqueId: String,
    val status: String,
    val lastUpdate: String?,
    val latitude: Double,
    val longitude: Double,
    val speed: Double,
    val address: String?,
    val category: String?
)

@Entity(tableName = "cached_alerts")
data class CachedAlert(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: Long,
    val deviceName: String,
    val type: String, // "alarm", "geofence", "overspeed"
    val alarmType: String?, // "sos", "shock", "powerCut", "overspeed", etc.
    val timestamp: Long = System.currentTimeMillis(),
    val latitude: Double,
    val longitude: Double,
    val message: String
)

@Entity(
    tableName = "cached_report_summaries",
    primaryKeys = ["deviceId", "fromUtc", "toUtc"]
)
data class CachedReportSummary(
    val deviceId: Long,
    val fromUtc: String,
    val toUtc: String,
    val deviceName: String,
    val distance: Double,
    val averageSpeed: Double,
    val maxSpeed: Double,
    val spentFuel: Double,
    val engineHours: Long,
    val isHistorical: Boolean = true,
    val cachedAt: Long = System.currentTimeMillis()
)

@Dao
interface CachedDeviceDao {
    @Query("SELECT * FROM cached_devices ORDER BY name ASC")
    fun getAllDevicesFlow(): Flow<List<CachedDevice>>

    @Query("SELECT * FROM cached_devices ORDER BY name ASC")
    suspend fun getAllDevicesDirect(): List<CachedDevice>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDevices(devices: List<CachedDevice>)

    @Query("DELETE FROM cached_devices")
    suspend fun clearDevices()
}

@Dao
interface CachedAlertDao {
    @Query("SELECT * FROM cached_alerts ORDER BY timestamp DESC")
    fun getAllAlertsFlow(): Flow<List<CachedAlert>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlert(alert: CachedAlert)

    @Query("DELETE FROM cached_alerts WHERE id = :id")
    suspend fun deleteAlert(id: Long)

    @Query("DELETE FROM cached_alerts")
    suspend fun clearAlerts()
}

@Dao
interface CachedReportSummaryDao {
    @Query("SELECT * FROM cached_report_summaries WHERE deviceId = :deviceId AND fromUtc = :fromUtc AND toUtc = :toUtc LIMIT 1")
    suspend fun getSummary(deviceId: Long, fromUtc: String, toUtc: String): CachedReportSummary?

    @Query("SELECT * FROM cached_report_summaries WHERE deviceId IN (:deviceIds) AND fromUtc = :fromUtc AND toUtc = :toUtc")
    suspend fun getSummariesForDevices(deviceIds: List<Long>, fromUtc: String, toUtc: String): List<CachedReportSummary>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSummaries(summaries: List<CachedReportSummary>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSummary(summary: CachedReportSummary)

    @Query("DELETE FROM cached_report_summaries WHERE cachedAt < :expireBefore")
    suspend fun purgeOlderThan(expireBefore: Long)
}

@Database(entities = [CachedDevice::class, CachedAlert::class, CachedReportSummary::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): CachedDeviceDao
    abstract fun alertDao(): CachedAlertDao
    abstract fun reportSummaryDao(): CachedReportSummaryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_report_summaries` (
                        `deviceId` INTEGER NOT NULL,
                        `fromUtc` TEXT NOT NULL,
                        `toUtc` TEXT NOT NULL,
                        `deviceName` TEXT NOT NULL,
                        `distance` REAL NOT NULL,
                        `averageSpeed` REAL NOT NULL,
                        `maxSpeed` REAL NOT NULL,
                        `spentFuel` REAL NOT NULL,
                        `engineHours` INTEGER NOT NULL,
                        `isHistorical` INTEGER NOT NULL,
                        `cachedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`deviceId`, `fromUtc`, `toUtc`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "saas_gps_tracker_db"
                )
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
