package com.fcg.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.WorkState
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalMediaDao {
    @Query("SELECT * FROM local_media WHERE id = :id")
    suspend fun getById(id: String): LocalMediaEntity?

    @Query("SELECT * FROM local_media WHERE sourceKind = :sourceKind AND sourceIdentity = :sourceIdentity")
    suspend fun getBySourceIdentity(sourceKind: LocalSourceKind, sourceIdentity: String): LocalMediaEntity?

    @Query("SELECT * FROM local_media ORDER BY captureDateMillis DESC, lastIndexedAtMillis DESC")
    suspend fun getAll(): List<LocalMediaEntity>

    @Query("SELECT * FROM local_media ORDER BY captureDateMillis DESC, lastIndexedAtMillis DESC")
    fun observeAll(): Flow<List<LocalMediaEntity>>

    @Query("SELECT * FROM local_media WHERE sourceKind = :sourceKind")
    suspend fun getBySourceKind(sourceKind: LocalSourceKind): List<LocalMediaEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: LocalMediaEntity)

    @Update
    suspend fun update(entity: LocalMediaEntity)

    @Query("UPDATE local_media SET hidden = :hidden WHERE id = :id")
    suspend fun setHidden(id: String, hidden: Boolean): Int

    @Query("UPDATE local_media SET sha256 = :sha256, hashState = :hashState, sizeBytes = :sizeBytes WHERE id = :id")
    suspend fun updateHash(id: String, sha256: String?, hashState: com.fcg.core.model.HashState, sizeBytes: Long?): Int

    @Query("DELETE FROM local_media WHERE id = :id")
    suspend fun deleteById(id: String): Int
}

@Dao
interface LocalSourceStateDao {
    @Upsert
    suspend fun upsert(entity: LocalSourceStateEntity)

    @Query("SELECT * FROM local_source_states WHERE sourceKind = :sourceKind")
    suspend fun get(sourceKind: LocalSourceKind): LocalSourceStateEntity?

    @Query("SELECT * FROM local_source_states")
    suspend fun getAll(): List<LocalSourceStateEntity>
}

@Dao
interface DestinationDao {
    @Upsert
    suspend fun upsert(entity: DestinationEntity)

    @Query("SELECT * FROM destinations WHERE id = :id")
    suspend fun getById(id: String): DestinationEntity?

    @Query("SELECT * FROM destinations ORDER BY displayName ASC")
    suspend fun getAll(): List<DestinationEntity>

    @Query("SELECT * FROM destinations ORDER BY displayName ASC")
    fun observeAll(): Flow<List<DestinationEntity>>

    @Query("UPDATE destinations SET activeForNewWork = 0 WHERE id != :exceptId")
    suspend fun deactivateAllExcept(exceptId: String?)
}

