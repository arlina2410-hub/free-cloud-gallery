package com.fcg.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        LocalMediaEntity::class,
        LocalSourceStateEntity::class,
        DestinationEntity::class,
        RemoteBackupEntity::class,
        BackupRuleEntity::class,
        BackupRuleFolderEntity::class,
        WorkItemEntity::class,
        RestoreRecordEntity::class,
        ArchiveScanEntity::class,
        QueueStateEntity::class,
    ],
    version = FcgDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class FcgDatabase : RoomDatabase() {
    abstract fun localMediaDao(): LocalMediaDao
    abstract fun localSourceStateDao(): LocalSourceStateDao
    abstract fun destinationDao(): DestinationDao
    abstract fun remoteBackupDao(): RemoteBackupDao
    abstract fun backupRuleDao(): BackupRuleDao
    abstract fun workDao(): WorkDao
    abstract fun restoreRecordDao(): RestoreRecordDao
    abstract fun archiveScanDao(): ArchiveScanDao
    abstract fun queueStateDao(): QueueStateDao

    companion object {
        const val SCHEMA_VERSION = 1
        const val DATABASE_NAME = "fcg.db"

        /**
         * Explicit forward migrations only. Destructive fallback is intentionally never enabled:
         * upgrades must preserve local media metadata, remote references and queue state.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun builder(context: Context, name: String = DATABASE_NAME): RoomDatabase.Builder<FcgDatabase> =
            Room.databaseBuilder(context.applicationContext, FcgDatabase::class.java, name)
                .addMigrations(*MIGRATIONS)
    }
}
