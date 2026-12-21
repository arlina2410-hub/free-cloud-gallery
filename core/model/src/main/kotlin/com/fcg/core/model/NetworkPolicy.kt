package com.fcg.core.model

/**
 * Upload network policies. Evaluation is conservative: when the connection state is unknown or
 * offline, work waits rather than silently using a connection the user did not allow.
 */
enum class NetworkPolicy {
    /** Uploads only on an unmetered connection (e.g. Wi-Fi/Ethernet). */
    WIFI_ONLY,

    /** Uploads on unmetered or metered connections. */
    WIFI_AND_MOBILE,

    /** Explicitly disables uploads over mobile data. */
    MOBILE_DATA_DISABLED,
}

enum class NetworkState {
    OFFLINE,
    UNMETERED,
    METERED,
    UNKNOWN,
}

data class ConstraintEvaluation(
    val allowed: Boolean,
    val category: ErrorCategory? = null,
    val detail: String? = null,
) {
    companion object {
        fun allow() = ConstraintEvaluation(allowed = true)
        fun wait(category: ErrorCategory, detail: String) =
            ConstraintEvaluation(allowed = false, category = category, detail = detail)
    }
}

object NetworkPolicyEvaluator {
    fun evaluate(
        policy: NetworkPolicy,
        networkState: NetworkState,
        chargingOnly: Boolean = false,
        isCharging: Boolean = true,
    ): ConstraintEvaluation = when {
        networkState == NetworkState.OFFLINE ->
            ConstraintEvaluation.wait(ErrorCategory.NETWORK_UNAVAILABLE, "No network connection")
        networkState == NetworkState.UNKNOWN ->
            ConstraintEvaluation.wait(
                ErrorCategory.NETWORK_UNAVAILABLE,
                "Connection type could not be determined; mobile data will not be used speculatively",
            )
        policy == NetworkPolicy.WIFI_ONLY && networkState == NetworkState.METERED ->
            ConstraintEvaluation.wait(ErrorCategory.NETWORK_POLICY_BLOCKED, "Wi-Fi-only policy blocks metered data")
        policy == NetworkPolicy.MOBILE_DATA_DISABLED && networkState == NetworkState.METERED ->
            ConstraintEvaluation.wait(
                ErrorCategory.NETWORK_POLICY_BLOCKED,
                "Mobile data is disabled for uploads",
            )
        chargingOnly && !isCharging ->
            ConstraintEvaluation.wait(ErrorCategory.CHARGING_REQUIRED, "Charging-only condition is not met")
        else -> ConstraintEvaluation.allow()
    }
}
