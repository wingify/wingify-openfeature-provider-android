/**
 * Copyright (c) 2026 Wingify Software Pvt. Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wingify.sdk.fme.openfeature

import android.content.Context
import android.util.Log
import com.wingify.interfaces.integration.IntegrationCallback
import com.wingify.models.user.WingifyInitOptions
import com.wingify.packages.storage.Connector
import com.wingify.sdk.fme.openfeature.Constants.ACCOUNT_ID
import com.wingify.sdk.fme.openfeature.Constants.BATCH_MIN_SIZE
import com.wingify.sdk.fme.openfeature.Constants.BATCH_UPLOAD_TIME_INTERVAL
import com.wingify.sdk.fme.openfeature.Constants.CACHED_DECISION_EXPIRY_TIME
import com.wingify.sdk.fme.openfeature.Constants.CACHED_SETTINGS_EXPIRY_TIME
import com.wingify.sdk.fme.openfeature.Constants.CONTEXT
import com.wingify.sdk.fme.openfeature.Constants.GATEWAY_SERVICE
import com.wingify.sdk.fme.openfeature.Constants.INIT_TIMEOUT_MS_KEY
import com.wingify.sdk.fme.openfeature.Constants.INTEGRATIONS
import com.wingify.sdk.fme.openfeature.Constants.IS_ALIASING_ENABLED
import com.wingify.sdk.fme.openfeature.Constants.IS_USAGE_STATS_DISABLED
import com.wingify.sdk.fme.openfeature.Constants.LOGGER
import com.wingify.sdk.fme.openfeature.Constants.POLL_INTERVAL
import com.wingify.sdk.fme.openfeature.Constants.SDK_KEY
import com.wingify.sdk.fme.openfeature.Constants.SDK_NAME
import com.wingify.sdk.fme.openfeature.Constants.SDK_VERSION
import com.wingify.sdk.fme.openfeature.Constants.SHOULD_TRIGGER_INTEGRATION_ALWAYS
import com.wingify.sdk.fme.openfeature.Constants.STORAGE

private const val TAG = "WingifyProvider"

/**
 * Maps the public option map onto the SDK's options object.
 *
 * A key with the wrong type is ignored with a warning, so one bad optional value does not fail the
 * init; only `sdkKey` and `accountId` are required. A missing `Context` is also only a warning: the
 * SDK still initializes, but cannot derive a device id for users without a targeting key.
 *
 * @receiver the provider options a caller passed to `WingifyProvider(options)`.
 * @return options ready for `Wingify.init`.
 * @throws IllegalArgumentException when `sdkKey` or `accountId` is missing, or `accountId` is not
 * a whole number.
 */
internal fun Map<String, Any>.toWingifyInitOptions(): WingifyInitOptions {
    val sdkKey = this[SDK_KEY]?.toString()
        ?: throw IllegalArgumentException("'$SDK_KEY' is required to initialize Wingify.")
    val accountId = requiredAccountId()

    return WingifyInitOptions().apply {
        this.sdkKey = sdkKey
        this.accountId = accountId
        val appContext = this@toWingifyInitOptions[CONTEXT] as? Context
        if (appContext != null) {
            context = appContext
        } else {
            Log.w(TAG, "WARNING: Application context is necessary for SDK to work.")
        }
        exactInt(POLL_INTERVAL)?.let { pollInterval = it }
        (this@toWingifyInitOptions[STORAGE] as? Connector)?.let { storage = it }
        (this@toWingifyInitOptions[LOGGER] as? Map<String, Any>)?.let { logger = it }
        (this@toWingifyInitOptions[INTEGRATIONS] as? IntegrationCallback)?.let { integrations = it }
        exactInt(CACHED_SETTINGS_EXPIRY_TIME)?.let { cachedSettingsExpiryTime = it }
        exactInt(CACHED_DECISION_EXPIRY_TIME)?.let { cachedDecisionExpiryTime = it }
        exactInt(BATCH_MIN_SIZE)?.let { batchMinSize = it }
        exactLong(BATCH_UPLOAD_TIME_INTERVAL)?.let { batchUploadTimeInterval = it }
        (this@toWingifyInitOptions[IS_ALIASING_ENABLED] as? Boolean)?.let { isAliasingEnabled = it }
        (this@toWingifyInitOptions[SDK_NAME] as? String)?.let { sdkName = it }
        (this@toWingifyInitOptions[SDK_VERSION] as? String)?.let { sdkVersion = it }
        (this@toWingifyInitOptions[GATEWAY_SERVICE] as? Map<String, Any>)?.let { gatewayService = it }
        (this@toWingifyInitOptions[SHOULD_TRIGGER_INTEGRATION_ALWAYS] as? Boolean)
            ?.let { shouldTriggerIntegrationCallbackAlways = it }
        (this@toWingifyInitOptions[IS_USAGE_STATS_DISABLED] as? Boolean)
            ?.let { isUsageStatsDisabled = it }
    }
}

