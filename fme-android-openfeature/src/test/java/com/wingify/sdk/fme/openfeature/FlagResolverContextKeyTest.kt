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
import com.wingify.Wingify
import com.wingify.WingifyBuilder
import com.wingify.models.Variable
import com.wingify.models.user.GetFlag
import com.wingify.models.user.WingifyInitOptions
import com.wingify.models.user.WingifyUserContext
import dev.openfeature.kotlin.sdk.ImmutableContext
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.Value
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode
import dev.openfeature.kotlin.sdk.exceptions.OpenFeatureError
import kotlin.jvm.internal.DefaultConstructorMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A context attribute cannot name the variable: the evaluation context is app-wide, so one read's
 * variable name is still in place when the next flag is read.
 *
 * The reported sequence was a string read of `flagA.ctaText` with `key = "ctaText"` in the context,
 * after which every boolean read answered `false` (the variable was missing on that flag) and the
 * all-variables read answered `TYPE_MISMATCH` (it was asked to read one string variable instead).
 */
class FlagResolverContextKeyTest {

    private val flagA = flag(
        enabled = true,
        variables = listOf(variable("ctaText", Constants.STRING, "Buy now"))
    )
    private val flagB = flag(
        enabled = true,
        variables = listOf(variable("otherText", Constants.STRING, "elsewhere"))
    )

    private val resolver = resolverReturning { featureKey ->
        when (featureKey) {
            "flagA" -> flagA
            "flagB" -> flagB
            else -> flag(enabled = false)
        }
    }

    /** The exact reported sequence: flag B must still answer its enabled state, not a variable. */
    @Test
    fun contextKey_doesNotTurnBooleanReadOfAnotherFlagIntoAVariableRead() {
        val context = contextWithVariableKey("ctaText")

        val result = resolver.evaluate("flagB", false, context) { flag, variable ->
            evaluateBoolean(flag, variable, false)
        }

        assertEquals(true, result.value)
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
        assertNull(result.errorCode)
    }

    /** The third reported read: with a `key` in the context, all variables must still come back. */
    @Test
    fun contextKey_doesNotTurnAllVariablesReadIntoSingleVariableRead() {
        val context = contextWithVariableKey("ctaText")

        val result = resolver.evaluate("flagA", Value.Null, context) { flag, variable ->
            evaluateObject(flag, variable, Value.Null)
        }

        val variables = result.value as Value.List
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
        assertEquals(
            "ctaText",
            (variables.list.single() as Value.Structure).structure["key"]?.asString()
        )
    }

    /** A `key` in the context no longer supplies a variable name, so a string read without one fails. */
    @Test
    fun contextKey_doesNotSupplyAVariableNameForStringRead() {
        val thrown = runCatching {
            resolver.evaluate("flagA", "dflt", contextWithVariableKey("ctaText")) { flag, variable ->
                evaluateString(flag, variable, "dflt")
            }
        }.exceptionOrNull()

        assertTrue("expected ParseError, got $thrown", thrown is OpenFeatureError.ParseError)
        assertEquals(ErrorCode.PARSE_ERROR, (thrown as OpenFeatureError).errorCode())
        assertTrue(
            "the message must not point at the removed context attribute: ${thrown.message}",
            thrown.message?.contains("context attribute") != true
        )
    }

    /** The supported form keeps working, and still wins over nothing else being able to name it. */
    @Test
    fun dottedKey_stillReadsTheVariable() {
        val result = resolver.evaluate("flagA.ctaText", "dflt", ImmutableContext(targetingKey = "u1")) {
                flag,
                variable,
            ->
            evaluateString(flag, variable, "dflt")
        }

        assertEquals("Buy now", result.value)
        assertEquals(Reason.TARGETING_MATCH.name, result.reason)
    }

    private fun contextWithVariableKey(variableName: String) = ImmutableContext(
        targetingKey = "user-1",
        attributes = mapOf(Constants.KEY to Value.String(variableName))
    )

    /** Builds the resolver with a flag source the test controls; no SDK or network is involved. */
    private fun resolverReturning(flagFor: (String) -> GetFlag) = FlagResolver(
        client = { wingifyStub() },
        initFailure = { null },
        useDeviceIdWhenTargetingKeyEmpty = { true },
        readFlag = { _, featureKey, _ -> flagFor(featureKey) }
    )
}

/**
 * Reflective because every public [Wingify] constructor needs a live SDK. Only `options` is read
 * before [FlagResolver] substitutes its own flag source.
 */
private fun wingifyStub(): Wingify {
    val options = WingifyInitOptions().apply {
        sdkKey = "key"
        accountId = 900_500
    }
    val constructor = Wingify::class.java.declaredConstructors.first { it.parameterCount == 3 }
    constructor.isAccessible = true
    return constructor.newInstance(null, options, WingifyBuilder(options)) as Wingify
}

/** See `FlagEvaluatorTest.flag`: [GetFlag] has no public constructor. */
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
