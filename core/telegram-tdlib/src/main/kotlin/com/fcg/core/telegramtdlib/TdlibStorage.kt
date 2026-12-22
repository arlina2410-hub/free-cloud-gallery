package com.fcg.core.telegramtdlib

import java.io.File

/** App-private TDLib directories and non-secret client identity strings. */
data class TdlibStorageConfig(
    val databaseDirectory: File,
    val filesDirectory: File,
    val stagingDirectory: File,
    val deviceModel: String = "FCG Android",
    val systemVersion: String = "Android",
    val applicationVersion: String = "0.1.0-phase1",
) {
    init {
        require(databaseDirectory.absolutePath != filesDirectory.absolutePath) {
            "TDLib database and files directories must differ"
        }
        require(deviceModel.isNotBlank()) { "deviceModel must not be blank" }
        require(systemVersion.isNotBlank()) { "systemVersion must not be blank" }
        require(applicationVersion.isNotBlank()) { "applicationVersion must not be blank" }
    }
}
