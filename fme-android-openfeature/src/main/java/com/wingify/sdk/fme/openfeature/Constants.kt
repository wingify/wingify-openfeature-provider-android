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

object Constants {

    const val CUSTOM_VARIABLE = "customVariables"
    const val POST_SEGMENTATION_VARIABLES = "postSegmentationVariables"
    const val BUCKETING_SEED = "bucketingSeed"
    /**
     * Context attribute that decides the device-id fallback for a single evaluation.
     *
     * Overrides the provider-level [USE_DEVICE_ID_WHEN_TARGETING_KEY_EMPTY] option on the call that
     * carries it. Mapped in [toWingifyUserContext].
     */
    const val SHOULD_USE_DEVICE_ID = "shouldUseDeviceIdAsUserId"
    const val VARIATION_TARGETING_VARIABLES = "variationTargetingVariables"
    const val KEY = "key"
    const val ID = "id"
    const val VALUE = "value"
    const val TYPE = "type"

    const val BOOLEAN = "boolean"
    const val STRING = "string"
    const val INTEGER = "integer"
    const val DOUBLE = "double"
    const val JSON = "json"

    const val SDK_KEY = "sdkKey"
    const val ACCOUNT_ID = "accountId"
    const val CONTEXT = "context"
    const val POLL_INTERVAL = "pollInterval"
    const val STORAGE = "storage"
    const val LOGGER = "logger"
    const val INTEGRATIONS = "integrations"
    const val CACHED_SETTINGS_EXPIRY_TIME = "cachedSettingsExpiryTime"
    const val CACHED_DECISION_EXPIRY_TIME = "cachedDecisionExpiryTime"
    const val BATCH_MIN_SIZE = "batchMinSize"
    const val BATCH_UPLOAD_TIME_INTERVAL = "batchUploadTimeInterval"
    const val IS_ALIASING_ENABLED = "isAliasingEnabled"
    const val SDK_NAME = "sdkName"
    const val SDK_VERSION = "sdkVersion"
    /**
     * Provider option that allows the device-id fallback when a context carries no user id.
     *
     * Defaults to true. A per-evaluation [SHOULD_USE_DEVICE_ID] attribute overrides it.
     */
    const val USE_DEVICE_ID_WHEN_TARGETING_KEY_EMPTY = "useDeviceIdWhenTargetingKeyEmpty"

    /**
     * Provider option for how long `initialize()` waits for settings, in milliseconds.
     *
     * Defaults to [INIT_TIMEOUT_MILLIS]; a missing, fractional, or non-positive value falls back to it.
     */
    const val INIT_TIMEOUT_MS_KEY = "initTimeoutMs"
    const val GATEWAY_SERVICE = "gatewayService"
    const val SHOULD_TRIGGER_INTEGRATION_ALWAYS = "shouldTriggerIntegrationCallbackAlways"
    const val IS_USAGE_STATS_DISABLED = "isUsageStatsDisabled"
}
