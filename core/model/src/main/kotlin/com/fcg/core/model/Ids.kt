package com.fcg.core.model

@JvmInline
value class LocalMediaId(val value: String) {
    init {
        require(value.isNotBlank()) { "LocalMediaId must not be blank" }
    }
}

@JvmInline
value class DestinationId(val value: String) {
    init {
        require(value.isNotBlank()) { "DestinationId must not be blank" }
    }
}

@JvmInline
value class RemoteBackupId(val value: String) {
    init {
        require(value.isNotBlank()) { "RemoteBackupId must not be blank" }
    }
}

@JvmInline
value class WorkItemId(val value: String) {
    init {
        require(value.isNotBlank()) { "WorkItemId must not be blank" }
    }
}

@JvmInline
value class BackupRuleId(val value: String) {
    init {
        require(value.isNotBlank()) { "BackupRuleId must not be blank" }
    }
}

@JvmInline
value class RestoreJobId(val value: String) {
    init {
        require(value.isNotBlank()) { "RestoreJobId must not be blank" }
    }
}

@JvmInline
value class ArchiveScanId(val value: String) {
    init {
        require(value.isNotBlank()) { "ArchiveScanId must not be blank" }
    }
}
