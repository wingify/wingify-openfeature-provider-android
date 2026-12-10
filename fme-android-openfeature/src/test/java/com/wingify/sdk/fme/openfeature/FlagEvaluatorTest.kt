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

import com.vwo.models.user.GetFlag as LegacyGetFlag
import com.wingify.models.Variable
import com.wingify.models.user.GetFlag
import com.wingify.models.user.WingifyUserContext
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.Value
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import kotlin.jvm.internal.DefaultConstructorMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlagEvaluatorTest {

    @Test
    fun disabledFlag_returnsDefaultNotLiveVariable() {
        val flag = flag(
            enabled = false,
            variables = listOf(variable("theme", Constants.STRING, "dark"))
        )

        val result = evaluateString(flag, "theme", "light")

        assertEquals("light", result.value)
        assertEquals(Reason.DISABLED.name, result.reason)
        assertNull(result.variant)
    }

    @Test
    fun disabledFlag_returnsDisabledWhenVariablesOmitted() {
        val result = evaluateString(flag(enabled = false), "theme", "light")

        assertEquals("light", result.value)
        assertEquals(Reason.DISABLED.name, result.reason)
    }

    @Test
    fun disabledObjectWithoutKey_returnsDefaultNotVariables() {
        val flag = flag(
            enabled = false,
            variables = listOf(variable("theme", Constants.STRING, "dark"))
        )
        val defaultValue = Value.Structure(emptyMap())

        val result = evaluateObject(flag, null, defaultValue)

        assertEquals(defaultValue, result.value)
        assertEquals(Reason.DISABLED.name, result.reason)
        assertNull(result.variant)
    }

    @Test
    fun enabledFlag_returnsVariableWithTargetingMatch() {
        val flag = flag(
            enabled = true,
            variables = listOf(variable("theme", Constants.STRING, "dark"))
        )

        val result = evaluateString(flag, "theme", "light")

        assertEquals("dark", result.value)
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
        assertNull(result.variant)
    }

    @Test
    fun booleanWithoutKey_usesIsEnabled() {
        val off = evaluateBoolean(flag(enabled = false), null, true)
        assertEquals(false, off.value)
        assertEquals(Reason.DISABLED.name, off.reason)
        assertNull(off.variant)

        val on = evaluateBoolean(flag(enabled = true), null, false)
        assertEquals(true, on.value)
        assertEquals(Reason.TARGETING_MATCH.name, on.reason)
        assertNull(on.variant)
    }

    @Test
    fun missingVariableKey_isParseError() {
        val result = evaluateInteger(flag(enabled = true), null, 3)

        assertEquals(3, result.value)
        assertEquals(Reason.ERROR.name, result.reason)
        assertEquals(ErrorCode.PARSE_ERROR, result.errorCode)
    }

    @Test
    fun wrongTypeForSameKey_isTypeMismatchNotDefault() {
        val flag = flag(
            enabled = true,
            variables = listOf(variable("theme", Constants.BOOLEAN, true))
        )

        val result = evaluateInteger(flag, "theme", 0)

        assertEquals(0, result.value)
        assertEquals(Reason.ERROR.name, result.reason)
        assertEquals(ErrorCode.TYPE_MISMATCH, result.errorCode)
    }

    @Test
    fun integerOutsideIntRange_isTypeMismatch() {
        val flag = flag(
            enabled = true,
            variables = listOf(variable("count", Constants.INTEGER, Long.MAX_VALUE))
        )

        val result = evaluateInteger(flag, "count", 1)

        assertEquals(1, result.value)
        assertEquals(ErrorCode.TYPE_MISMATCH, result.errorCode)
    }

    @Test
    fun wholeDoubleInsideIntRange_isAccepted() {
        val result = evaluateInteger(
            flag(enabled = true, variables = listOf(variable("count", Constants.INTEGER, 10.0))),
            "count",
            1
        )

        assertEquals(10, result.value)
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
    }

    @Test
    fun fractionalDouble_isTypeMismatch() {
        val result = evaluateInteger(
            flag(enabled = true, variables = listOf(variable("count", Constants.INTEGER, 1.5))),
            "count",
            1
        )

        assertEquals(1, result.value)
        assertEquals(ErrorCode.TYPE_MISMATCH, result.errorCode)
    }

    @Test
    fun doubleAboveIntRange_isTypeMismatch() {
        val result = evaluateInteger(
            flag(enabled = true, variables = listOf(variable("count", Constants.INTEGER, 2147483648.0))),
            "count",
            1
        )

        assertEquals(1, result.value)
        assertEquals(ErrorCode.TYPE_MISMATCH, result.errorCode)
    }

    @Test
    fun objectWithoutKey_returnsVariablesWhenEnabled() {
        val flag = flag(
            enabled = true,
            variables = listOf(variable("theme", Constants.STRING, "dark"))
        )

        val result = evaluateObject(flag, null, Value.Null)

        val variables = result.value as Value.List
        val theme = variables.list.single() as Value.Structure
        assertEquals("theme", theme.structure["key"]?.asString())
        assertEquals(Constants.STRING, theme.structure["type"]?.asString())
        assertEquals("dark", theme.structure["value"]?.asString())
        assertEquals(0, theme.structure["id"]?.asInteger())
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
        assertNull(result.variant)
    }

}

/**
 * Builds a [GetFlag] without an SDK.
 *
 * Reflective because [GetFlag] has no public constructor: it wraps the legacy
 * `com.vwo.models.user.GetFlag`, whose setters populate the state. The evaluator only reads that
 * state, so no network or SDK is involved.
 */
private fun flag(enabled: Boolean, variables: List<Variable> = emptyList()): GetFlag {
    val inner = LegacyGetFlag(WingifyUserContext())
    inner.setIsEnabled(enabled)
    inner.setVariables(variables)
    val constructor = GetFlag::class.java.getDeclaredConstructor(
        LegacyGetFlag::class.java,
        DefaultConstructorMarker::class.java
    )
    constructor.isAccessible = true
    return constructor.newInstance(inner, null)
}

private fun variable(key: String, type: String, value: Any): Variable = Variable().apply {
    this.key = key
    this.type = type
    this.value = value
}
