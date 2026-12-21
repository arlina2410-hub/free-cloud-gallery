package com.fcg.core.model

/**
 * Configuration for automatic backup. A rule is only effective after explicit user confirmation
 * (captured by confirmedAtMillis); enabling a rule is a separate deliberate action.
 *
 * OPEN product decisions are represented as safe, explicit flags instead of being silently decided:
 * - includeHidden defaults to false (OD-06 recommendation; hidden never implies backup).
 * - includeExistingMedia defaults to false (OD-05 recommendation; existing media requires opt-in).
 * - chargingOnly defaults to false (OD-10 optional).
 */
data class BackupRule(
    val id: BackupRuleId,
    val name: String,
    val folderIds: Set<String> = emptySet(),
    val categories: Set<MediaCategory>,
    val excludedFolderIds: Set<String> = emptySet(),
    val networkPolicy: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    val chargingOnly: Boolean = false,
    val includeExistingMedia: Boolean = false,
    val includeHidden: Boolean = false,
    val enabled: Boolean = false,
    val confirmedAtMillis: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long = createdAtMillis,
) {
    init {
        require(name.isNotBlank()) { "Rule name must not be blank" }
        require(categories.isNotEmpty()) { "A backup rule must select at least one media category" }
        require(!enabled || confirmedAtMillis != null) {
            "An enabled automatic backup rule must record explicit user confirmation"
        }
    }
}

data class BackupEligibilityDecision(
    val eligible: Boolean,
    val reason: String? = null,
    val matchedRuleId: BackupRuleId? = null,
) {
    companion object {
        fun allow(ruleId: BackupRuleId? = null) = BackupEligibilityDecision(eligible = true, matchedRuleId = ruleId)
        fun deny(reason: String) = BackupEligibilityDecision(eligible = false, reason = reason)
    }
}

object BackupPolicyEngine {
    /**
     * Manual backup requires an explicit user selection. Discovery/visibility alone never queues work,
     * and automatic exclusion filters never override a direct manual selection.
     */
    fun evaluateManual(item: LocalMediaItem, explicitlySelected: Boolean): BackupEligibilityDecision {
        if (!explicitlySelected) return BackupEligibilityDecision.deny("Item was not explicitly selected by the user")
        if (!item.isAvailableAsSource) return BackupEligibilityDecision.deny("Local original is not accessible")
        return BackupEligibilityDecision.allow()
    }

    /**
     * Evaluates whether an item is eligible for automatic backup under the confirmed rules.
     * Never uploads anything by itself; a caller must persist queue work explicitly.
     */
    fun evaluateAutomatic(
        item: LocalMediaItem,
        rules: List<BackupRule>,
        isNewlyDiscovered: Boolean,
    ): BackupEligibilityDecision {
        if (!item.isAvailableAsSource) return BackupEligibilityDecision.deny("Local original is not accessible")
        val enabledRules = rules.filter { it.enabled && it.confirmedAtMillis != null }
        if (enabledRules.isEmpty()) return BackupEligibilityDecision.deny("No confirmed automatic backup rule is enabled")

        var lastReason = "Item did not match any enabled automatic backup rule"
        for (rule in enabledRules) {
            if (item.hidden && !rule.includeHidden) {
                lastReason = "Hidden item excluded from automatic backup by rule configuration"
                continue
            }
            if (!isNewlyDiscovered && !rule.includeExistingMedia) {
                lastReason = "Existing media requires explicit opt-in in the rule"
                continue
            }
            if (rule.categories.isNotEmpty() && item.category !in rule.categories) {
                lastReason = "Media category is not selected by the rule"
                continue
            }
            val folderId = item.folderId
            if (rule.folderIds.isNotEmpty() && (folderId == null || folderId !in rule.folderIds)) {
                lastReason = "Item folder is not selected by the rule"
                continue
            }
            if (folderId != null && folderId in rule.excludedFolderIds) {
                lastReason = "Item folder is excluded by the rule"
                continue
            }
            return BackupEligibilityDecision.allow(rule.id)
        }
        return BackupEligibilityDecision.deny(lastReason)
    }
}
