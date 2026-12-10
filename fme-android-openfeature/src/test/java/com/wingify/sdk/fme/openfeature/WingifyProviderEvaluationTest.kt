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

import com.wingify.Wingify
import com.wingify.WingifyBuilder
import com.wingify.models.user.WingifyInitOptions
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SDK throws "Feature Key is required" / "User ID is required" into its own catch and returns
 * a disabled flag, so these cases used to arrive as if the flag were simply off.
 *
 * A failed read is thrown, not returned: OpenFeature runs `error` hooks only for a provider that
 * throws. These tests assert the exception type that carries each [ErrorCode], because the client
 * copies that code onto the result the caller sees.
 */
class WingifyProviderEvaluationTest {

    @Test
    fun blankFeatureKey_throwsFlagNotFound() {
        assertThrows<OpenFeatureError.FlagNotFoundError>(ErrorCode.FLAG_NOT_FOUND) {
            WingifyProvider(wingifyStub())
                .getBooleanEvaluation("  ", true, ImmutableContext(targetingKey = "user-1"))
        }
    }

    @Test
    fun noUserIdAndNoAndroidContext_throwsTargetingKeyMissing() {
        // Fallback is on, but options carry no Context, so the fallback has no device id to read.
        assertThrows<OpenFeatureError.TargetingKeyMissingError>(ErrorCode.TARGETING_KEY_MISSING) {
            WingifyProvider(wingifyStub())
                .getBooleanEvaluation("checkout", true, ImmutableContext())
        }
    }

    /**
     * Same context, same error code as the test above — only the message separates "the option
     * rejected it" from "the fallback was allowed but no Android Context could supply a device id".
     */
    @Test
    fun deviceIdFallbackDisabled_skipsTheFallbackInsteadOfFallingThroughToIt() {
        val error = assertThrows<OpenFeatureError.TargetingKeyMissingError>(
            ErrorCode.TARGETING_KEY_MISSING
        ) {
            WingifyProvider(wingifyStub(), useDeviceIdWhenTargetingKeyEmpty = false)
                .getBooleanEvaluation("checkout", true, ImmutableContext())
        }

        assertEquals("Targeting key missing in evaluation context", error.message)
    }

    /**
     * A flag that resolved but carried no value is not an error, so the hooks must see `after`.
     * FME answers an empty-settings stub as a disabled flag.
     */
    @Test
    fun resolvedFlagWithoutErrorCode_returnsInsteadOfThrowing() {
        val result = WingifyProvider(wingifyStub())
            .getBooleanEvaluation("checkout", true, ImmutableContext(targetingKey = "user-1"))

        assertEquals(Reason.DISABLED.name, result.reason)
        assertEquals(null, result.errorCode)
    }

    private inline fun <reified T : OpenFeatureError> assertThrows(
        expectedCode: ErrorCode,
        block: () -> Unit
    ): T {
        val thrown = runCatching(block).exceptionOrNull()
        assertTrue("expected ${T::class.simpleName}, got $thrown", thrown is T)
        val error = thrown as T
        assertEquals(expectedCode, error.errorCode())
        return error
    }
}

/**
 * Reflective because every public [Wingify] constructor needs a live SDK; these tests only
 * exercise the provider's pre-flight checks, which never reach the SDK.
 */
private fun wingifyStub(): Wingify {
    val options = WingifyInitOptions().apply {
        sdkKey = "key"
        accountId = 900_100
    }
    val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
    constructor.isAccessible = true
    return constructor.newInstance(null, options, WingifyBuilder(options)) as Wingify
}