private fun Map<String, Any>.exactInt(key: String): Int? =
    exact(key) { it.toIntExactOrNull() }

private fun Map<String, Any>.exactLong(key: String): Long? =
    exact(key) { it.toExactLongOrNull() }

/**
 * Reads the `initTimeoutMs` option, falling back to [INIT_TIMEOUT_MILLIS].
 *
 * A missing, fractional, or non-positive value keeps the default: `withTimeoutOrNull` treats a
 * non-positive timeout as already elapsed, so accepting one would make every init time out.
 *
 * @return a positive timeout in milliseconds.
 */
internal fun Map<String, Any>.initTimeoutMs(): Long {
    val timeout = exactLong(INIT_TIMEOUT_MS_KEY) ?: return INIT_TIMEOUT_MILLIS
    if (timeout > 0L) return timeout
    Log.w(TAG, "WARNING: '$INIT_TIMEOUT_MS_KEY' must be a positive integer.")
    return INIT_TIMEOUT_MILLIS
}

/**
 * Reads a whole number from an option, accepting any [Number] that converts exactly.
 *
 * @return null when the key is absent, is not a number, or is fractional or out of range; a warning
 * is logged for the last two so a typo stays visible.
 */
private fun <T> Map<String, Any>.exact(key: String, convert: (Number) -> T?): T? {
    val raw = this[key] ?: return null
    val value = (raw as? Number)?.let(convert)
    if (value != null) return value
    Log.w(TAG, "WARNING: '$key' must be an integer.")
    return null
}

private fun Number.toExactLongOrNull(): Long? = when (this) {
    is Long -> this
    is Int -> toLong()
    else -> toDouble().toExactLongOrNull()
}

/**
 * Converts to a Long only when exactly representable.
 *
 * The upper bound is exclusive because `Long.MAX_VALUE.toDouble()` rounds up past the largest long:
 * a value in that gap would saturate on conversion and report a number the caller never passed.
 *
 * @return null for a fractional, non-finite, or out-of-range value.
 */
private fun Double.toExactLongOrNull(): Long? {
    if (!isFinite() || this % 1.0 != 0.0) return null
    if (this < Long.MIN_VALUE.toDouble() || this >= Long.MAX_VALUE.toDouble()) return null
    val asLong = toLong()
    return asLong.takeIf { asLong.toDouble() == this }
}

/**
 * Reads `accountId` as an integer. A numeric string is accepted because option maps built from JSON
 * or a Gradle map arrive that way.
 *
 * @throws IllegalArgumentException when the key is absent or holds a non-integer value.
 */
internal fun Map<String, Any>.requiredAccountId(): Int {
    val raw = this[ACCOUNT_ID]
        ?: throw IllegalArgumentException("'$ACCOUNT_ID' is required to initialize Wingify.")
    val accountId = when (raw) {
        is Number -> raw.toIntExactOrNull()
        else -> raw.toString().toIntOrNull()
    }
    return accountId ?: throw IllegalArgumentException("'$ACCOUNT_ID' must be an integer.")
}
