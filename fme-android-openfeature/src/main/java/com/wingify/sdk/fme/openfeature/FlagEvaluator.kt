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

import com.wingify.models.user.GetFlag
import com.wingify.sdk.fme.openfeature.Constants.BOOLEAN
import com.wingify.sdk.fme.openfeature.Constants.DOUBLE
import com.wingify.sdk.fme.openfeature.Constants.INTEGER
import com.wingify.sdk.fme.openfeature.Constants.JSON
import com.wingify.sdk.fme.openfeature.Constants.KEY
import com.wingify.sdk.fme.openfeature.Constants.STRING
import com.wingify.sdk.fme.openfeature.Constants.TYPE
import com.wingify.sdk.fme.openfeature.Constants.VALUE
import dev.openfeature.kotlin.sdk.ProviderEvaluation
import dev.openfeature.kotlin.sdk.Reason
import dev.openfeature.kotlin.sdk.Value
import dev.openfeature.kotlin.sdk.exceptions.ErrorCode

/**
 * Reads a boolean from [flag].
 *
 * A null [variableName] means the caller asked for the flag itself, so the gate state is the value:
 * an enabled flag reports [Reason.TARGETING_MATCH], a disabled one [Reason.DISABLED]. With a
 * variable name, the stored variable must be typed boolean; anything else reports
 * [ErrorCode.TYPE_MISMATCH].
 *
 * @param defaultValue returned unchanged whenever no value can be produced; never null.
 * @return an evaluation whose `reason` distinguishes a resolved value from a fallback.
 */
internal fun evaluateBoolean(
    flag: GetFlag,
    variableName: String?,
    defaultValue: Boolean
): ProviderEvaluation<Boolean> {
    if (variableName == null) {
        val enabled = flag.isEnabled()
        return evaluation(
            value = enabled,
            reason = if (enabled) Reason.TARGETING_MATCH else Reason.DISABLED
        )
    }
    return resolveVariable(flag, variableName, defaultValue, BOOLEAN) { raw ->
        raw as? Boolean
    }
}

/**
 * Reads a string variable from [flag].
 *
 * A null [variableName] cannot be resolved: a string has no "flag itself" form, so this reports
 * [ErrorCode.PARSE_ERROR] instead of silently returning [defaultValue].
 *
 * @param defaultValue returned unchanged when the flag is disabled, the variable is absent, or it
 * holds another type.
 */
internal fun evaluateString(
    flag: GetFlag,
    variableName: String?,
    defaultValue: String
): ProviderEvaluation<String> {
    if (variableName == null) return missingVariableKey(defaultValue)
    return resolveVariable(flag, variableName, defaultValue, STRING) { raw -> raw as? String }
}

/**
 * Reads an integer variable from [flag].
 *
 * Requires a whole number inside the Int range: a fractional value, or one that would overflow,
 * reports [ErrorCode.TYPE_MISMATCH] rather than being truncated to a value the caller never set.
 *
 * @param defaultValue returned unchanged when the flag is disabled, the variable is absent, or it
 * does not hold an exact Int.
 */
internal fun evaluateInteger(
    flag: GetFlag,
    variableName: String?,
    defaultValue: Int
): ProviderEvaluation<Int> {
    if (variableName == null) return missingVariableKey(defaultValue)
    return resolveVariable(flag, variableName, defaultValue, INTEGER) { raw ->
        raw.toIntExactOrNull()
    }
}

/**
 * Reads a double variable from [flag]. Any [Number] is accepted, including an Int or a Long.
 *
 * @param defaultValue returned unchanged when the flag is disabled, the variable is absent, or it
 * does not hold a number.
 */
internal fun evaluateDouble(
    flag: GetFlag,
    variableName: String?,
    defaultValue: Double
): ProviderEvaluation<Double> {
    if (variableName == null) return missingVariableKey(defaultValue)
    return resolveVariable(flag, variableName, defaultValue, DOUBLE) { raw ->
        (raw as? Number)?.toDouble()
    }
}

/**
 * Reads a JSON variable from [flag].
 *
 * A null [variableName] asks for all of the flag's variables, which is the object form a caller
 * wants there; a disabled flag reports [defaultValue] with [Reason.DISABLED] rather than an empty
 * structure, so the caller can tell "off" from "no variables".
 *
 * @param defaultValue returned unchanged when the flag is disabled or the variable is absent.
 */
