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

import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.ImmutableStructure
import dev.openfeature.kotlin.sdk.TrackingEventDetails
import dev.openfeature.kotlin.sdk.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MappingTest {

    @Test
    fun toValue_mapsPrimitivesAndNestedStructures() {
        val value = mapOf(
            "label" to "ok",
            "count" to 2L,
            "on" to true,
            "nested" to mapOf("rate" to 1.5)
        ).toValue() as Value.Structure

        assertEquals("ok", value.structure["label"]?.asString())
        assertEquals(2, value.structure["count"]?.asInteger())
        assertEquals(true, value.structure["on"]?.asBoolean())
        assertEquals(1.5, value.structure["nested"]?.asStructure()?.get("rate")?.asDouble())
        // OpenFeature has no long type, so a value past Int becomes a Double and loses precision;
        // this pins the documented behaviour rather than pretending the round-trip is exact.
        assertEquals(Long.MAX_VALUE.toDouble(), Long.MAX_VALUE.toValue().asDouble())
    }

    @Test
    fun targetingKey_isUsedWhenIdAttributeIsMissing() {
        val context = ImmutableContext(targetingKey = "user-123")

        val userContext = context.toWingifyUserContext()
        assertEquals("user-123", userContext.id)
        assertTrue(userContext.hasTargetingIdentity())
        assertFalse(userContext.shouldUseDeviceIdAsUserId)
    }

    @Test
    fun targetingKey_winsOverIdAttribute() {
        val context = ImmutableContext(
            targetingKey = "from-targeting-key",
            attributes = mapOf(Constants.ID to Value.String("from-id-attribute"))
        )

        assertEquals("from-targeting-key", context.toWingifyUserContext().id)
    }

    @Test
    fun deviceIdFallback_isOffWhenOptionDisabled() {
        val noIdentity = ImmutableContext().toWingifyUserContext(
            useDeviceIdWhenTargetingKeyEmpty = false
        )
        assertNull(noIdentity.id)
        assertFalse(noIdentity.hasTargetingIdentity())

        val explicitOff = ImmutableContext(
            targetingKey = "user-123",
            attributes = mapOf(Constants.SHOULD_USE_DEVICE_ID to Value.Boolean(false))
        ).toWingifyUserContext(useDeviceIdWhenTargetingKeyEmpty = false)
        assertEquals("user-123", explicitOff.id)
        assertTrue(explicitOff.hasTargetingIdentity())
    }

    @Test
    fun targetingIdentity_usesDeviceIdWhenUserIdMissing() {
        val fallback = ImmutableContext().toWingifyUserContext()
        assertNull(fallback.id)
        assertTrue(fallback.hasTargetingIdentity())
        assertTrue(fallback.shouldUseDeviceIdAsUserId)

        val disabled = ImmutableContext(
            attributes = mapOf(Constants.SHOULD_USE_DEVICE_ID to Value.Boolean(false))
        ).toWingifyUserContext()
        assertFalse(disabled.hasTargetingIdentity())
        assertFalse(disabled.shouldUseDeviceIdAsUserId)
    }

    @Test
    fun customVariables_unwrapOpenFeatureValues() {
        val context = ImmutableContext(
            targetingKey = "user-123",
            attributes = mapOf(
                Constants.CUSTOM_VARIABLE to Value.Structure(
                    mapOf("plan" to Value.String("premium"))
                ),
                Constants.POST_SEGMENTATION_VARIABLES to Value.List(
                    listOf(Value.String("plan"))
                )
            )
        )

        val userContext = context.toWingifyUserContext()

        assertEquals("premium", userContext.customVariables["plan"])
        assertEquals(listOf("plan"), userContext.postSegmentationVariables)
    }

    @Test
    fun plainAttributes_becomeCustomVariables() {
        val context = ImmutableContext(
            targetingKey = "user-123",
            attributes = mapOf(
                "plan" to Value.String("premium"),
                Constants.KEY to Value.String("cta")
            )
        )

        val userContext = context.toWingifyUserContext()

        assertEquals("premium", userContext.customVariables["plan"])
        assertNull(userContext.customVariables[Constants.KEY])
    }

    @Test
    fun explicitCustomVariables_winOverPlainAttributes() {
        val context = ImmutableContext(
            targetingKey = "user-123",
            attributes = mapOf(
                "plan" to Value.String("free"),
                Constants.CUSTOM_VARIABLE to Value.Structure(
                    mapOf("plan" to Value.String("premium"))
                )
            )
        )

        assertEquals("premium", context.toWingifyUserContext().customVariables["plan"])
    }

    @Test
    fun trackDetails_copyValueAndAttributes() {
        val details = TrackingEventDetails(
            value = 99,
            structure = ImmutableStructure(mapOf("cartvalue" to Value.Integer(10)))
        )

        val properties = details.toEventProperties()

        assertEquals(99, properties["value"])
        assertEquals(10, properties["cartvalue"])
    }

    @Test
    fun accountId_acceptsNumberAndRejectsNonInteger() {
        assertEquals(123456, mapOf(Constants.ACCOUNT_ID to 123456.0).requiredAccountId())
        assertEquals(99, mapOf(Constants.ACCOUNT_ID to 99).requiredAccountId())
        assertEquals(123, mapOf(Constants.ACCOUNT_ID to "123").requiredAccountId())
        listOf<Any>(123456.7, Long.MAX_VALUE, 2147483648.0, "abc").forEach { raw ->
            try {
                mapOf(Constants.ACCOUNT_ID to raw).requiredAccountId()
                throw AssertionError("expected type error for $raw")
            } catch (e: IllegalArgumentException) {
                assertEquals("'accountId' must be an integer.", e.message)
            }
        }
        try {
            emptyMap<String, Any>().requiredAccountId()
            throw AssertionError("expected missing error")
        } catch (e: IllegalArgumentException) {
            assertEquals("'accountId' is required to initialize Wingify.", e.message)
        }
    }

    @Test
    fun optionalIntegers_keepWholeNumbersAndIgnoreOutOfRange() {
        val base = mapOf(Constants.SDK_KEY to "key", Constants.ACCOUNT_ID to 1)
        val twoTo63 = 9223372036854775808.0

        val whole = (base + (Constants.POLL_INTERVAL to 5000.0) +
            (Constants.BATCH_UPLOAD_TIME_INTERVAL to 5000.0)).toWingifyInitOptions()
        assertEquals(5000, whole.pollInterval)
        assertEquals(5000L, whole.batchUploadTimeInterval)

        // A rejected value is left unset, so the SDK's own default stays in place: -1 for
        // batchUploadTimeInterval, null for pollInterval.
        val rejected = (base + (Constants.POLL_INTERVAL to 1.5) +
            (Constants.BATCH_UPLOAD_TIME_INTERVAL to twoTo63)).toWingifyInitOptions()
        assertNull(rejected.pollInterval)
        assertEquals(-1L, rejected.batchUploadTimeInterval)

        val exactLong = (base + (Constants.BATCH_UPLOAD_TIME_INTERVAL to Long.MAX_VALUE))
            .toWingifyInitOptions()
        assertEquals(Long.MAX_VALUE, exactLong.batchUploadTimeInterval)
    }

    @Test
    fun parseKey_splitsOnFirstDotOnly() {
        assertEquals("checkout" to "cta.text", parseKey("checkout.cta.text"))
        assertEquals("checkout" to null, parseKey("checkout"))
        assertEquals("checkout" to null, parseKey("checkout."))
    }

    @Test
    fun nullContext_usesDeviceIdFallback() {
        val userContext = null.toWingifyUserContext()
        assertNull(userContext.id)
        assertTrue(userContext.hasTargetingIdentity())
        assertTrue(userContext.shouldUseDeviceIdAsUserId)
    }
}
