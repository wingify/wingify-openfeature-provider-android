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

import com.wingify.models.user.WingifyUserContext
import com.wingify.sdk.fme.openfeature.Constants.BUCKETING_SEED
import com.wingify.sdk.fme.openfeature.Constants.CUSTOM_VARIABLE
import com.wingify.sdk.fme.openfeature.Constants.ID
import com.wingify.sdk.fme.openfeature.Constants.POST_SEGMENTATION_VARIABLES
import com.wingify.sdk.fme.openfeature.Constants.SHOULD_USE_DEVICE_ID
import com.wingify.sdk.fme.openfeature.Constants.VALUE
import com.wingify.sdk.fme.openfeature.Constants.VARIATION_TARGETING_VARIABLES
import dev.openfeature.kotlin.sdk.EvaluationContext
import dev.openfeature.kotlin.sdk.TrackingEventDetails
import dev.openfeature.kotlin.sdk.Value as OpenFeatureValue

/**
 * Maps the OpenFeature context onto the FME user context.
 *
 * The rules the mapping depends on:
 * - the targeting key wins over the `id` attribute, because it is the identity OpenFeature hooks set;
 * - a per-call `shouldUseDeviceIdAsUserId` attribute overrides the provider option for that call;
 * - plain attributes become custom variables, except [RESERVED_CONTEXT_KEYS], which have their own
 *   mapping — and an explicit `customVariables` structure replaces that fallback rather than
 *   merging into it.
 *
 * A null receiver maps to a context with no id, which is valid only when
 * [useDeviceIdWhenTargetingKeyEmpty] is true; see [hasTargetingIdentity].
 *
 * @param useDeviceIdWhenTargetingKeyEmpty the provider option that allows the device-id fallback
 * when no user id is available.
 */
internal fun EvaluationContext?.toWingifyUserContext(
    useDeviceIdWhenTargetingKeyEmpty: Boolean = true
): WingifyUserContext {
    val userContext = WingifyUserContext()
    if (this == null) {
        userContext.shouldUseDeviceIdAsUserId = useDeviceIdWhenTargetingKeyEmpty
        return userContext
    }

    userContext.id = getTargetingKey().takeIf { it.isNotBlank() }
        ?: getValue(ID)?.asString()?.takeIf { it.isNotBlank() }
    userContext.bucketingSeed = getValue(BUCKETING_SEED)?.asString()
    val explicitDeviceId = getValue(SHOULD_USE_DEVICE_ID)?.asBoolean()
    userContext.shouldUseDeviceIdAsUserId = explicitDeviceId
        ?: (useDeviceIdWhenTargetingKeyEmpty && userContext.id.isNullOrBlank())
    userContext.postSegmentationVariables = getValue(POST_SEGMENTATION_VARIABLES)
        ?.asList()
        ?.mapNotNull { it.asString()?.takeIf { name -> name.isNotBlank() } }
    userContext.customVariables = getValue(CUSTOM_VARIABLE)
        ?.asStructure()
        ?.toPrimitiveMap()
        ?: asMap().filterKeys { it !in RESERVED_CONTEXT_KEYS }.toPrimitiveMap()
    userContext.variationTargetingVariables = getValue(VARIATION_TARGETING_VARIABLES)
        ?.asStructure()
        ?.toPrimitiveMap()
        ?: mutableMapOf()
    return userContext
}

/**
 * True when a flag can be evaluated at all.
 *
 * Without an id and without the device-id fallback there is no identity to bucket on, and FME
 * answers every flag as DISABLED.
 */
internal fun WingifyUserContext.hasTargetingIdentity(): Boolean =
    !id.isNullOrBlank() || shouldUseDeviceIdAsUserId

/**
 * Context attributes that have a dedicated mapping in [toWingifyUserContext], or that the provider
 * handles itself.
 *
 * Excluded from the plain-attribute fallback so they are not also sent to FME as custom variables,
 * where the SDK would read them again under a different meaning. [Constants.KEY] is reserved even
 * though nothing reads it: an app written against the old "context `key` names the variable" docs
 * still sets it, and forwarding it would silently add a segmentation attribute.
 */
private val RESERVED_CONTEXT_KEYS = setOf(
    ID,
    Constants.KEY,
    SHOULD_USE_DEVICE_ID,
    BUCKETING_SEED,
    CUSTOM_VARIABLE,
    POST_SEGMENTATION_VARIABLES,
    VARIATION_TARGETING_VARIABLES
)

/**
 * Flattens tracking event details into the property map the SDK's `trackEvent` takes.
 *
 * An explicit `"value"` attribute wins over [TrackingEventDetails.value]: `putIfAbsent` keeps the
 * caller's attribute rather than shadowing it with the same quantity under a different name.
 *
 * @return an empty map for a null receiver, never null.
 */
internal fun TrackingEventDetails?.toEventProperties(): Map<String, Any> {
    if (this == null) return emptyMap()
    val properties = mutableMapOf<String, Any>()
    asObjectMap().forEach { (key, value) ->
        if (value != null) properties[key] = value
    }
    value?.let { properties.putIfAbsent(VALUE, it) }
    return properties
}

/** Drops nested values the SDK cannot carry, keeping the keys whose value converts to a primitive. */
private fun Map<String, OpenFeatureValue>.toPrimitiveMap(): MutableMap<String, Any> {
    val result = mutableMapOf<String, Any>()
    for ((key, value) in this) {
        value.toAny()?.let { result[key] = it }
    }
    return result
}