internal fun evaluateObject(
    flag: GetFlag,
    variableName: String?,
    defaultValue: Value
): ProviderEvaluation<Value> {
    if (variableName == null) {
        if (!flag.isEnabled()) return evaluation(defaultValue, Reason.DISABLED)
        return evaluation(flag.getVariables().toValue(), Reason.TARGETING_MATCH)
    }
    return resolveVariable(flag, variableName, defaultValue, JSON) { raw -> raw.toValue() }
}

/**
 * Builds an evaluation with a null `variant`.
 *
 * FME resolves a value, not a named variation, so the only candidate would be the variable name —
 * which is not a variation and would mislabel the call.
 *
 * @param errorCode null only when a value was actually produced.
 * @param errorMessage caller-facing reason for an error or fallback; may be null.
 */
internal fun <T> evaluation(
    value: T,
    reason: Reason,
    errorCode: ErrorCode? = null,
    errorMessage: String? = null
): ProviderEvaluation<T> = ProviderEvaluation(
    value = value,
    variant = null,
    reason = reason.name,
    errorCode = errorCode,
    errorMessage = errorMessage
)

/**
 * Reports a missing variable key as [ErrorCode.PARSE_ERROR].
 *
 * Only [evaluateBoolean] and [evaluateObject] have a meaningful "the flag itself" value; a string,
 * integer or double does not, so this is the caller's mistake rather than an absent variable.
 */
private fun <T> missingVariableKey(defaultValue: T): ProviderEvaluation<T> = evaluation(
    defaultValue,
    Reason.ERROR,
    ErrorCode.PARSE_ERROR,
    "Variable key missing. Read 'featureKey.variableKey' instead."
)

/**
 * Resolves [variableName] on [flag] and coerces its raw value through [coerce].
 *
 * A disabled flag is checked before the lookup, so it can never serve a stored variable value. The
 * variable is looked up by key alone, so a key present at the wrong type reports
 * [ErrorCode.TYPE_MISMATCH] instead of looking like an absent variable.
 *
 * @param expectedType the value of `Constants.TYPE` this caller can read.
 * @param coerce returns null for a raw FME value the caller cannot interpret; that is reported as a
 * type mismatch, not as an absent variable.
 * @return [Reason.DISABLED] for an off flag, [Reason.DEFAULT] when the variable is absent,
 * [Reason.TARGETING_MATCH] when a value was read.
 */
private fun <T> resolveVariable(
    flag: GetFlag,
    variableName: String,
    defaultValue: T,
    expectedType: String,
    coerce: (Any?) -> T?
): ProviderEvaluation<T> {
    if (!flag.isEnabled()) return evaluation(defaultValue, Reason.DISABLED)
    val variable = flag.getVariables().find { it[KEY] == variableName }
        ?: return evaluation(defaultValue, Reason.DEFAULT)
    if (variable[TYPE] != expectedType) {
        return typeMismatch(defaultValue, variableName)
    }
    val coerced = coerce(variable[VALUE]) ?: return typeMismatch(defaultValue, variableName)
    return evaluation(coerced, Reason.TARGETING_MATCH)
}

/** Reports the variable as present but unreadable as the type the caller asked for. */
private fun <T> typeMismatch(defaultValue: T, variableName: String): ProviderEvaluation<T> =
    evaluation(
        defaultValue,
        Reason.ERROR,
        ErrorCode.TYPE_MISMATCH,
        "Variable '$variableName' type mismatch."
    )

/**
 * Splits an OpenFeature flag key into its feature key and optional variable key.
 *
 * The split is on the first '.' only, so a variable key may itself contain dots:
 * `"checkout.cta.text"` is feature `checkout`, variable `cta.text`.
 *
 * @return the feature key, and the variable key or null when [key] has no '.' or ends with one.
 */
internal fun parseKey(key: String): Pair<String, String?> {
    val dot = key.indexOf('.')
    if (dot < 0) return key to null
    return key.substring(0, dot) to key.substring(dot + 1).takeIf { it.isNotEmpty() }
}

/**
 * Converts a raw FME value to an Int only when it is exactly representable.
 *
 * @return null for a fractional value, a non-finite value, a value outside the Int range, or a type
 * that is not a number. Never truncates or clamps.
 */
internal fun Any?.toIntExactOrNull(): Int? = when (this) {
    is Int -> this
    is Long -> takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
    is Double -> takeIf { isExactInt() }?.toInt()
    is Number -> toDouble().toIntExactOrNull()
    else -> null
}

/** True only when this double has an exact Int counterpart. */
private fun Double.isExactInt(): Boolean =
    isFinite() && this % 1.0 == 0.0 && this in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