@Dao
interface RemoteBackupDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: RemoteBackupEntity)

    @Update
    suspend fun update(entity: RemoteBackupEntity): Int

    @Query("SELECT * FROM remote_backups WHERE id = :id")
    suspend fun getById(id: String): RemoteBackupEntity?

    @Query(
        "SELECT * FROM remote_backups WHERE destinationId = :destinationId AND remotePeerId = :remotePeerId AND remoteMessageId = :remoteMessageId",
    )
    suspend fun getByRemoteIdentity(
        destinationId: String,
        remotePeerId: String,
        remoteMessageId: String,
    ): RemoteBackupEntity?

    @Query("SELECT * FROM remote_backups WHERE localMediaId = :localMediaId ORDER BY uploadedAtMillis DESC")
    suspend fun getByLocalMediaId(localMediaId: String): List<RemoteBackupEntity>

    @Query("SELECT * FROM remote_backups WHERE sourceIdentity = :sourceIdentity AND destinationId = :destinationId")
    suspend fun getBySourceIdentity(sourceIdentity: String, destinationId: String): List<RemoteBackupEntity>

    @Query("SELECT * FROM remote_backups WHERE status = 'CONFIRMED' ORDER BY uploadedAtMillis DESC")
    suspend fun getConfirmed(): List<RemoteBackupEntity>

    @Query("SELECT * FROM remote_backups WHERE status = 'CONFIRMED' ORDER BY uploadedAtMillis DESC")
    fun observeConfirmed(): Flow<List<RemoteBackupEntity>>

    @Query("SELECT * FROM remote_backups WHERE status = 'CONFIRMED' AND localMediaId IS NULL ORDER BY uploadedAtMillis DESC")
    suspend fun getConfirmedCloudOnly(): List<RemoteBackupEntity>

    @Query("SELECT * FROM remote_backups WHERE destinationId = :destinationId AND status = 'CONFIRMED'")
    suspend fun getConfirmedByDestination(destinationId: String): List<RemoteBackupEntity>

    @Query("SELECT * FROM remote_backups ORDER BY uploadedAtMillis DESC")
    suspend fun getAll(): List<RemoteBackupEntity>

    @Query("UPDATE remote_backups SET status = :status, lastVerifiedAtMillis = :verifiedAt WHERE id = :id")
    suspend fun setStatus(id: String, status: com.fcg.core.model.RemoteBackupStatus, verifiedAt: Long?): Int

    @Query("UPDATE remote_backups SET localMediaId = :localMediaId WHERE localMediaId = :oldLocalMediaId")
    suspend fun reassignLocalMedia(oldLocalMediaId: String, localMediaId: String?): Int

    @Query("UPDATE remote_backups SET localMediaId = :localMediaId WHERE id = :id")
    suspend fun setLocalMedia(id: String, localMediaId: String?): Int

    @Query("UPDATE remote_backups SET localMediaId = :localMediaId WHERE id = :id AND localMediaId IS NULL")
    suspend fun linkLocalMediaIfUnlinked(id: String, localMediaId: String): Int
}

@Dao
interface BackupRuleDao {
    @Upsert
    suspend fun upsert(entity: BackupRuleEntity)

    @Query("SELECT * FROM backup_rules WHERE id = :id")
    suspend fun getById(id: String): BackupRuleEntity?

    @Query("SELECT * FROM backup_rules ORDER BY createdAtMillis ASC")
    suspend fun getAll(): List<BackupRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceFolders(rows: List<BackupRuleFolderEntity>)

    @Query("DELETE FROM backup_rule_folders WHERE ruleId = :ruleId")
    suspend fun deleteFoldersForRule(ruleId: String)

    @Query("SELECT * FROM backup_rule_folders WHERE ruleId = :ruleId")
    suspend fun getFoldersForRule(ruleId: String): List<BackupRuleFolderEntity>

    @Query("SELECT * FROM backup_rule_folders")
    suspend fun getAllFolders(): List<BackupRuleFolderEntity>

    @Query("DELETE FROM backup_rules WHERE id = :id")
    suspend fun deleteRule(id: String): Int

    @Query("UPDATE backup_rules SET enabled = 0, updatedAtMillis = :updatedAt WHERE id = :id")
    suspend fun disableRule(id: String, updatedAt: Long): Int
}

