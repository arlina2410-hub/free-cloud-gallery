package com.fcg.core.model

import java.security.MessageDigest
import java.util.Locale

/**
 * Deterministic identifiers/hashes derived from stable inputs so rescans, app restarts and
 * reconstruction cannot create duplicate records for the same logical object.
 */
object StableIds {
    fun sha256Hex(value: String): String =
        sha256Hex(value.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString(separator = "") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
        }
    }

    fun localMediaId(sourceKind: LocalSourceKind, sourceIdentity: String): LocalMediaId =
        LocalMediaId("lm_" + sha256Hex("${sourceKind.name}\u0000$sourceIdentity"))

    fun remoteBackupId(identity: String): RemoteBackupId =
        RemoteBackupId("rb_" + sha256Hex("remote-backup\u0000$identity"))

    fun workItemId(idempotencyKey: String): WorkItemId =
        WorkItemId("wk_" + sha256Hex("work\u0000$idempotencyKey"))

    fun restoreJobId(idempotencyKey: String): RestoreJobId =
        RestoreJobId("rj_" + sha256Hex("restore\u0000$idempotencyKey"))

    fun archiveScanId(identity: String): ArchiveScanId =
        ArchiveScanId("as_" + sha256Hex("archive-scan\u0000$identity"))

    fun destinationId(provider: String, accountRef: String, remotePeerId: String): DestinationId =
        DestinationId("dst_" + sha256Hex("destination\u0000$provider\u0000$accountRef\u0000$remotePeerId"))

    fun backupRuleId(name: String, createdAtMillis: Long): BackupRuleId =
        BackupRuleId("rule_" + sha256Hex("rule\u0000$name\u0000$createdAtMillis"))
}
