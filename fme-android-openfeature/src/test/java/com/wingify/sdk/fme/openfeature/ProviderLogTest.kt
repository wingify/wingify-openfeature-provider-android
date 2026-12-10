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

import com.wingify.sdk.fme.openfeature.ProviderLog.Level
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The provider never throws from an evaluation, so the log is the only signal that a call
 * resolved a real value versus silently falling back to the caller's default.
 */
class ProviderLogTest {

    @Test
    fun targetingMatch_isOK() {
        assertEquals(Level.OK, level(Reason.TARGETING_MATCH, "true"))
    }

    @Test
    fun disabledFlag_isOK() {
        // Asserted here because classify() is what keeps a real "off" out of the error log.
        assertEquals(Level.OK, level(Reason.DISABLED, "false"))
    }

    @Test
    fun fallbackToDefault_isNotOK() {
        assertEquals(Level.FALLBACK, level(Reason.DEFAULT, "false"))
    }

    @Test
    fun errorReason_isFailure() {
        assertEquals(Level.ERROR, level(Reason.ERROR, "false"))
    }

    @Test
    fun unknownReason_isFailure() {
        assertEquals(Level.ERROR, level(Reason.UNKNOWN, "false"))
    }

    private fun level(reason: Reason, value: String) = ProviderLog.classify(
        ProviderEvaluation(value = value, reason = reason.name)
    )

    @Test
    fun errorWithCodeAndMessage_isStillFailure() {
        val evaluation = ProviderEvaluation<String>(
            value = "fallback",
            reason = Reason.ERROR.name,
            errorCode = ErrorCode.TYPE_MISMATCH,
            errorMessage = "Variable 'x' type mismatch."
        )

        assertEquals(Level.ERROR, ProviderLog.classify(evaluation))
    }
}