@Dao
interface WorkDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: WorkItemEntity): Long

    @Query("SELECT * FROM work_items WHERE id = :id")
    suspend fun getById(id: String): WorkItemEntity?

    @Query("SELECT * FROM work_items WHERE idempotencyKey = :idempotencyKey")
    suspend fun getByIdempotencyKey(idempotencyKey: String): WorkItemEntity?

    @Query("SELECT * FROM work_items ORDER BY createdAtMillis ASC")
    suspend fun getAll(): List<WorkItemEntity>

    @Query("SELECT * FROM work_items ORDER BY createdAtMillis ASC")
    fun observeAll(): Flow<List<WorkItemEntity>>

    @Query(
        """
        SELECT * FROM work_items
        WHERE state IN (:states)
          AND (leaseOwner IS NULL OR leaseExpiresAtMillis IS NULL OR leaseExpiresAtMillis <= :now)
          AND (nextAttemptAtMillis IS NULL OR nextAttemptAtMillis <= :now)
        ORDER BY createdAtMillis ASC
        LIMIT :limit
        """,
    )
    suspend fun selectDue(states: List<WorkState>, now: Long, limit: Int): List<WorkItemEntity>

    @Query(
        """
        UPDATE work_items
        SET leaseOwner = :owner, leaseExpiresAtMillis = :expiresAt, updatedAtMillis = :now
        WHERE id = :id
          AND state NOT IN ('CONFIRMED', 'COMPLETED', 'CANCELLED', 'PAUSED')
          AND (leaseOwner IS NULL OR leaseExpiresAtMillis IS NULL OR leaseExpiresAtMillis <= :now)
        """,
    )
    suspend fun acquireLease(id: String, owner: String, now: Long, expiresAt: Long): Int

    @Query(
        """
        UPDATE work_items
        SET progressBytes = :progressBytes, updatedAtMillis = :now
        WHERE id = :id AND leaseOwner = :owner
          AND state IN ('PREPARING', 'UPLOADING', 'DOWNLOADING', 'VERIFYING')
        """,
    )
    suspend fun updateProgress(id: String, owner: String, progressBytes: Long, now: Long): Int

    @Query(
        """
        SELECT * FROM work_items
        WHERE leaseOwner IS NOT NULL
          AND leaseExpiresAtMillis IS NOT NULL
          AND leaseExpiresAtMillis <= :now
          AND state IN ('PREPARING', 'UPLOADING', 'DOWNLOADING', 'VERIFYING')
        """,
    )
    suspend fun getExpiredActiveLeases(now: Long): List<WorkItemEntity>

    @Update
    suspend fun update(entity: WorkItemEntity): Int

    @Query("SELECT COUNT(*) FROM work_items WHERE state = :state")
    suspend fun countByState(state: WorkState): Int
}

@Dao
interface RestoreRecordDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: RestoreRecordEntity)

    /** Deterministic per-work record ids make completion retry safe without duplicating history. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: RestoreRecordEntity): Long

    @Update
    suspend fun update(entity: RestoreRecordEntity)

    @Query(
        "SELECT * FROM restore_records WHERE remoteBackupId = :remoteBackupId AND targetLocationRef = :targetLocationRef ORDER BY restoredAtMillis DESC LIMIT 1",
    )
    suspend fun getLatestForTarget(remoteBackupId: String, targetLocationRef: String): RestoreRecordEntity?

    @Query("SELECT * FROM restore_records WHERE workItemId = :workItemId")
    suspend fun getByWorkItem(workItemId: String): List<RestoreRecordEntity>

    @Query("SELECT * FROM restore_records ORDER BY restoredAtMillis ASC")
    suspend fun getAll(): List<RestoreRecordEntity>
}

@Dao
interface ArchiveScanDao {
    @Upsert
    suspend fun upsert(entity: ArchiveScanEntity)

    @Query("SELECT * FROM archive_scans WHERE id = :id")
    suspend fun getById(id: String): ArchiveScanEntity?

    @Query("SELECT * FROM archive_scans WHERE destinationId = :destinationId ORDER BY startedAtMillis DESC")
    suspend fun getByDestination(destinationId: String): List<ArchiveScanEntity>

    @Query("SELECT * FROM archive_scans ORDER BY startedAtMillis DESC")
    suspend fun getAll(): List<ArchiveScanEntity>
}

@Dao
interface QueueStateDao {
    @Upsert
    suspend fun upsert(entity: QueueStateEntity)

    @Query("SELECT * FROM queue_state WHERE key = ${QueueStateEntity.SINGLETON_KEY}")
    suspend fun get(): QueueStateEntity?
}
