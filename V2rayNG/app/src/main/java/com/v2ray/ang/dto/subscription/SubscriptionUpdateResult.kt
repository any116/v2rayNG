package com.v2ray.ang.dto.subscription

/**
 * Result of subscription update operation
 */
data class SubscriptionUpdateResult(
    val configCount: Int = 0,          // Total configs updated
    val successCount: Int = 0,         // Subscriptions updated successfully
    val failureCount: Int = 0,         // Subscriptions failed to update
    val skipCount: Int = 0,            // Subscriptions skipped (disabled)
    val retryableFailureCount: Int = 0 // Failures that should use WorkManager backoff
) {
    operator fun plus(other: SubscriptionUpdateResult) = SubscriptionUpdateResult(
        configCount = configCount + other.configCount,
        successCount = successCount + other.successCount,
        failureCount = failureCount + other.failureCount,
        skipCount = skipCount + other.skipCount,
        retryableFailureCount = retryableFailureCount + other.retryableFailureCount
    )
}
